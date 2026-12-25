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

package org.fptn.vpn.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.R;
import org.fptn.vpn.core.common.Constants;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Compact lookup index for the always-excluded app packages: the bundled raw list
 * ({@code res/raw/always_excluded_apps.txt}) plus the remotely synced list
 * ({@code filesDir/remote_excluded_apps.txt}).
 *
 * Packages are stored as sorted 128-bit hashes in a memory-mapped file (16 bytes
 * per package), so a multi-million-entry exclusion list costs no heap and every
 * lookup is a binary search, O(log n). The index is rebuilt when the app version
 * changes (bundled list updated) or when the remote file changes.
 */
public final class AppExclusionIndex {
    private static final String TAG = "AppExclusionIndex";
    private static final int MAGIC = 0x46414549;   // "FAEI"
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 36;      // magic, version, appVersion, remoteSize, remoteMtime, count, reserved
    private static final int ENTRY_SIZE = 16;
    private static final String INDEX_FILE = "always_excluded_apps.idx";
    private static final String REMOTE_FILE = "remote_excluded_apps.txt";
    private static final int IO_BUFFER = 64 * 1024;

    private static final Object LOCK = new Object();
    private static final AtomicReference<AppExclusionIndex> CACHE = new AtomicReference<>();
    private static final AtomicInteger GENERATION = new AtomicInteger();

    private final ByteBuffer buf;
    private final int count;
    private final int appVersion;
    private final long remoteSize;
    private final long remoteMtime;

    private AppExclusionIndex(ByteBuffer buf, int count, int appVersion, long remoteSize, long remoteMtime) {
        this.buf = buf;
        this.count = count;
        this.appVersion = appVersion;
        this.remoteSize = remoteSize;
        this.remoteMtime = remoteMtime;
    }

