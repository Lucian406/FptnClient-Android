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

package org.fptn.vpn.network.iprouting;

import android.content.Context;
import android.util.Base64;
import android.util.Base64OutputStream;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.network.geo.GeoDirectives;
import org.fptn.vpn.utils.FileUtils;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * File-backed storage for the two user-editable IPv4 routing lists (Direct IP
 * and Blocked IP). The raw list lives in a plain UTF-8 text file in the app's
 * files directory and the compiled lookup index (see {@link IpRoutingIndex})
 * sits next to it as a binary file.
 */
public final class IpRoutingStore {
    private static final String TAG = IpRoutingStore.class.getSimpleName();

    /** Lists above this size are stored gzip+base64 in settings backups. */
    public static final int BACKUP_PLAIN_MAX_BYTES = 256 * 1024;

    public enum ListId {
        DIRECT("ip_routing_direct.txt", "ip_routing_direct.idx"),
        BLOCKED("ip_routing_blocked.txt", "ip_routing_blocked.idx");

        final String listFileName;
        final String indexFileName;

        ListId(String listFileName, String indexFileName) {
            this.listFileName = listFileName;
            this.indexFileName = indexFileName;
        }
    }

    public static final class ImportResult {
        public final long imported;
        public final long skipped;

        ImportResult(long imported, long skipped) {
            this.imported = imported;
            this.skipped = skipped;
        }
    }

    private IpRoutingStore() {
    }

    public static File listFile(Context context, ListId id) {
        return new File(context.getFilesDir(), id.listFileName);
    }

    public static File indexFile(Context context, ListId id) {
        return new File(context.getFilesDir(), id.indexFileName);
    }

    public static String readText(Context context, ListId id) {
        File file = listFile(context, id);
        if (file.exists()) {
            try {
                return new String(FileUtils.readAllBytes(file), StandardCharsets.UTF_8);
            } catch (IOException e) {
                XLog.tag(TAG).w("Failed to read %s list file: %s", id.name(), e.getMessage());
            }
        }
        return "";
    }

    public static void writeText(Context context, ListId id, String text) {
        writeFileAtomic(listFile(context, id), text == null ? "" : text);
        deleteIndex(context, id);
        IpRoutingIndex.invalidate(id);
    }

    public static void clear(Context context, ListId id) {
        writeText(context, id, "");
    }

    /** True when the stored list is large enough to be gzip+base64 in backups. */
    public static boolean isBackupCompressed(Context context, ListId id) {
        File file = listFile(context, id);
        return file.exists() && file.length() > BACKUP_PLAIN_MAX_BYTES;
    }

    /**
     * Streams a text file into the list: one rule per line (comma-separated
     * entries on a line are accepted too), '#' and '!' comments are skipped.
     * Every accepted entry is normalized with {@link IpRule#normalize(String)}
     * and written in canonical form; invalid entries are counted and skipped.
     * The existing list is left untouched when no valid rule is found.
     */
    public static ImportResult importFromStream(Context context, ListId id, InputStream in)
            throws IOException {
        File file = listFile(context, id);
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        long imported = 0;
        long skipped = 0;
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), 64 * 1024);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(in, StandardCharsets.UTF_8), 64 * 1024)) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (first) {
                    line = stripBom(line);
                    first = false;
                }
                int comment = line.indexOf('#');
                if (comment >= 0) {
                    line = line.substring(0, comment);
                }
                line = line.trim();
                if (line.isEmpty() || line.startsWith("!")) {
                    continue;
                }
                int start = 0;
                for (int i = 0; i <= line.length(); i++) {
                    if (i == line.length() || line.charAt(i) == ',') {
                        String entry = line.substring(start, i).trim();
                        start = i + 1;
                        if (entry.isEmpty()) {
                            continue;
                        }
                        String directive = GeoDirectives.normalize(entry, GeoDirectives.ListKind.IP);
                        if (directive != null) {
                            writer.write(directive);
                            writer.write('\n');
                            imported++;
                            continue;
                        }
                        if (GeoDirectives.parse(entry) != null) {
                            skipped++;
                            continue;
                        }
                        String rule = IpRule.normalize(entry);
                        if (rule == null) {
                            skipped++;
                        } else {
                            writer.write(rule);
                            writer.write('\n');
                            imported++;
                        }
                    }
                }
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        if (imported == 0) {
            tmp.delete();
            return new ImportResult(0, skipped);
        }
        replaceFile(tmp, file);
        deleteIndex(context, id);
        IpRoutingIndex.invalidate(id);
        XLog.tag(TAG).i("Imported %s list [rules=%d, skipped=%d]", id.name(), imported, skipped);
        return new ImportResult(imported, skipped);
    }

    /**
     * Backup representation: plain text for small lists, gzip+base64 for large
     * ones so a multi-megabyte list does not blow up the JSON backup.
     */
    public static String exportForBackup(Context context, ListId id) {
        File file = listFile(context, id);
        if (!file.exists()) {
            return null;
        }
        if (file.length() <= BACKUP_PLAIN_MAX_BYTES) {
            return readText(context, id);
        }
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(
                    new Base64OutputStream(bos, Base64.NO_WRAP))) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    gz.write(buffer, 0, read);
                }
            }
            return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
        } catch (IOException e) {
            XLog.tag(TAG).w("Failed to export %s list for backup: %s", id.name(), e.getMessage());
            return null;
        }
    }

    /** Restores a list from a backup: plain text when present, else gzip+base64. */
    public static void importFromBackup(Context context, ListId id, String plain, String gzipBase64)
            throws IOException {
        if (plain != null) {
            writeText(context, id, plain);
            return;
        }
        if (gzipBase64 == null) {
            return;
        }
        byte[] compressed = Base64.decode(gzipBase64, Base64.DEFAULT);
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            ImportResult result = importFromStream(context, id, in);
            if (result.imported == 0) {
                clear(context, id);
            }
        }
    }

    private static void deleteIndex(Context context, ListId id) {
        File index = indexFile(context, id);
        if (index.exists()) {
            index.delete();
        }
        File tmp = new File(index.getParentFile(), index.getName() + ".tmp");
        if (tmp.exists()) {
            tmp.delete();
        }
    }

    private static void writeFileAtomic(File file, String text) {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (Writer writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), 64 * 1024)) {
            writer.write(text);
        } catch (IOException e) {
            XLog.tag(TAG).e("Failed to write %s: %s", file.getName(), e.getMessage());
            tmp.delete();
            return;
        }
        replaceFile(tmp, file);
    }

    private static void replaceFile(File tmp, File target) {
        if (tmp.renameTo(target)) {
            return;
        }
        target.delete();
        if (!tmp.renameTo(target)) {
            tmp.delete();
            XLog.tag(TAG).e("Failed to replace %s", target.getName());
        }
    }

    private static String stripBom(String line) {
        return line.startsWith("\uFEFF") ? line.substring(1) : line;
    }
}
