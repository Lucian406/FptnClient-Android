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

package org.fptn.vpn.network;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.util.Base64;
import android.util.Base64OutputStream;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.R;
import org.fptn.vpn.core.common.Constants;
import org.fptn.vpn.network.geo.GeoDirectives;
import org.fptn.vpn.utils.AppVersion;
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
 * File-backed storage for the two user-editable domain lists (split tunneling and
 * domain blacklist). Lists used to live as a single string in SharedPreferences,
 * which does not scale past a few thousand entries: the whole XML is parsed into
 * memory on first access and rewritten on every save. Here the raw list lives in
 * a plain UTF-8 text file in the app's files directory and the compiled lookup
 * index (see {@link DomainListIndex}) sits next to it as a binary file.
 *
 * Legacy SharedPreferences values are migrated once: a non-default stored list is
 * written to the file and the pref key is removed; a stored default is simply
 * dropped so the built-in default keeps applying.
 */
public final class DomainListStore {
    private static final String TAG = DomainListStore.class.getSimpleName();

    /** Lists above this size are stored gzip+base64 in settings backups. */
    public static final int BACKUP_PLAIN_MAX_BYTES = 256 * 1024;

    public enum ListId {
        BLACKLIST("blacklist.txt", "blacklist.idx", null, null),
        SPLIT_TUNNEL("split_tunnel_domains.txt", "split_tunnel_domains.idx",
                "split_tunnel_domains.default.txt", "split_tunnel_domains.default.idx");

        final String listFileName;
        final String indexFileName;
        final String defaultFileName;
        final String defaultIndexFileName;

        ListId(String listFileName, String indexFileName, String defaultFileName, String defaultIndexFileName) {
            this.listFileName = listFileName;
            this.indexFileName = indexFileName;
            this.defaultFileName = defaultFileName;
            this.defaultIndexFileName = defaultIndexFileName;
        }

        String defaultVersionPrefKey() {
            return name() + "_DEFAULT_VERSION";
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

    private static final Object MIGRATION_LOCK = new Object();
    private static final Object DEFAULT_LOCK = new Object();
    private static volatile boolean migrated = false;

    private DomainListStore() {
    }

    public static File listFile(Context context, ListId id) {
        return new File(context.getFilesDir(), id.listFileName);
    }

    public static File indexFile(Context context, ListId id) {
        return new File(context.getFilesDir(), id.indexFileName);
    }

    /** Materialized built-in list file, or null when the default is a small constant. */
    public static File defaultFile(Context context, ListId id) {
        return id.defaultFileName == null ? null : new File(context.getFilesDir(), id.defaultFileName);
    }

    public static File defaultIndexFile(Context context, ListId id) {
        return id.defaultIndexFileName == null ? null : new File(context.getFilesDir(), id.defaultIndexFileName);
    }

    /**
     * Streams the bundled raw default list (res/raw/split_tunnel_domains.txt) into a
     * file once per app version, so multi-million-entry defaults are never loaded
     * through a string-array resource. Returns null when the list has no raw default.
     */
    public static File ensureDefaultFile(Context context, ListId id) {
        File file = defaultFile(context, id);
        if (file == null) {
            return null;
        }
        SharedPreferences prefs = context.getSharedPreferences(
                Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        int version = AppVersion.code(context);
        if (file.exists() && prefs.getInt(id.defaultVersionPrefKey(), -1) == version) {
            return file;
        }
        synchronized (DEFAULT_LOCK) {
            if (file.exists() && prefs.getInt(id.defaultVersionPrefKey(), -1) == version) {
                return file;
            }
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            try (InputStream in = context.getResources().openRawResource(R.raw.split_tunnel_domains);
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp), 64 * 1024)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            } catch (IOException | Resources.NotFoundException e) {
                XLog.tag(TAG).w("Failed to materialize default %s list: %s", id.name(), e.getMessage());
                tmp.delete();
                return file.exists() ? file : null;
            }
            try (FileOutputStream fos = new FileOutputStream(tmp, true)) {
                fos.getFD().sync();
            } catch (IOException ignored) {
            }
            replaceFile(tmp, file);
            File defaultIndex = defaultIndexFile(context, id);
            if (defaultIndex != null) {
                defaultIndex.delete();
                new File(defaultIndex.getParentFile(), defaultIndex.getName() + ".tmp").delete();
            }
            DomainListIndex.invalidateDefaultSplitTunnel();
            prefs.edit().putInt(id.defaultVersionPrefKey(), version).apply();
            return file;
        }
    }

    /** Built-in list used when the user has not stored a custom one. */
    public static String defaultText(Context context, ListId id) {
        if (id == ListId.BLACKLIST) {
            return Constants.BLACKLIST_DEFAULT;
        }
        File file = ensureDefaultFile(context, id);
        if (file != null && file.exists()) {
            try {
                return new String(FileUtils.readAllBytes(file), StandardCharsets.UTF_8);
            } catch (IOException e) {
                XLog.tag(TAG).w("Failed to read default %s list: %s", id.name(), e.getMessage());
            }
        }
        return "";
    }

