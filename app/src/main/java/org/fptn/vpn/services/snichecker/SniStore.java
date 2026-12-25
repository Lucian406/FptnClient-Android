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

package org.fptn.vpn.services.snichecker;

import android.content.Context;
import android.content.SharedPreferences;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.database.AppDatabase;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;

/**
 * File-backed storage for the SNI auto-select list.
 *
 * The list is a plain UTF-8 text file (one site per line) in filesDir, so importing a
 * multi-million-line list is a streaming copy with constant memory instead of millions of
 * Room inserts. The scan cursor (how many lines were already checked) lives in a small
 * SharedPreferences file and is persisted periodically, so pause/stop/crash resumes from
 * the last checked line.
 *
 * Writes go to a temp file which is fsynced and atomically renamed over the list, so a
 * failed or interrupted import never destroys the previous list. The old Room table is
 * migrated once (streaming, keyset-paginated) and then cleared.
 */
public final class SniStore {
    private static final String TAG = "SniStore";
    private static final String PREFS = "sni_store";
    private static final String KEY_COUNT = "count";
    private static final String KEY_CHECKED = "checked";
    private static final String KEY_MIGRATED = "migrated";
    private static final String KEY_FILE_SIZE = "file_size";
    private static final String KEY_FILE_MTIME = "file_mtime";
    private static final String FILE_NAME = "sni_list.txt";
    private static final String TEMP_FILE_NAME = "sni_list.txt.tmp";
    private static final int MIGRATION_PAGE_SIZE = 5000;
    private static final int IO_BUFFER_SIZE = 64 * 1024;