    public static File getRemoteFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), REMOTE_FILE);
    }

    private static File getIndexFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), INDEX_FILE);
    }

    public static void invalidate() {
        GENERATION.incrementAndGet();
        CACHE.set(null);
    }

    public static AppExclusionIndex loadOrBuild(Context context) {
        Context app = context.getApplicationContext();
        migrateLegacyRemote(app);
        int appVersion = AppVersion.code(app);
        File remote = getRemoteFile(app);
        long remoteSize = remote.exists() ? remote.length() : 0;
        long remoteMtime = remote.exists() ? remote.lastModified() : 0;
        AppExclusionIndex cached = CACHE.get();
        if (cached != null && cached.matches(appVersion, remoteSize, remoteMtime)) {
            return cached;
        }
        synchronized (LOCK) {
            int generation = GENERATION.get();
            cached = CACHE.get();
            if (cached != null && cached.matches(appVersion, remoteSize, remoteMtime)) {
                return cached;
            }
            File indexFile = getIndexFile(app);
            AppExclusionIndex loaded = tryMap(indexFile, appVersion, remoteSize, remoteMtime);
            if (loaded == null) {
                loaded = build(app, indexFile, appVersion, remoteSize, remoteMtime);
            }
            if (GENERATION.get() == generation) {
                CACHE.set(loaded);
            }
            return loaded;
        }
    }

    /** True when the lowercased package name is in the exclusion list. */
    public boolean contains(String packageName) {
        if (buf == null || count == 0 || packageName == null || packageName.isEmpty()) {
            return false;
        }
        long a = hash1(packageName);
        long b = hash2(packageName);
        int lo = 0;
        int hi = count - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long m = buf.getLong(HEADER_SIZE + mid * ENTRY_SIZE);
            if (m < a) {
                lo = mid + 1;
            } else if (m > a) {
                hi = mid - 1;
            } else {
                int i = mid;
                while (i >= 0 && buf.getLong(HEADER_SIZE + i * ENTRY_SIZE) == a) {
                    if (buf.getLong(HEADER_SIZE + i * ENTRY_SIZE + 8) == b) {
                        return true;
                    }
                    i--;
                }
                i = mid + 1;
                while (i < count && buf.getLong(HEADER_SIZE + i * ENTRY_SIZE) == a) {
                    if (buf.getLong(HEADER_SIZE + i * ENTRY_SIZE + 8) == b) {
                        return true;
                    }
                    i++;
                }
                return false;
            }
        }
        return false;
    }

    /**
     * Older releases cached the remotely synced list as a SharedPreferences string
     * set. Move it into the remote file once so the previously synced packages keep
     * applying until the next sync.
     */
    private static void migrateLegacyRemote(Context app) {
        SharedPreferences prefs = app.getSharedPreferences(
                Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        if (!prefs.contains(Constants.REMOTE_EXCLUDED_APPS_PREF_KEY)) {
            return;
        }
        Set<String> legacy = null;
        try {
            legacy = prefs.getStringSet(Constants.REMOTE_EXCLUDED_APPS_PREF_KEY, null);
        } catch (ClassCastException ignored) {
        }
        File remote = getRemoteFile(app);
        if (legacy != null && !legacy.isEmpty() && !remote.exists()) {
            File tmp = new File(remote.getParentFile(), remote.getName() + ".tmp");
            try (BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), IO_BUFFER)) {
                for (String pkg : legacy) {
                    if (pkg == null) {
                        continue;
                    }
                    String p = pkg.trim();
                    if (p.isEmpty()) {
                        continue;
                    }
                    writer.write(p);
                    writer.write('\n');
                }
                writer.flush();
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return;
            }
            if (!tmp.renameTo(remote)) {
                //noinspection ResultOfMethodCallIgnored
                remote.delete();
                if (!tmp.renameTo(remote)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return;
                }
            }
        }
        prefs.edit().remove(Constants.REMOTE_EXCLUDED_APPS_PREF_KEY).apply();
    }

    private boolean matches(int appVersion, long remoteSize, long remoteMtime) {
        return this.appVersion == appVersion
                && this.remoteSize == remoteSize
                && this.remoteMtime == remoteMtime;
    }

    private static AppExclusionIndex empty(int appVersion, long remoteSize, long remoteMtime) {
        return new AppExclusionIndex(null, 0, appVersion, remoteSize, remoteMtime);
    }

    private static AppExclusionIndex build(Context app, File indexFile,
                                           int appVersion, long remoteSize, long remoteMtime) {
        long startedAt = System.currentTimeMillis();
        try {
            LongList h1 = new LongList();
            LongList h2 = new LongList();
            try (InputStream in = app.getResources().openRawResource(R.raw.always_excluded_apps)) {
                readPackages(in, h1, h2);
            }
            File remote = getRemoteFile(app);
            if (remote.exists()) {
                try (InputStream in = new FileInputStream(remote)) {
                    readPackages(in, h1, h2);
                }
            }
            int count = h1.size;
            if (count > 1) {
                sortPairs(h1.data, h2.data, 0, count - 1);
                int n = 0;
                for (int i = 0; i < count; i++) {
                    if (n > 0 && h1.data[n - 1] == h1.data[i] && h2.data[n - 1] == h2.data[i]) {
                        continue;
                    }
                    h1.data[n] = h1.data[i];
                    h2.data[n] = h2.data[i];
                    n++;
                }
                count = n;
            }
            File tmp = new File(indexFile.getParentFile(), indexFile.getName() + ".tmp");
            try (DataOutputStream dos = new DataOutputStream(
                    new BufferedOutputStream(new FileOutputStream(tmp), IO_BUFFER))) {
                dos.writeInt(MAGIC);
                dos.writeInt(VERSION);
                dos.writeInt(appVersion);
                dos.writeLong(remoteSize);
                dos.writeLong(remoteMtime);
                dos.writeInt(count);
                dos.writeInt(0);
                for (int i = 0; i < count; i++) {
                    dos.writeLong(h1.data[i]);
                    dos.writeLong(h2.data[i]);
                }
                dos.flush();
            }
            if (!tmp.renameTo(indexFile)) {
                //noinspection ResultOfMethodCallIgnored
                indexFile.delete();
                if (!tmp.renameTo(indexFile)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return fromMemory(h1.data, h2.data, count, appVersion, remoteSize, remoteMtime);
                }
            }
            AppExclusionIndex mapped = tryMap(indexFile, appVersion, remoteSize, remoteMtime);
            if (mapped != null) {
                XLog.tag(TAG).i("Built exclusion index [packages=%d, ms=%d]",
                        count, System.currentTimeMillis() - startedAt);
                return mapped;
            }
            return fromMemory(h1.data, h2.data, count, appVersion, remoteSize, remoteMtime);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to build exclusion index: %s", e.getMessage());
            return empty(appVersion, remoteSize, remoteMtime);
        }
    }

    private static void readPackages(InputStream in, LongList h1, LongList h2) throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8), IO_BUFFER)) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (first) {
                    first = false;
                    if (line.startsWith("\uFEFF")) {
                        line = line.substring(1);
                    }
                }
                String pkg = line.trim();
                if (pkg.isEmpty() || pkg.startsWith("#")) {
                    continue;
                }
                pkg = pkg.toLowerCase(Locale.ROOT);
                h1.add(hash1(pkg));
                h2.add(hash2(pkg));
            }
        }
    }

    private static AppExclusionIndex fromMemory(long[] h1, long[] h2, int count,
                                                int appVersion, long remoteSize, long remoteMtime) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(HEADER_SIZE + count * ENTRY_SIZE);
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeInt(MAGIC);
            dos.writeInt(VERSION);
            dos.writeInt(appVersion);
            dos.writeLong(remoteSize);
            dos.writeLong(remoteMtime);
            dos.writeInt(count);
            dos.writeInt(0);
            for (int i = 0; i < count; i++) {
                dos.writeLong(h1[i]);
                dos.writeLong(h2[i]);
            }
            dos.flush();
            return new AppExclusionIndex(ByteBuffer.wrap(bos.toByteArray()), count,
                    appVersion, remoteSize, remoteMtime);
        } catch (IOException e) {
            return empty(appVersion, remoteSize, remoteMtime);
        }
    }

    private static AppExclusionIndex tryMap(File indexFile, int appVersion,
                                            long remoteSize, long remoteMtime) {
        if (!indexFile.exists() || indexFile.length() < HEADER_SIZE) {
            return null;
        }
        try (RandomAccessFile raf = new RandomAccessFile(indexFile, "r")) {
            long length = raf.length();
            MappedByteBuffer mapped = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, length);
            if (mapped.capacity() < HEADER_SIZE) {
                return null;
            }
            if (mapped.getInt(0) != MAGIC || mapped.getInt(4) != VERSION) {
                return null;
            }
            if (mapped.getInt(8) != appVersion
                    || mapped.getLong(12) != remoteSize
                    || mapped.getLong(20) != remoteMtime) {
                return null;
            }
            int count = mapped.getInt(28);
            if (count < 0 || HEADER_SIZE + (long) count * ENTRY_SIZE != length) {
                return null;
            }
            return new AppExclusionIndex(mapped, count, appVersion, remoteSize, remoteMtime);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static long fmix64(long k) {
        k ^= k >>> 33;
        k *= 0xff51afd7ed558ccdL;
        k ^= k >>> 33;
        k *= 0xc4ceb9fe1a85ec53L;
        k ^= k >>> 33;
        return k;
    }

    private static long hash1(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return fmix64(h);
    }

    private static long hash2(String s) {
        long h = 0x9e3779b97f4a7c15L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x9e3779b185ebca87L;
        }
        return fmix64(h);
    }

    private static long median(long a, long b, long c) {
        if (a < b) {
            if (b < c) return b;
            return a < c ? c : a;
        }
        if (a < c) return a;
        return b < c ? c : b;
    }

    private static void sortPairs(long[] a, long[] b, int lo, int hi) {
        while (lo < hi) {
            if (hi - lo < 16) {
                for (int i = lo + 1; i <= hi; i++) {
                    long ka = a[i];
                    long kb = b[i];
                    int j = i - 1;
                    while (j >= lo && a[j] > ka) {
                        a[j + 1] = a[j];
                        b[j + 1] = b[j];
                        j--;
                    }
                    a[j + 1] = ka;
                    b[j + 1] = kb;
                }
                return;
            }
            long pivot = median(a[lo], a[(lo + hi) >>> 1], a[hi]);
            int i = lo;
            int j = hi;
            while (i <= j) {
                while (a[i] < pivot) {
                    i++;
                }
                while (a[j] > pivot) {
                    j--;
                }
                if (i <= j) {
                    long ta = a[i];
                    a[i] = a[j];
                    a[j] = ta;
                    long tb = b[i];
                    b[i] = b[j];
                    b[j] = tb;
                    i++;
                    j--;
                }
            }
            if (j - lo < hi - i) {
                sortPairs(a, b, lo, j);
                lo = i;
            } else {
                sortPairs(a, b, i, hi);
                hi = j;
            }
        }
    }

    private static final class LongList {
        long[] data = new long[16];
        int size;

        void add(long v) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size++] = v;
        }
    }
}
