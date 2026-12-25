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

import com.elvishew.xlog.XLog;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Pulls always_excluded_apps from GitHub so the exclusion list can grow
// between app releases. Runs off the VPN's own executor so a slow/unreachable fetch can never
// delay connect/reconnect/disconnect; a fetched list only takes effect on the next connection,
// never the one in progress.
//
// The response is streamed line by line into a file (constant memory), so a
// multi-million-entry remote list never materializes as a Set<String> in the heap.
public final class RemoteExclusionListSync {

    private static final String TAG = "RemoteExclusionListSync";

    private static final String APPS_URL =
            "https://raw.githubusercontent.com/fptn-project/FptnClient-Android/refs/heads/develop/app/src/main/res/raw/always_excluded_apps.txt";

    private static final long MIN_SYNC_INTERVAL_MILLIS = TimeUnit.HOURS.toMillis(6);
    private static final int TIMEOUT_MILLIS = 15_000;
    private static final int IO_BUFFER = 64 * 1024;

    // Legacy XML format fallback: the remote file used to be a <string-array> resource.
    private static final Pattern ITEM_PATTERN = Pattern.compile("<item>([^<]+)</item>");

    private static final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean syncInFlight = new AtomicBoolean(false);

    private RemoteExclusionListSync() {
    }

    // Call on every successful VPN connection; internally rate-limited so calling it often is
    // harmless. Returns immediately, sync happens on a dedicated background thread.
    public static void syncIfDue(Context context) {
        long lastSync = SharedPrefUtils.getRemoteListsLastSyncDate(context);
        if (System.currentTimeMillis() - lastSync < MIN_SYNC_INTERVAL_MILLIS) {
            return;
        }
        if (!syncInFlight.compareAndSet(false, true)) {
            return;
        }
        Context appContext = context.getApplicationContext();
        executorService.execute(() -> {
            try {
                syncNow(appContext);
            } finally {
                syncInFlight.set(false);
            }
        });
    }

    private static void syncNow(Context context) {
        XLog.tag(TAG).i("Remote exclusion list sync started");
        File remote = AppExclusionIndex.getRemoteFile(context);
        File tmp = new File(remote.getParentFile(), remote.getName() + ".tmp");
        int count;
        try {
            count = fetchToFile(APPS_URL, tmp);
        } catch (IOException e) {
            XLog.tag(TAG).w("Remote exclusion list sync failed: %s", e.getMessage());
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (count == 0) {
            XLog.tag(TAG).w("Remote exclusion list sync returned no packages, keeping previous cache");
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
                XLog.tag(TAG).w("Failed to replace remote exclusion list file");
                return;
            }
        }
        AppExclusionIndex.invalidate();
        AppExclusionIndex.loadOrBuild(context);
        SharedPrefUtils.saveRemoteListsLastSyncDate(context, System.currentTimeMillis());
        XLog.tag(TAG).i("Remote exclusion list sync finished [apps=%d]", count);
    }

    private static int fetchToFile(String urlString, File tmp) throws IOException {
        long startMillis = System.currentTimeMillis();
        HttpURLConnection connection = (HttpURLConnection) new URL(urlString).openConnection();
        connection.setConnectTimeout(TIMEOUT_MILLIS);
        connection.setReadTimeout(TIMEOUT_MILLIS);
        connection.setRequestMethod("GET");
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                long tookMillis = System.currentTimeMillis() - startMillis;
                XLog.tag(TAG).w("GET %s -> HTTP %d [%dms]", urlString, code, tookMillis);
                throw new IOException("HTTP " + code + " for " + urlString);
            }
            int count = 0;
            boolean xml = false;
            boolean first = true;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8), IO_BUFFER);
                 BufferedWriter writer = new BufferedWriter(
                         new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), IO_BUFFER)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (first) {
                        first = false;
                        if (line.startsWith("\uFEFF")) {
                            line = line.substring(1);
                        }
                        String head = line.trim();
                        if (head.startsWith("<?xml") || head.startsWith("<resources") || head.contains("<item>")) {
                            xml = true;
                        }
                    }
                    if (xml) {
                        Matcher matcher = ITEM_PATTERN.matcher(line);
                        while (matcher.find()) {
                            String pkg = matcher.group(1).trim();
                            if (isValidPackage(pkg)) {
                                writer.write(pkg);
                                writer.write('\n');
                                count++;
                            }
                        }
                    } else {
                        String pkg = line.trim();
                        if (pkg.isEmpty() || pkg.startsWith("#")) {
                            continue;
                        }
                        if (isValidPackage(pkg)) {
                            writer.write(pkg);
                            writer.write('\n');
                            count++;
                        }
                    }
                }
                writer.flush();
            }
            long tookMillis = System.currentTimeMillis() - startMillis;
            XLog.tag(TAG).i("GET %s -> HTTP %d, %d packages [%dms]", urlString, code, count, tookMillis);
            return count;
        } catch (IOException e) {
            long tookMillis = System.currentTimeMillis() - startMillis;
            XLog.tag(TAG).w("GET %s -> failed after %dms: %s", urlString, tookMillis, e.getMessage());
            throw e;
        } finally {
            connection.disconnect();
        }
    }

    private static boolean isValidPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.length() > 255) {
            return false;
        }
        for (int i = 0; i < pkg.length(); i++) {
            char c = pkg.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c < 0x20) {
                return false;
            }
        }
        return true;
    }
}