    /** Streaming comparison of a legacy pref value with the built-in default. */
    private static boolean defaultEquals(Context context, ListId id, String value) {
        if (id == ListId.BLACKLIST) {
            return value.equals(Constants.BLACKLIST_DEFAULT)
                    || value.equals(Constants.LEGACY_BLACKLIST_DEFAULT);
        }
        File file = ensureDefaultFile(context, id);
        if (file == null || !file.exists()) {
            return false;
        }
        byte[] valueBytes = value.getBytes(StandardCharsets.UTF_8);
        long len = file.length();
        boolean allowTrailingNewline = len == valueBytes.length + 1L;
        if (len != valueBytes.length && !allowTrailingNewline) {
            return false;
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int pos = 0;
            int read;
            while ((read = in.read(buffer)) > 0) {
                for (int i = 0; i < read; i++) {
                    if (pos < valueBytes.length) {
                        if (buffer[i] != valueBytes[pos]) {
                            return false;
                        }
                        pos++;
                    } else {
                        if (!allowTrailingNewline || buffer[i] != '\n' || pos != valueBytes.length) {
                            return false;
                        }
                        pos++;
                    }
                }
            }
            return pos == valueBytes.length || (allowTrailingNewline && pos == valueBytes.length + 1);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Moves legacy SharedPreferences list strings into files. Runs once per
     * process; safe to call from any thread.
     */
    public static void ensureMigrated(Context context) {
        if (migrated) {
            return;
        }
        synchronized (MIGRATION_LOCK) {
            if (migrated) {
                return;
            }
            SharedPreferences prefs = context.getSharedPreferences(
                    Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
            migrateLegacyFile(context, "domain_blacklist.txt", ListId.BLACKLIST.listFileName);
            File legacyIndex = new File(context.getFilesDir(), "domain_blacklist.idx");
            if (legacyIndex.exists()) {
                legacyIndex.delete();
            }
            migrateLegacy(prefs, context, ListId.BLACKLIST,
                    Constants.LEGACY_DOMAIN_BLACKLIST_DOMAINS_PREF_KEY,
                    defaultText(context, ListId.BLACKLIST));
            migrateLegacy(prefs, context, ListId.BLACKLIST,
                    Constants.BLACKLIST_DOMAINS_PREF_KEY,
                    defaultText(context, ListId.BLACKLIST));
            migrateLegacy(prefs, context, ListId.SPLIT_TUNNEL,
                    Constants.SPLIT_TUNNEL_DOMAINS_LIST_PREF_KEY,
                    defaultText(context, ListId.SPLIT_TUNNEL));
            migrated = true;
        }
    }

    private static void migrateLegacyFile(Context context, String oldName, String newName) {
        File oldFile = new File(context.getFilesDir(), oldName);
        if (!oldFile.exists()) {
            return;
        }
        File newFile = new File(context.getFilesDir(), newName);
        if (newFile.exists()) {
            oldFile.delete();
            return;
        }
        if (oldFile.renameTo(newFile)) {
            XLog.tag(TAG).i("Migrated legacy %s to %s", oldName, newName);
        } else {
            XLog.tag(TAG).w("Failed to rename legacy %s", oldName);
        }
    }

    private static void migrateLegacy(SharedPreferences prefs, Context context, ListId id,
                                      String prefKey, String defaultText) {
        if (!prefs.contains(prefKey)) {
            return;
        }
        String value;
        try {
            value = prefs.getString(prefKey, null);
        } catch (ClassCastException e) {
            value = null;
        }
        prefs.edit().remove(prefKey).apply();
        if (value == null || listFile(context, id).exists()) {
            return;
        }
        if (defaultEquals(context, id, value)) {
            return;   // built-in default already applies without a file
        }
        writeFileAtomic(listFile(context, id), value);
        deleteIndex(context, id);
        XLog.tag(TAG).i("Migrated legacy %s list to file [chars=%d]", id.name(), value.length());
    }

    /** Raw list text: the stored file when present, otherwise the built-in default. */
    public static String readText(Context context, ListId id) {
        ensureMigrated(context);
        File file = listFile(context, id);
        if (file.exists()) {
            try {
                return new String(FileUtils.readAllBytes(file), StandardCharsets.UTF_8);
            } catch (IOException e) {
                XLog.tag(TAG).w("Failed to read %s list file: %s", id.name(), e.getMessage());
            }
        }
        return defaultText(context, id);
    }

    /** Replaces the list with the given text (empty string = explicitly empty list). */
    public static void writeText(Context context, ListId id, String text) {
        ensureMigrated(context);
        writeFileAtomic(listFile(context, id), text == null ? "" : text);
        deleteIndex(context, id);
        DomainListIndex.invalidate(id);
    }

    /** File currently backing the list: the custom file, or the built-in default. */
    public static File resolveListFile(Context context, ListId id) {
        ensureMigrated(context);
        File custom = listFile(context, id);
        if (custom.exists()) {
            return custom;
        }
        if (id == ListId.BLACKLIST) {
            return null;
        }
        File def = ensureDefaultFile(context, id);
        return def != null && def.exists() ? def : null;
    }

    /**
     * Replaces the list from a file without materializing its text in memory.
     * Tries a same-filesystem rename first so a large editor result is moved in
     * O(1), then falls back to a streaming copy.
     */
    public static boolean writeFromFile(Context context, ListId id, File source) {
        ensureMigrated(context);
        File target = listFile(context, id);
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        boolean moved = false;
        if (source != null && source.exists() && source.renameTo(tmp)) {
            moved = true;
        }
        if (!moved) {
            if (source == null || !source.exists()) {
                return false;
            }
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp), 64 * 1024)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            } catch (IOException e) {
                XLog.tag(TAG).e("Failed to write %s from file: %s", id.name(), e.getMessage());
                tmp.delete();
                return false;
            }
        }
        replaceFile(tmp, target);
        deleteIndex(context, id);
        DomainListIndex.invalidate(id);
        return target.exists();
    }

