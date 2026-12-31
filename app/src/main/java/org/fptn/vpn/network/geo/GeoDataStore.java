/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package org.fptn.vpn.network.geo;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Network;
import android.net.Uri;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.core.common.Constants;
import org.fptn.vpn.enums.GeoAutoUpdateMode;
import org.fptn.vpn.enums.GeoSourceMode;
import org.fptn.vpn.network.DomainListIndex;
import org.fptn.vpn.network.IndexPrebuilder;
import org.fptn.vpn.network.geo.GeoDataParser.CategoryInfo;
import org.fptn.vpn.network.geo.GeoDataParser.DataType;
import org.fptn.vpn.network.geo.GeoDataParser.GeoFileIndex;
import org.fptn.vpn.network.geo.GeoDataParser.GeoFormatException;
import org.fptn.vpn.network.iprouting.IpRoutingIndex;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * Storage, validation, download and auto-update of the geo databases used by
 * the {@code import_geoip:} / {@code import_geosite:} list directives.
 *
 * Files live in {@code files/geo/geoip.dat} and {@code files/geo/geosite.dat}.
 * A downloaded file is written to a temporary file, validated by scanning every
 * record with {@link GeoDataParser}, and only then atomically swapped in. The
 * compiled list indexes are invalidated afterwards so every list referencing a
 * geo category is rebuilt against the new data.
 */
public final class GeoDataStore {
    private static final String TAG = GeoDataStore.class.getSimpleName();

    public static final String DEFAULT_GEOIP_URL =
            "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geoip.dat";
    public static final String DEFAULT_GEOSITE_URL =
            "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geosite.dat";

    public static final String ERROR_INVALID_URL = "invalid_url";
    public static final String ERROR_NETWORK = "network";
    public static final String ERROR_HTTP = "http";
    public static final String ERROR_INVALID_FILE = "invalid_file";
    public static final String ERROR_IO = "io";
    public static final String ERROR_MISSING = "missing";
    public static final String ERROR_BUSY = "busy";

    private static final String GEO_DIR = "geo";
    private static final String GEOIP_FILE = "geoip.dat";
    private static final String GEOSITE_FILE = "geosite.dat";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final long AUTO_UPDATE_RETRY_MS = 15L * 60L * 1000L;