    private SniStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static File getFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    private static File getTempFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), TEMP_FILE_NAME);
    }

    /**
     * Number of sites in the list. Self-heals the cached count when the file was replaced
     * or removed outside of the normal flow (e.g. process killed right after the rename).
     */
    public static int getCount(Context context) {
        Context app = context.getApplicationContext();
        File file = getFile(app);
        SharedPreferences p = prefs(app);
        if (!file.exists()) {
            if (p.getInt(KEY_COUNT, 0) != 0 || p.getInt(KEY_CHECKED, 0) != 0) {
                p.edit().putInt(KEY_COUNT, 0).putInt(KEY_CHECKED, 0).apply();
            }
            return 0;
        }
        long size = file.length();
        long mtime = file.lastModified();
        int count = p.getInt(KEY_COUNT, -1);
        if (count < 0 || p.getLong(KEY_FILE_SIZE, -1) != size || p.getLong(KEY_FILE_MTIME, -1) != mtime) {
            try {
                count = countLines(file);
            } catch (IOException e) {
                XLog.tag(TAG).e("Failed to count SNI lines: %s", e.getMessage());
                return Math.max(0, p.getInt(KEY_COUNT, 0));
            }
            p.edit()
                    .putInt(KEY_COUNT, count)
                    .putLong(KEY_FILE_SIZE, size)
                    .putLong(KEY_FILE_MTIME, mtime)
                    .apply();
        }
        return count;
    }

    public static int getCheckedCount(Context context) {
        Context app = context.getApplicationContext();
        int total = getCount(app);
        int checked = prefs(app).getInt(KEY_CHECKED, 0);
        if (checked < 0) {
            checked = 0;
        }
        if (checked > total) {
            checked = total;
        }
        return checked;
    }

    public static void setCheckedCount(Context context, int checked) {
        Context app = context.getApplicationContext();
        int total = getCount(app);
        if (checked < 0) {
            checked = 0;
        }
        if (checked > total) {
            checked = total;
        }
        prefs(app).edit().putInt(KEY_CHECKED, checked).apply();
    }

    public static void resetChecked(Context context) {
        prefs(context.getApplicationContext()).edit().putInt(KEY_CHECKED, 0).apply();
    }

    public static void clear(Context context) {
        Context app = context.getApplicationContext();
        synchronized (SniStore.class) {
            deleteQuietly(getFile(app));
            deleteQuietly(getTempFile(app));
            prefs(app).edit()
                    .putInt(KEY_COUNT, 0)
                    .putInt(KEY_CHECKED, 0)
                    .putLong(KEY_FILE_SIZE, 0)
                    .putLong(KEY_FILE_MTIME, 0)
                    .putBoolean(KEY_MIGRATED, true)
                    .apply();
        }
    }

    public static final class ImportResult {
        public final int count;
        public final SniImportError error;

        public ImportResult(int count, SniImportError error) {
            this.count = count;
            this.error = error;
        }

        public boolean isSuccess() {
            return error == null;
        }
    }

    public static ImportResult importFromStream(Context context, InputStream in, boolean strict) {
        return importFromStreams(context, Collections.singletonList(in), strict);
    }

    /**
     * Streams one or more text sources into the SNI list. Lines are trimmed; empty lines and
     * '#' comments are skipped; adjacent duplicates are collapsed. In strict mode (user file)
     * a line containing whitespace, a comma or a semicolon is rejected as "several sites on
     * one line". The old list stays untouched unless the whole import succeeds.
     */
    public static ImportResult importFromStreams(Context context, List<InputStream> streams, boolean strict) {
        Context app = context.getApplicationContext();
        synchronized (SniStore.class) {
            File temp = getTempFile(app);
            File target = getFile(app);
            int count = 0;
            boolean sawContent = false;
            String lastLine = null;
            try {
                deleteQuietly(temp);
                try (BufferedWriter writer = new BufferedWriter(
                        new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8), IO_BUFFER_SIZE)) {
                    for (InputStream in : streams) {
                        if (in == null) {
                            continue;
                        }
                        try (BufferedReader reader = new BufferedReader(
                                new InputStreamReader(in, StandardCharsets.UTF_8), IO_BUFFER_SIZE)) {
                            String line;
                            boolean first = true;
                            while ((line = reader.readLine()) != null) {
                                if (first) {
                                    first = false;
                                    if (line.startsWith("\uFEFF")) {
                                        line = line.substring(1);
                                    }
                                }
                                String trimmed = line.trim();
                                if (!trimmed.isEmpty()) {
                                    sawContent = true;
                                }
                                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                                    continue;
                                }
                                if (strict && containsSeparator(trimmed)) {
                                    deleteQuietly(temp);
                                    return new ImportResult(0, SniImportError.SITES_NOT_ONE_PER_LINE);
                                }
                                if (trimmed.equals(lastLine)) {
                                    continue;
                                }
                                writer.write(trimmed);
                                writer.write('\n');
                                lastLine = trimmed;
                                count++;
                            }
                        }
                    }
                    writer.flush();
                }
                if (count == 0) {
                    deleteQuietly(temp);
                    return new ImportResult(0, sawContent ? SniImportError.NO_VALID_SITES : SniImportError.FILE_EMPTY);
                }
                syncFile(temp);
                replaceFile(temp, target);
                storeMeta(app, target, count, 0, true);
                clearLegacyTable(app);
                return new ImportResult(count, null);
            } catch (IOException | RuntimeException e) {
                XLog.tag(TAG).e("Failed to import SNI list: %s", e.getMessage());
                deleteQuietly(temp);
                return new ImportResult(0, SniImportError.IO_ERROR);
            }
        }
    }

    /**
     * Migrates the legacy Room SNI table into the file once. Runs on a background thread
     * (Room forbids main-thread queries). If anything fails the old table stays intact and
     * the migration is retried on the next call.
     */
    public static void ensureMigrated(Context context) {
        Context app = context.getApplicationContext();
        SharedPreferences p = prefs(app);
        if (p.getBoolean(KEY_MIGRATED, false)) {
            return;
        }
        synchronized (SniStore.class) {
            if (p.getBoolean(KEY_MIGRATED, false)) {
                return;
            }
            File target = getFile(app);
            if (target.exists()) {
                p.edit().putBoolean(KEY_MIGRATED, true).apply();
                clearLegacyTable(app);
                return;
            }
            File temp = getTempFile(app);
            int count = 0;
            try {
                AppDatabase db = AppDatabase.getInstance(app);
                deleteQuietly(temp);
                try (BufferedWriter writer = new BufferedWriter(
                        new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8), IO_BUFFER_SIZE)) {
                    String last = "";
                    while (true) {
                        List<String> page = db.sniDAO().getSnisAfter(last, MIGRATION_PAGE_SIZE);
                        if (page == null || page.isEmpty()) {
                            break;
                        }
                        for (String sni : page) {
                            if (sni == null) {
                                continue;
                            }
                            String trimmed = sni.trim();
                            if (trimmed.isEmpty()) {
                                continue;
                            }
                            writer.write(trimmed);
                            writer.write('\n');
                            count++;
                        }
                        last = page.get(page.size() - 1);
                        if (page.size() < MIGRATION_PAGE_SIZE) {
                            break;
                        }
                    }
                    writer.flush();
                }
                if (count > 0) {
                    syncFile(temp);
                    replaceFile(temp, target);
                } else {
                    deleteQuietly(temp);
                }
                storeMeta(app, target, count, 0, true);
                clearLegacyTable(app);
            } catch (Exception e) {
                XLog.tag(TAG).e("SNI migration from DB failed: %s", e.getMessage());
                deleteQuietly(temp);
            }
        }
    }

    /**
     * Opens the list for sequential scanning, skipping {@code skipLines} already checked
     * lines without allocating strings for them.
     */
    public static BufferedReader openReader(Context context, int skipLines) throws IOException {
        File file = getFile(context);
        PushbackInputStream in = new PushbackInputStream(
                new BufferedInputStream(new FileInputStream(file), IO_BUFFER_SIZE), IO_BUFFER_SIZE);
        try {
            skipLines(in, skipLines);
            return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), IO_BUFFER_SIZE);
        } catch (IOException e) {
            in.close();
            throw e;
        }
    }

    private static void skipLines(PushbackInputStream in, int lines) throws IOException {
        if (lines <= 0) {
            return;
        }
        int remaining = lines;
        byte[] buf = new byte[IO_BUFFER_SIZE];
        while (remaining > 0) {
            int n = in.read(buf);
            if (n < 0) {
                return;
            }
            for (int i = 0; i < n; i++) {
                if (buf[i] == '\n') {
                    remaining--;
                    if (remaining == 0) {
                        int leftover = n - (i + 1);
                        if (leftover > 0) {
                            in.unread(buf, i + 1, leftover);
                        }
                        return;
                    }
                }
            }
        }
    }

    private static boolean containsSeparator(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == ',' || c == ';') {
                return true;
            }
        }
        return false;
    }

    private static int countLines(File file) throws IOException {
        int count = 0;
        byte[] buf = new byte[IO_BUFFER_SIZE];
        try (InputStream in = new FileInputStream(file)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    if (buf[i] == '\n') {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static void storeMeta(Context app, File target, int count, int checked, boolean migrated) {
        long size = target.exists() ? target.length() : 0;
        long mtime = target.exists() ? target.lastModified() : 0;
        prefs(app).edit()
                .putInt(KEY_COUNT, count)
                .putInt(KEY_CHECKED, checked)
                .putLong(KEY_FILE_SIZE, size)
                .putLong(KEY_FILE_MTIME, mtime)
                .putBoolean(KEY_MIGRATED, migrated)
                .apply();
    }

    private static void syncFile(File file) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(file, true)) {
            fos.getFD().sync();
        }
    }

    private static void replaceFile(File temp, File target) throws IOException {
        try {
            Files.move(temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            if (temp.renameTo(target)) {
                return;
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void clearLegacyTable(Context app) {
        try {
            AppDatabase db = AppDatabase.getInstance(app);
            if (db != null) {
                db.sniDAO().deleteAll();
            }
        } catch (Exception e) {
            XLog.tag(TAG).w("Failed to clear legacy SNI table: %s", e.getMessage());
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