    /** Removes the custom list so the built-in default applies again. */
    public static void resetToDefault(Context context, ListId id) {
        ensureMigrated(context);
        listFile(context, id).delete();
        deleteIndex(context, id);
        DomainListIndex.invalidate(id);
    }

    /** Stores an explicitly empty list (does not fall back to the default). */
    public static void clear(Context context, ListId id) {
        writeText(context, id, "");
    }

    public static boolean isCustom(Context context, ListId id) {
        ensureMigrated(context);
        return listFile(context, id).exists();
    }

    /** True when the stored list is large enough to be gzip+base64 in backups. */
    public static boolean isBackupCompressed(Context context, ListId id) {
        ensureMigrated(context);
        File file = listFile(context, id);
        return file.exists() && file.length() > BACKUP_PLAIN_MAX_BYTES;
    }

    /**
     * Streams a text file into the list: one rule per line (comma-separated
     * entries on a line are accepted too), '#' and '!' comments are skipped,
     * hosts-format lines ("0.0.0.0 domain" / "127.0.0.1 domain", possibly with
     * several domains) are unpacked. Every accepted entry is normalized with
     * {@link DomainBlocker#normalizeRule(String, boolean)} and written in
     * canonical form; invalid entries are counted and skipped. The existing
     * list is left untouched when no valid rule is found.
     */
    public static ImportResult importFromStream(Context context, ListId id, InputStream in) throws IOException {
        ensureMigrated(context);
        File file = listFile(context, id);
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        long[] counts = new long[2];   // [0] imported, [1] skipped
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
                if (containsWhitespace(line)) {
                    String[] tokens = line.split("\\s+");
                    if (tokens.length < 2 || !isHostsAddress(tokens[0])) {
                        counts[1]++;
                        continue;
                    }
                    for (int t = 1; t < tokens.length; t++) {
                        writeEntries(tokens[t], writer, counts);
                    }
                } else {
                    writeEntries(line, writer, counts);
                }
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        long imported = counts[0];
        long skipped = counts[1];
        if (imported == 0) {
            tmp.delete();
            return new ImportResult(0, skipped);
        }
        replaceFile(tmp, file);
        deleteIndex(context, id);
        DomainListIndex.invalidate(id);
        XLog.tag(TAG).i("Imported %s list [rules=%d, skipped=%d]", id.name(), imported, skipped);
        return new ImportResult(imported, skipped);
    }

    /**
     * Backup representation: plain text for small lists, gzip+base64 for large
     * ones so a multi-megabyte list does not blow up the JSON backup.
     */
    public static String exportForBackup(Context context, ListId id) {
        ensureMigrated(context);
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

    private static void writeEntries(String candidate, BufferedWriter writer, long[] counts)
            throws IOException {
        int start = 0;
        for (int i = 0; i <= candidate.length(); i++) {
            if (i == candidate.length() || candidate.charAt(i) == ',') {
                String entry = candidate.substring(start, i).trim();
                start = i + 1;
                if (entry.isEmpty()) {
                    continue;
                }
                String directive = GeoDirectives.normalize(entry, GeoDirectives.ListKind.DOMAIN);
                if (directive != null) {
                    writer.write(directive);
                    writer.write('\n');
                    counts[0]++;
                    continue;
                }
                if (GeoDirectives.parse(entry) != null) {
                    counts[1]++;
                    continue;
                }
                String rule = DomainListIndex.isCanonicalRule(entry)
                        ? entry : DomainBlocker.normalizeRule(entry, true);
                if (rule == null) {
                    counts[1]++;
                    continue;
                }
                writer.write(rule);
                writer.write('\n');
                counts[0]++;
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

    private static boolean containsWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHostsAddress(String token) {
        return "0.0.0.0".equals(token) || "127.0.0.1".equals(token)
                || "::".equals(token) || "::1".equals(token);
    }
}