    private static final Object CACHE_LOCK = new Object();
    private static final CacheEntry[] CACHE = new CacheEntry[2];
    private static final AtomicBoolean UPDATE_IN_PROGRESS = new AtomicBoolean(false);
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "fptn-geo-updater");
        thread.setDaemon(true);
        return thread;
    });
    private static final Object SCHEDULE_LOCK = new Object();
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "fptn-geo-scheduler");
        thread.setDaemon(true);
        return thread;
    });
    private static ScheduledFuture<?> autoUpdateFuture;

    private GeoDataStore() {
    }

    private static final class CacheEntry {
        final long size;
        final long mtime;
        final GeoFileIndex index;
        final String error;

        CacheEntry(long size, long mtime, GeoFileIndex index, String error) {
            this.size = size;
            this.mtime = mtime;
            this.index = index;
            this.error = error;
        }
    }

    public static final class GeoStatus {
        public final boolean geoipLoaded;
        public final boolean geositeLoaded;
        public final String geoipError;
        public final String geositeError;
        public final long lastUpdated;
        public final long geoipSize;
        public final long geositeSize;
        public final int geoipCategories;
        public final int geositeCategories;
        public final int geoipRecords;
        public final int geositeRecords;

        GeoStatus(boolean geoipLoaded, boolean geositeLoaded,
                  String geoipError, String geositeError, long lastUpdated,
                  long geoipSize, long geositeSize,
                  int geoipCategories, int geositeCategories,
                  int geoipRecords, int geositeRecords) {
            this.geoipLoaded = geoipLoaded;
            this.geositeLoaded = geositeLoaded;
            this.geoipError = geoipError;
            this.geositeError = geositeError;
            this.lastUpdated = lastUpdated;
            this.geoipSize = geoipSize;
            this.geositeSize = geositeSize;
            this.geoipCategories = geoipCategories;
            this.geositeCategories = geositeCategories;
            this.geoipRecords = geoipRecords;
            this.geositeRecords = geositeRecords;
        }

        public boolean allLoaded() {
            return geoipLoaded && geositeLoaded;
        }

        public boolean anyLoaded() {
            return geoipLoaded || geositeLoaded;
        }
    }

    public static final class FileUpdateResult {
        public final DataType type;
        public final boolean success;
        public final boolean notModified;
        public final String errorCode;
        public final String errorDetail;

        FileUpdateResult(DataType type, boolean success, boolean notModified,
                         String errorCode, String errorDetail) {
            this.type = type;
            this.success = success;
            this.notModified = notModified;
            this.errorCode = errorCode;
            this.errorDetail = errorDetail;
        }

        static FileUpdateResult ok(DataType type, boolean notModified) {
            return new FileUpdateResult(type, true, notModified, null, null);
        }

        static FileUpdateResult error(DataType type, String code, String detail) {
            return new FileUpdateResult(type, false, false, code, detail);
        }
    }

    public static final class UpdateSummary {
        public final FileUpdateResult geoip;
        public final FileUpdateResult geosite;
        public final boolean busy;

        UpdateSummary(FileUpdateResult geoip, FileUpdateResult geosite, boolean busy) {
            this.geoip = geoip;
            this.geosite = geosite;
            this.busy = busy;
        }

        public boolean allSuccess() {
            return !busy && geoip.success && geosite.success;
        }

        public String firstErrorCode() {
            if (busy) {
                return ERROR_BUSY;
            }
            if (!geoip.success) {
                return geoip.errorCode;
            }
            if (!geosite.success) {
                return geosite.errorCode;
            }
            return null;
        }
    }

    public interface UpdateCallback {
        /** Progress for one file: 0..100, or -1 when the size is unknown. */
        void onProgress(DataType type, int percent);
    }

    // ---------------------------------------------------------------- files

    public static File geoDir(Context context) {
        File dir = new File(context.getFilesDir(), GEO_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static File geoipFile(Context context) {
        return new File(geoDir(context), GEOIP_FILE);
    }

    public static File geositeFile(Context context) {
        return new File(geoDir(context), GEOSITE_FILE);
    }

    public static File fileFor(Context context, DataType type) {
        return type == DataType.GEOIP ? geoipFile(context) : geositeFile(context);
    }

    /** Changes whenever either geo file is added, replaced or removed. */
    public static long fingerprint(Context context) {
        long h = 1469598103934665603L;
        h = mix(h, isEnabled(context) ? 1L : 0L);
        h = mix(h, getSourceMode(context).ordinal());
        h = mix(h, fingerprintFile(geoipFile(context)));
        h = mix(h, fingerprintFile(geositeFile(context)));
        return h;
    }

    private static long fingerprintFile(File file) {
        if (!file.isFile()) {
            return -1L;
        }
        long h = 1469598103934665603L;
        h = mix(h, file.length());
        h = mix(h, file.lastModified());
        return h;
    }

    private static long mix(long h, long v) {
        h ^= v;
        h *= 1099511628211L;
        return h;
    }

    // ---------------------------------------------------------------- settings

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(
                Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
    }

    public static String getGeoipUrl(Context context) {
        String value = prefs(context).getString(Constants.GEOIP_URL_PREF_KEY, null);
        return value == null || value.trim().isEmpty() ? DEFAULT_GEOIP_URL : value.trim();
    }

    public static void saveGeoipUrl(Context context, String url) {
        String value = url == null ? "" : url.trim();
        if (value.isEmpty() || value.equals(DEFAULT_GEOIP_URL)) {
            prefs(context).edit().remove(Constants.GEOIP_URL_PREF_KEY).apply();
        } else {
            prefs(context).edit().putString(Constants.GEOIP_URL_PREF_KEY, value).apply();
        }
    }

    public static String getGeositeUrl(Context context) {
        String value = prefs(context).getString(Constants.GEOSITE_URL_PREF_KEY, null);
        return value == null || value.trim().isEmpty() ? DEFAULT_GEOSITE_URL : value.trim();
    }

    public static void saveGeositeUrl(Context context, String url) {
        String value = url == null ? "" : url.trim();
        if (value.isEmpty() || value.equals(DEFAULT_GEOSITE_URL)) {
            prefs(context).edit().remove(Constants.GEOSITE_URL_PREF_KEY).apply();
        } else {
            prefs(context).edit().putString(Constants.GEOSITE_URL_PREF_KEY, value).apply();
        }
    }

    public static GeoAutoUpdateMode getAutoUpdateMode(Context context) {
        String value = prefs(context).getString(Constants.GEO_AUTO_UPDATE_PREF_KEY, null);
        if (value == null) {
            return GeoAutoUpdateMode.EVERY_6_HOURS;
        }
        try {
            return GeoAutoUpdateMode.valueOf(value);
        } catch (IllegalArgumentException e) {
            return GeoAutoUpdateMode.EVERY_6_HOURS;
        }
    }

    public static void saveAutoUpdateMode(Context context, GeoAutoUpdateMode mode) {
        prefs(context).edit()
                .putString(Constants.GEO_AUTO_UPDATE_PREF_KEY,
                        (mode == null ? GeoAutoUpdateMode.EVERY_6_HOURS : mode).name())
                .apply();
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(Constants.GEO_ENABLED_PREF_KEY, true);
    }

    public static void saveEnabled(Context context, boolean enabled) {
        SharedPreferences.Editor editor = prefs(context).edit()
                .putBoolean(Constants.GEO_ENABLED_PREF_KEY, enabled);
        if (!enabled) {
            editor.putString(Constants.GEO_SOURCE_MODE_PREF_KEY, GeoSourceMode.NONE.name());
            cancelAutoUpdate();
        }
        editor.apply();
    }

    public static GeoSourceMode getSourceMode(Context context) {
        String value = prefs(context).getString(Constants.GEO_SOURCE_MODE_PREF_KEY, null);
        if (value == null) {
            return GeoSourceMode.ONLINE;
        }
        try {
            return GeoSourceMode.valueOf(value);
        } catch (IllegalArgumentException e) {
            return GeoSourceMode.ONLINE;
        }
    }

    public static void saveSourceMode(Context context, GeoSourceMode mode) {
        GeoSourceMode value = mode == null ? GeoSourceMode.NONE : mode;
        prefs(context).edit()
                .putString(Constants.GEO_SOURCE_MODE_PREF_KEY, value.name())
                .apply();
        if (value != GeoSourceMode.ONLINE) {
            cancelAutoUpdate();
        }
    }

    public static boolean isActive(Context context) {
        return isEnabled(context) && getSourceMode(context) != GeoSourceMode.NONE;
    }

    public static boolean isOnlineMode(Context context) {
        return isEnabled(context) && getSourceMode(context) == GeoSourceMode.ONLINE;
    }

    public static boolean isOfflineMode(Context context) {
        return isEnabled(context) && getSourceMode(context) == GeoSourceMode.OFFLINE;
    }

    public static String getLocalFileName(Context context, DataType type) {
        String value = prefs(context).getString(localNameKey(type), null);
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    public static void saveLocalFileName(Context context, DataType type, String name) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            prefs(context).edit().remove(localNameKey(type)).apply();
        } else {
            prefs(context).edit().putString(localNameKey(type), value).apply();
        }
    }

    private static String localNameKey(DataType type) {
        return type == DataType.GEOIP
                ? Constants.GEOIP_LOCAL_NAME_PREF_KEY : Constants.GEOSITE_LOCAL_NAME_PREF_KEY;
    }

    public static long getLastUpdated(Context context) {
        return prefs(context).getLong(Constants.GEO_LAST_UPDATED_PREF_KEY, 0L);
    }

    public static void setLastUpdated(Context context, long millis) {
        prefs(context).edit().putLong(Constants.GEO_LAST_UPDATED_PREF_KEY, millis).apply();
    }

    public static void resetSettings(Context context) {
        cancelAutoUpdate();
        prefs(context).edit()
                .remove(Constants.GEOIP_URL_PREF_KEY)
                .remove(Constants.GEOSITE_URL_PREF_KEY)
                .remove(Constants.GEO_AUTO_UPDATE_PREF_KEY)
                .remove(Constants.GEO_ENABLED_PREF_KEY)
                .remove(Constants.GEO_SOURCE_MODE_PREF_KEY)
                .remove(Constants.GEOIP_LOCAL_NAME_PREF_KEY)
                .remove(Constants.GEOSITE_LOCAL_NAME_PREF_KEY)
                .remove(Constants.GEOIP_ETAG_PREF_KEY)
                .remove(Constants.GEOIP_LAST_MODIFIED_PREF_KEY)
                .remove(Constants.GEOSITE_ETAG_PREF_KEY)
                .remove(Constants.GEOSITE_LAST_MODIFIED_PREF_KEY)
                .apply();
    }

    public static boolean isValidUrl(String url) {
        if (url == null) {
            return false;
        }
        String s = url.trim();
        if (s.isEmpty()) {
            return false;
        }
        try {
            URI uri = new URI(s);
            String scheme = uri.getScheme();
            if (scheme == null) {
                return false;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if ("http".equals(scheme) || "https".equals(scheme)) {
                return uri.getHost() != null && !uri.getHost().isEmpty();
            }
            if ("file".equals(scheme)) {
                return uri.getPath() != null && !uri.getPath().isEmpty();
            }
            return false;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- index cache

    public static GeoFileIndex getIndex(Context context, DataType type) {
        File file = fileFor(context, type);
        if (!file.isFile()) {
            return null;
        }
        long size = file.length();
        long mtime = file.lastModified();
        CacheEntry cached = CACHE[type.ordinal()];
        if (cached != null && cached.size == size && cached.mtime == mtime) {
            return cached.index;
        }
        synchronized (CACHE_LOCK) {
            cached = CACHE[type.ordinal()];
            if (cached != null && cached.size == size && cached.mtime == mtime) {
                return cached.index;
            }
            try {
                long startedNs = System.nanoTime();
                GeoFileIndex index = GeoDataParser.scan(file, type);
                long elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L;
                CACHE[type.ordinal()] = new CacheEntry(size, mtime, index, null);
                XLog.tag(TAG).i("Scanned %s [categories=%d, records=%d, skipped=%d, ms=%d]",
                        file.getName(), index.totalCategories, index.totalRecords,
                        index.skippedRecords, elapsedMs);
                return index;
            } catch (IOException | GeoFormatException | RuntimeException | OutOfMemoryError e) {
                String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                CACHE[type.ordinal()] = new CacheEntry(size, mtime, null, error);
                XLog.tag(TAG).w("Failed to scan %s: %s", file.getName(), error);
                return null;
            }
        }
    }

    public static String getIndexError(Context context, DataType type) {
        File file = fileFor(context, type);
        if (!file.isFile()) {
            return ERROR_MISSING;
        }
        long size = file.length();
        long mtime = file.lastModified();
        CacheEntry cached = CACHE[type.ordinal()];
        if (cached != null && cached.size == size && cached.mtime == mtime) {
            return cached.error;
        }
        return null;
    }

    public static List<CategoryInfo> getCategories(Context context, DataType type) {
        if (!isActive(context)) {
            return Collections.emptyList();
        }
        GeoFileIndex index = getIndex(context, type);
        return index == null ? Collections.emptyList() : index.categories;
    }

    public static void invalidateCache(DataType type) {
        synchronized (CACHE_LOCK) {
            CACHE[type.ordinal()] = null;
        }
    }

    public static GeoStatus getStatus(Context context) {
        GeoFileIndex geoip = getIndex(context, DataType.GEOIP);
        GeoFileIndex geosite = getIndex(context, DataType.GEOSITE);
        File geoipFile = geoipFile(context);
        File geositeFile = geositeFile(context);
        String geoipError = geoip == null
                ? (geoipFile.isFile() ? getIndexError(context, DataType.GEOIP) : ERROR_MISSING)
                : null;
        String geositeError = geosite == null
                ? (geositeFile.isFile() ? getIndexError(context, DataType.GEOSITE) : ERROR_MISSING)
                : null;
        return new GeoStatus(
                geoip != null, geosite != null,
                geoipError, geositeError,
                getLastUpdated(context),
                geoipFile.isFile() ? geoipFile.length() : 0L,
                geositeFile.isFile() ? geositeFile.length() : 0L,
                geoip != null ? geoip.totalCategories : 0,
                geosite != null ? geosite.totalCategories : 0,
                geoip != null ? geoip.totalRecords : 0,
                geosite != null ? geosite.totalRecords : 0);
    }

    // ---------------------------------------------------------------- update

    public static UpdateSummary updateAll(Context context, UpdateCallback callback) {
        return updateAll(context, callback, false);
    }

    private static UpdateSummary updateAll(Context context, UpdateCallback callback, boolean notify) {
        Context app = context.getApplicationContext();
        if (!UPDATE_IN_PROGRESS.compareAndSet(false, true)) {
            return new UpdateSummary(
                    FileUpdateResult.error(DataType.GEOIP, ERROR_BUSY, null),
                    FileUpdateResult.error(DataType.GEOSITE, ERROR_BUSY, null),
                    true);
        }
        try {
            FileUpdateResult geoip = updateOne(app, DataType.GEOIP, getGeoipUrl(app), callback);
            FileUpdateResult geosite = updateOne(app, DataType.GEOSITE, getGeositeUrl(app), callback);
            boolean changed = (geoip.success && !geoip.notModified)
                    || (geosite.success && !geosite.notModified);
            if (geoip.success && geosite.success
                    && geoipFile(app).isFile() && geositeFile(app).isFile()) {
                setLastUpdated(app, System.currentTimeMillis());
            }
            if (changed) {
                saveLocalFileName(app, DataType.GEOIP, null);
                saveLocalFileName(app, DataType.GEOSITE, null);
                IndexPrebuilder.prebuildAsync(app);
            }
            XLog.tag(TAG).i("Geo update finished [geoip=%s, geosite=%s]",
                    geoip.success ? (geoip.notModified ? "not-modified" : "updated") : geoip.errorCode,
                    geosite.success ? (geosite.notModified ? "not-modified" : "updated") : geosite.errorCode);
            UpdateSummary summary = new UpdateSummary(geoip, geosite, false);
            if (notify) {
                GeoUpdateNotifier.notifyAutoUpdateResult(app, summary);
            }
            return summary;
        } finally {
            UPDATE_IN_PROGRESS.set(false);
        }
    }

    public static FileUpdateResult importLocalFile(Context context, DataType type, Uri uri) {
        Context app = context.getApplicationContext();
        if (uri == null) {
            return FileUpdateResult.error(type, ERROR_IO, "null uri");
        }
        if (!UPDATE_IN_PROGRESS.compareAndSet(false, true)) {
            return FileUpdateResult.error(type, ERROR_BUSY, null);
        }
        File dir = geoDir(app);
        File target = fileFor(app, type);
        File temp = new File(dir, target.getName() + ".local.tmp");
        if (temp.exists()) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
        try {
            InputStream in;
            try {
                in = app.getContentResolver().openInputStream(uri);
            } catch (SecurityException e) {
                return FileUpdateResult.error(type, ERROR_IO, e.getMessage());
            }
            if (in == null) {
                return FileUpdateResult.error(type, ERROR_IO, "open failed");
            }
            try {
                copyToFile(in, temp, -1, type, null);
            } finally {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
            if (temp.length() == 0L) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, ERROR_INVALID_FILE, "empty");
            }
            if (!decompressIfGzip(temp)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, ERROR_INVALID_FILE, "gzip");
            }
            try {
                GeoDataParser.scan(temp, type);
            } catch (IOException | GeoFormatException | RuntimeException | OutOfMemoryError e) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, ERROR_INVALID_FILE,
                        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            boolean same = sameContent(target, temp);
            if (same) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                clearValidators(app, type);
                setLastUpdated(app, System.currentTimeMillis());
                return FileUpdateResult.ok(type, true);
            }
            if (!replaceFile(temp, target)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, ERROR_IO, "rename");
            }
            clearValidators(app, type);
            invalidateCache(type);
            DomainListIndex.invalidateAll(app);
            IpRoutingIndex.invalidateAll(app);
            setLastUpdated(app, System.currentTimeMillis());
            IndexPrebuilder.prebuildAsync(app);
            XLog.tag(TAG).i("Local geo file imported [type=%s, size=%d]", type, target.length());
            return FileUpdateResult.ok(type, false);
        } catch (IOException | RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return FileUpdateResult.error(type, ERROR_IO,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            UPDATE_IN_PROGRESS.set(false);
        }
    }

    public static void maybeAutoUpdateAsync(Context context) {
        Context app = context.getApplicationContext();
        GeoAutoUpdateMode mode = getAutoUpdateMode(app);
        if (!isOnlineMode(app) || mode == GeoAutoUpdateMode.NEVER) {
            cancelAutoUpdate();
            return;
        }
        long now = System.currentTimeMillis();
        boolean missing = !geoipFile(app).isFile() || !geositeFile(app).isFile();
        long last = getLastUpdated(app);
        long dueAt = missing || last <= 0 ? now : last + mode.intervalMillis;
        long delay = Math.max(0L, dueAt - now);
        scheduleAutoUpdate(app, delay);
    }

    private static void scheduleAutoUpdate(Context app, long delayMs) {
        synchronized (SCHEDULE_LOCK) {
            if (autoUpdateFuture != null) {
                autoUpdateFuture.cancel(false);
            }
            autoUpdateFuture = SCHEDULER.schedule(
                    () -> EXECUTOR.execute(() -> runAutoUpdate(app)),
                    Math.max(0L, delayMs),
                    TimeUnit.MILLISECONDS);
        }
    }

    private static void cancelAutoUpdate() {
        synchronized (SCHEDULE_LOCK) {
            if (autoUpdateFuture != null) {
                autoUpdateFuture.cancel(false);
                autoUpdateFuture = null;
            }
        }
    }

    private static void runAutoUpdate(Context app) {
        GeoAutoUpdateMode mode = getAutoUpdateMode(app);
        if (!isOnlineMode(app) || mode == GeoAutoUpdateMode.NEVER) {
            return;
        }
        UpdateSummary summary;
        try {
            summary = updateAll(app, null, true);
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("Auto-update failed: %s", e.getMessage());
            if (isOnlineMode(app) && getAutoUpdateMode(app) != GeoAutoUpdateMode.NEVER) {
                scheduleAutoUpdate(app, AUTO_UPDATE_RETRY_MS);
            }
            return;
        }
        if (!isOnlineMode(app) || getAutoUpdateMode(app) == GeoAutoUpdateMode.NEVER) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = getLastUpdated(app);
        long dueAt = last <= 0 ? now : last + mode.intervalMillis;
        long delay = Math.max(summary.allSuccess() ? 0L : AUTO_UPDATE_RETRY_MS, dueAt - now);
        scheduleAutoUpdate(app, delay);
    }

    private static FileUpdateResult updateOne(Context context, DataType type, String url,
                                              UpdateCallback callback) {
        if (!isValidUrl(url)) {
            return FileUpdateResult.error(type, ERROR_INVALID_URL, url);
        }
        File dir = geoDir(context);
        File target = fileFor(context, type);
        File temp = new File(dir, target.getName() + ".tmp");
        if (temp.exists()) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
        try {
            DownloadResult download = download(context, type, url, temp, callback);
            if (!download.success) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, download.errorCode, download.errorDetail);
            }
            if (download.notModified) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.ok(type, true);
            }
            if (!decompressIfGzip(temp)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, ERROR_INVALID_FILE, "gzip");
            }
            if (callback != null) {
                callback.onProgress(type, 95);
            }
            try {
                GeoDataParser.scan(temp, type);
            } catch (IOException | GeoFormatException | RuntimeException e) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, ERROR_INVALID_FILE,
                        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            boolean same = sameContent(target, temp);
            if (same) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                saveValidators(context, type, download);
                if (callback != null) {
                    callback.onProgress(type, 100);
                }
                return FileUpdateResult.ok(type, true);
            }
            if (!replaceFile(temp, target)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return FileUpdateResult.error(type, ERROR_IO, "rename");
            }
            saveValidators(context, type, download);
            invalidateCache(type);
            DomainListIndex.invalidateAll(context);
            IpRoutingIndex.invalidateAll(context);
            if (callback != null) {
                callback.onProgress(type, 100);
            }
            return FileUpdateResult.ok(type, false);
        } catch (RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return FileUpdateResult.error(type, ERROR_IO,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static final class DownloadResult {
        final boolean success;
        final boolean notModified;
        final String errorCode;
        final String errorDetail;
        final String etag;
        final String lastModified;

        DownloadResult(boolean success, boolean notModified, String errorCode, String errorDetail,
                       String etag, String lastModified) {
            this.success = success;
            this.notModified = notModified;
            this.errorCode = errorCode;
            this.errorDetail = errorDetail;
            this.etag = etag;
            this.lastModified = lastModified;
        }

        static DownloadResult ok(boolean notModified, String etag, String lastModified) {
            return new DownloadResult(true, notModified, null, null, etag, lastModified);
        }

        static DownloadResult error(String code, String detail) {
            return new DownloadResult(false, false, code, detail, null, null);
        }
    }

    private static DownloadResult download(Context context, DataType type, String urlString,
                                           File temp, UpdateCallback callback) {
        URI uri;
        try {
            uri = new URI(urlString);
        } catch (URISyntaxException e) {
            return DownloadResult.error(ERROR_INVALID_URL, urlString);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ("file".equals(scheme)) {
            File source;
            try {
                source = new File(uri);
            } catch (IllegalArgumentException e) {
                return DownloadResult.error(ERROR_INVALID_URL, urlString);
            }
            if (!source.isFile()) {
                return DownloadResult.error(ERROR_IO, "file not found");
            }
            try (InputStream in = new BufferedInputStream(new FileInputStream(source), 64 * 1024)) {
                copyToFile(in, temp, source.length(), type, callback);
                return DownloadResult.ok(false, null, null);
            } catch (IOException e) {
                return DownloadResult.error(ERROR_IO, e.getMessage());
            }
        }
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return DownloadResult.error(ERROR_INVALID_URL, urlString);
        }
        URL startUrl;
        try {
            startUrl = uri.toURL();
        } catch (Exception e) {
            return DownloadResult.error(ERROR_INVALID_URL, urlString);
        }
        Network vpnNetwork = GeoNetwork.findVpnNetwork(context);
        Network directNetwork = GeoNetwork.findDirectNetwork(context);
        if (vpnNetwork != null) {
            XLog.tag(TAG).i("Geo download via VPN [type=%s, url=%s]", type, urlString);
            DownloadResult vpnResult = downloadHttp(context, type, startUrl, temp, callback, vpnNetwork);
            if (vpnResult.success) {
                return vpnResult;
            }
            XLog.tag(TAG).w("Geo download via VPN failed [type=%s, error=%s, detail=%s]; falling back to direct network",
                    type, vpnResult.errorCode, vpnResult.errorDetail);
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            DownloadResult directResult = downloadHttp(context, type, startUrl, temp, callback, directNetwork);
            if (directResult.success) {
                XLog.tag(TAG).i("Geo download via direct network succeeded after VPN failure [type=%s]", type);
            }
            return directResult;
        }
        XLog.tag(TAG).i("Geo download via direct network [type=%s, url=%s]", type, urlString);
        return downloadHttp(context, type, startUrl, temp, callback, directNetwork);
    }

    private static DownloadResult downloadHttp(Context context, DataType type, URL startUrl,
                                               File temp, UpdateCallback callback, Network network) {
        URL current = startUrl;
        String etag = prefs(context).getString(etagKey(type), null);
        String lastModified = prefs(context).getString(lastModifiedKey(type), null);
        for (int redirects = 0; redirects < 6; redirects++) {
            HttpURLConnection conn = null;
            try {
                URLConnection raw = GeoNetwork.openConnection(current, network);
                if (!(raw instanceof HttpURLConnection)) {
                    return DownloadResult.error(ERROR_HTTP, "not an HTTP connection");
                }
                conn = (HttpURLConnection) raw;
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", "FptnClient-Android");
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (etag != null && !etag.isEmpty()) {
                    conn.setRequestProperty("If-None-Match", etag);
                }
                if (lastModified != null && !lastModified.isEmpty()) {
                    conn.setRequestProperty("If-Modified-Since", lastModified);
                }
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    conn.disconnect();
                    return DownloadResult.ok(true, etag, lastModified);
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (location == null || location.isEmpty()) {
                        return DownloadResult.error(ERROR_HTTP, "redirect without location");
                    }
                    current = new URL(current, location);
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    conn.disconnect();
                    return DownloadResult.error(ERROR_HTTP, "HTTP " + code);
                }
                String newEtag = conn.getHeaderField("ETag");
                String newLastModified = conn.getHeaderField("Last-Modified");
                long contentLength = conn.getContentLengthLong();
                InputStream in = conn.getInputStream();
                String encoding = conn.getContentEncoding();
                if ("gzip".equalsIgnoreCase(encoding)) {
                    in = new GZIPInputStream(in);
                }
                try {
                    copyToFile(in, temp, contentLength, type, callback);
                } finally {
                    in.close();
                    conn.disconnect();
                }
                return DownloadResult.ok(false, newEtag, newLastModified);
            } catch (IOException e) {
                if (conn != null) {
                    conn.disconnect();
                }
                String detail = e.getClass().getSimpleName() + ": " + e.getMessage();
                XLog.tag(TAG).w("Geo HTTP failed [type=%s, url=%s, error=%s]", type, current, detail);
                return DownloadResult.error(ERROR_NETWORK, detail);
            }
        }
        return DownloadResult.error(ERROR_HTTP, "too many redirects");
    }

    private static void copyToFile(InputStream in, File temp, long total,
                                   DataType type, UpdateCallback callback) throws IOException {
        if (callback != null) {
            callback.onProgress(type, total > 0 ? 0 : -1);
        }
        int lastPercent = -1;
        long copied = 0;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(temp), 64 * 1024)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                copied += read;
                if (callback != null && total > 0) {
                    int percent = (int) Math.min(90, copied * 90 / total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        callback.onProgress(type, percent);
                    }
                }
            }
        }
    }

    private static boolean decompressIfGzip(File file) {
        try (InputStream raw = new FileInputStream(file)) {
            int b1 = raw.read();
            int b2 = raw.read();
            if (b1 != 0x1F || b2 != 0x8B) {
                return true;
            }
        } catch (IOException e) {
            return false;
        }
        File out = new File(file.getParentFile(), file.getName() + ".gunzip");
        try (InputStream in = new GZIPInputStream(
                new BufferedInputStream(new FileInputStream(file), 64 * 1024));
             OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 64 * 1024)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                os.write(buffer, 0, read);
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            return false;
        }
        if (!replaceFile(out, file)) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            return false;
        }
        return true;
    }

    private static boolean sameContent(File a, File b) {
        if (!a.isFile() || !b.isFile()) {
            return false;
        }
        if (a.length() != b.length()) {
            return false;
        }
        try (InputStream inA = new BufferedInputStream(new FileInputStream(a), 64 * 1024);
             InputStream inB = new BufferedInputStream(new FileInputStream(b), 64 * 1024)) {
            byte[] bufA = new byte[64 * 1024];
            byte[] bufB = new byte[64 * 1024];
            while (true) {
                int readA = inA.read(bufA);
                int readB = inB.read(bufB);
                if (readA != readB) {
                    return false;
                }
                if (readA <= 0) {
                    return true;
                }
                for (int i = 0; i < readA; i++) {
                    if (bufA[i] != bufB[i]) {
                        return false;
                    }
                }
            }
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean replaceFile(File temp, File target) {
        if (temp.renameTo(target)) {
            return true;
        }
        //noinspection ResultOfMethodCallIgnored
        target.delete();
        if (temp.renameTo(target)) {
            return true;
        }
        //noinspection ResultOfMethodCallIgnored
        temp.delete();
        return false;
    }

    private static String etagKey(DataType type) {
        return type == DataType.GEOIP
                ? Constants.GEOIP_ETAG_PREF_KEY : Constants.GEOSITE_ETAG_PREF_KEY;
    }

    private static String lastModifiedKey(DataType type) {
        return type == DataType.GEOIP
                ? Constants.GEOIP_LAST_MODIFIED_PREF_KEY : Constants.GEOSITE_LAST_MODIFIED_PREF_KEY;
    }

    private static void clearValidators(Context context, DataType type) {
        prefs(context).edit()
                .remove(etagKey(type))
                .remove(lastModifiedKey(type))
                .apply();
    }

    private static void saveValidators(Context context, DataType type, DownloadResult result) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (result.etag != null && !result.etag.isEmpty()) {
            editor.putString(etagKey(type), result.etag);
        } else if (result.etag == null) {
            editor.remove(etagKey(type));
        }
        if (result.lastModified != null && !result.lastModified.isEmpty()) {
            editor.putString(lastModifiedKey(type), result.lastModified);
        } else if (result.lastModified == null) {
            editor.remove(lastModifiedKey(type));
        }
        editor.apply();
    }

    /** Human-readable one-line summary for logs. */
    public static String describe(GeoFileIndex index) {
        if (index == null) {
            return "none";
        }
        return index.type + "[categories=" + index.totalCategories
                + ", records=" + index.totalRecords
                + ", skipped=" + index.skippedRecords
                + ", suffix=" + index.totalSuffix
                + ", full=" + index.totalFull
                + ", regex=" + index.totalRegex
                + ", plain=" + index.totalPlain
                + ", ipv4=" + index.totalIpv4
                + ", ipv6=" + index.totalIpv6 + "]";
    }
}
