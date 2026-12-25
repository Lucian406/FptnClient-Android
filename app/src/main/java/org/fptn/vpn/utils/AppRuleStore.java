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
import android.util.Base64;
import android.util.Base64OutputStream;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.database.AppDatabase;
import org.fptn.vpn.database.entity.AppInfoEntity;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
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
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * File-backed storage for per-app VPN rules (split tunneling app list).
 *
 * Only selected rules are stored: one line per package in {@code app_rules.txt}
 * ("package<TAB>flags", flags: 1 = allowed, 2 = disallowed). Toggles append to a
 * small journal file ({@code app_rules.journal}, flags 0 = removed) instead of
 * rewriting the whole list, and the journal is compacted into the base file once
 * it grows past a threshold.
 *
 * Lookups go through a compact memory-mapped index ({@code app_rules.idx}):
 * sorted 128-bit package hashes with a flags byte (17 bytes per rule), so a
 * multi-million-rule list costs almost no heap and {@link #getFlags} is O(log n).
 * The legacy Room table is migrated once (streaming, keyset-paginated) and then
 * cleared; the database schema is unchanged.
 */
public final class AppRuleStore {
    public static final int FLAG_ALLOWED = 1;
    public static final int FLAG_DISALLOWED = 2;

    /** Rule lists above this size are stored gzip+base64 in settings backups. */
    public static final int BACKUP_PLAIN_MAX_BYTES = 256 * 1024;

    private static final String TAG = "AppRuleStore";
    private static final String PREFS = "app_rules_store";
    private static final String KEY_MIGRATED = "migrated";
    private static final String BASE_FILE = "app_rules.txt";
    private static final String JOURNAL_FILE = "app_rules.journal";
    private static final String INDEX_FILE = "app_rules.idx";
    private static final int MAGIC = 0x46415249;   // "FARI"
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 40;      // magic, version, sourceSize, sourceMtime, count, allowed, disallowed, reserved
    private static final int ENTRY_SIZE = 17;       // long h1, long h2, byte flags
    private static final int IO_BUFFER = 64 * 1024;
    private static final long COMPACT_JOURNAL_BYTES = 512 * 1024;
    private static final int MIGRATION_PAGE_SIZE = 5000;

    private static final Object LOCK = new Object();
    private static final AtomicReference<AppRuleStore> CACHE = new AtomicReference<>();
    private static final AtomicInteger GENERATION = new AtomicInteger();

    private static final AppRuleStore EMPTY = new AppRuleStore(null, 0, 0, 0,
            0, 0, 0, 0, Collections.emptyMap());

    public static final class Rule {
        public final String packageName;
        public final int flags;

        public Rule(String packageName, int flags) {
            this.packageName = packageName;
            this.flags = flags;
        }
    }

    private final ByteBuffer buf;
    private final int baseCount;
    private final int baseAllowed;
    private final int baseDisallowed;
    private final long sourceSize;
    private final long sourceMtime;
    private final long journalSize;
    private final long journalMtime;
    private final Map<String, Integer> journal;
    private final int count;
    private final int allowedCount;
    private final int disallowedCount;

    private AppRuleStore(ByteBuffer buf, int baseCount, int baseAllowed, int baseDisallowed,
                         long sourceSize, long sourceMtime, long journalSize, long journalMtime,
                         Map<String, Integer> journal) {
        this.buf = buf;
        this.baseCount = baseCount;
        this.baseAllowed = baseAllowed;
        this.baseDisallowed = baseDisallowed;
        this.sourceSize = sourceSize;
        this.sourceMtime = sourceMtime;
        this.journalSize = journalSize;
        this.journalMtime = journalMtime;
        this.journal = journal;
        int c = baseCount;
        int a = baseAllowed;
        int d = baseDisallowed;
        for (Map.Entry<String, Integer> entry : journal.entrySet()) {
            int oldFlags = lookupBase(entry.getKey());
            int newFlags = entry.getValue();
            if (oldFlags != 0) {
                c--;
                if ((oldFlags & FLAG_ALLOWED) != 0) a--;
                if ((oldFlags & FLAG_DISALLOWED) != 0) d--;
            }
            if (newFlags != 0) {
                c++;
                if ((newFlags & FLAG_ALLOWED) != 0) a++;
                if ((newFlags & FLAG_DISALLOWED) != 0) d++;
            }
        }
        this.count = c;
        this.allowedCount = a;
        this.disallowedCount = d;
    }

    public static File baseFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), BASE_FILE);
    }

    public static File journalFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), JOURNAL_FILE);
    }

    private static File indexFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), INDEX_FILE);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void invalidate() {
        GENERATION.incrementAndGet();
        CACHE.set(null);
    }

    /** Immutable snapshot of the rules: base index + journal overrides. */
    public static AppRuleStore loadOrBuild(Context context) {
        Context app = context.getApplicationContext();
        ensureMigrated(app);
        File base = baseFile(app);
        File journalFile = journalFile(app);
        long baseSize = base.exists() ? base.length() : 0;
        long baseMtime = base.exists() ? base.lastModified() : 0;
        long journalSize = journalFile.exists() ? journalFile.length() : 0;
        long journalMtime = journalFile.exists() ? journalFile.lastModified() : 0;
        AppRuleStore cached = CACHE.get();
        if (cached != null && cached.matches(baseSize, baseMtime, journalSize, journalMtime)) {
            return cached;
        }
        synchronized (LOCK) {
            int generation = GENERATION.get();
            cached = CACHE.get();
            if (cached != null && cached.matches(baseSize, baseMtime, journalSize, journalMtime)) {
                return cached;
            }
            File indexFile = indexFile(app);
            AppRuleStore loaded = null;
            if (baseSize > 0) {
                loaded = tryMap(indexFile, baseSize, baseMtime, journalSize, journalMtime, journalFile);
            }
            if (loaded == null) {
                loaded = build(app, base, baseSize, baseMtime, indexFile, journalSize, journalMtime, journalFile);
            }
            if (GENERATION.get() == generation) {
                CACHE.set(loaded);
            }
            return loaded;
        }
    }

    public int getFlags(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return 0;
        }
        Integer override = journal.get(packageName);
        if (override != null) {
            return override;
        }
        return lookupBase(packageName);
    }

    public boolean hasAllowed() {
        return allowedCount > 0;
    }

    public boolean hasDisallowed() {
        return disallowedCount > 0;
    }

    public int count() {
        return count;
    }

    /**
     * Updates one package rule. Appends to the journal (O(1)) and compacts it into
     * the base file once it grows past the threshold.
     */
    public static void setRule(Context context, String packageName, boolean allowed, boolean disallowed) {
        if (packageName == null || packageName.isEmpty()) {
            return;
        }
        Context app = context.getApplicationContext();
        ensureMigrated(app);
        int flags = (allowed ? FLAG_ALLOWED : 0) | (disallowed ? FLAG_DISALLOWED : 0);
        synchronized (LOCK) {
            File journalFile = journalFile(app);
            try (FileOutputStream fos = new FileOutputStream(journalFile, true)) {
                fos.write((packageName + "\t" + flags + "\n").getBytes(StandardCharsets.UTF_8));
                fos.flush();
                fos.getFD().sync();
            } catch (IOException e) {
                XLog.tag(TAG).e("Failed to append app rule journal: %s", e.getMessage());
                return;
            }
            GENERATION.incrementAndGet();
            CACHE.set(null);
            if (journalFile.length() > COMPACT_JOURNAL_BYTES) {
                compact(app);
            }
        }
    }

    public static int importFromStream(Context context, InputStream in) throws IOException {
        Context app = context.getApplicationContext();
        ensureMigrated(app);
        File base = baseFile(app);
        File tmp = new File(base.getParentFile(), base.getName() + ".tmp");
        int count = 0;
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), IO_BUFFER);
             BufferedReader reader = new BufferedReader(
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
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                String pkg;
                int flags;
                int tab = trimmed.indexOf('\t');
                if (tab > 0) {
                    pkg = trimmed.substring(0, tab).trim();
                    flags = parseFlags(trimmed.substring(tab + 1).trim());
                } else if (trimmed.startsWith("+")) {
                    pkg = trimmed.substring(1).trim();
                    flags = FLAG_ALLOWED;
                } else if (trimmed.startsWith("-")) {
                    pkg = trimmed.substring(1).trim();
                    flags = FLAG_DISALLOWED;
                } else {
                    continue;
                }
                if (!isValidPackage(pkg) || flags == 0) {
                    continue;
                }
                writer.write(pkg);
                writer.write('\t');
                writer.write(Integer.toString(flags));
                writer.write('\n');
                count++;
            }
            writer.flush();
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw e;
        }
        if (count == 0) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return 0;
        }
        syncFile(tmp);
        replaceFile(tmp, base);
        //noinspection ResultOfMethodCallIgnored
        journalFile(app).delete();
        deleteIndex(app);
        GENERATION.incrementAndGet();
        CACHE.set(null);
        return count;
    }

    public static int importRules(Context context, List<Rule> rules) throws IOException {
        Context app = context.getApplicationContext();
        ensureMigrated(app);
        if (rules == null || rules.isEmpty()) {
            clear(app);
            return 0;
        }
        File base = baseFile(app);
        File tmp = new File(base.getParentFile(), base.getName() + ".tmp");
        int count = 0;
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), IO_BUFFER)) {
            for (Rule rule : rules) {
                if (rule == null || !isValidPackage(rule.packageName) || rule.flags == 0) {
                    continue;
                }
                writer.write(rule.packageName);
                writer.write('\t');
                writer.write(Integer.toString(rule.flags & 3));
                writer.write('\n');
                count++;
            }
            writer.flush();
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw e;
        }
        if (count == 0) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            clear(app);
            return 0;
        }
        syncFile(tmp);
        replaceFile(tmp, base);
        //noinspection ResultOfMethodCallIgnored
        journalFile(app).delete();
        deleteIndex(app);
        GENERATION.incrementAndGet();
        CACHE.set(null);
        return count;
    }

    public static void importGzipBase64(Context context, String gzipBase64) throws IOException {
        if (gzipBase64 == null) {
            return;
        }
        byte[] compressed = Base64.decode(gzipBase64, Base64.DEFAULT);
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            int count = importFromStream(context, in);
            if (count == 0) {
                clear(context);
            }
        }
    }

    /** Merged rules as objects; intended for small lists (see {@link #isLarge}). */
    public static List<Rule> exportRules(Context context) {
        AppRuleStore store = loadOrBuild(context);
        Context app = context.getApplicationContext();
        List<Rule> rules = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File base = baseFile(app);
        if (base.exists()) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(base), StandardCharsets.UTF_8), IO_BUFFER)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String pkg = packageOf(line);
                    if (pkg == null || store.journal.containsKey(pkg) || !seen.add(pkg)) {
                        continue;
                    }
                    int flags = flagsOf(line);
                    if (flags != 0) {
                        rules.add(new Rule(pkg, flags));
                    }
                }
            } catch (IOException e) {
                XLog.tag(TAG).w("Failed to read app rules base: %s", e.getMessage());
            }
        }
        for (Map.Entry<String, Integer> entry : store.journal.entrySet()) {
            int flags = entry.getValue();
            if (flags != 0 && seen.add(entry.getKey())) {
                rules.add(new Rule(entry.getKey(), flags));
            }
        }
        return rules;
    }

    /** Merged rules as gzip+base64 text ("package<TAB>flags" lines), streamed. */
    public static String exportGzipBase64(Context context) {
        AppRuleStore store = loadOrBuild(context);
        Context app = context.getApplicationContext();
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(
                    new Base64OutputStream(bos, Base64.NO_WRAP));
                 BufferedWriter writer = new BufferedWriter(
                         new OutputStreamWriter(gz, StandardCharsets.UTF_8), IO_BUFFER)) {
                File base = baseFile(app);
                if (base.exists()) {
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(new FileInputStream(base), StandardCharsets.UTF_8), IO_BUFFER)) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            String pkg = packageOf(line);
                            if (pkg == null || store.journal.containsKey(pkg)) {
                                continue;
                            }
                            int flags = flagsOf(line);
                            if (flags != 0) {
                                writer.write(pkg);
                                writer.write('\t');
                                writer.write(Integer.toString(flags));
                                writer.write('\n');
                            }
                        }
                    }
                }
                for (Map.Entry<String, Integer> entry : store.journal.entrySet()) {
                    int flags = entry.getValue();
                    if (flags != 0) {
                        writer.write(entry.getKey());
                        writer.write('\t');
                        writer.write(Integer.toString(flags));
                        writer.write('\n');
                    }
                }
                writer.flush();
            }
            return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
        } catch (IOException e) {
            XLog.tag(TAG).w("Failed to export app rules for backup: %s", e.getMessage());
            return null;
        }
    }

    public static boolean isLarge(Context context) {
        Context app = context.getApplicationContext();
        long size = 0;
        File base = baseFile(app);
        if (base.exists()) {
            size += base.length();
        }
        File journal = journalFile(app);
        if (journal.exists()) {
            size += journal.length();
        }
        return size > BACKUP_PLAIN_MAX_BYTES;
    }

    public static void clear(Context context) {
        Context app = context.getApplicationContext();
        synchronized (LOCK) {
            //noinspection ResultOfMethodCallIgnored
            baseFile(app).delete();
            //noinspection ResultOfMethodCallIgnored
            journalFile(app).delete();
            deleteIndex(app);
            prefs(app).edit().putBoolean(KEY_MIGRATED, true).apply();
            GENERATION.incrementAndGet();
            CACHE.set(null);
        }
    }

    /**
     * Migrates the legacy Room app_info table into the file once. Runs on a
     * background thread (Room forbids main-thread queries). If anything fails the
     * old table stays intact and the migration is retried on the next call.
     */
    public static void ensureMigrated(Context context) {
        Context app = context.getApplicationContext();
        SharedPreferences p = prefs(app);
        if (p.getBoolean(KEY_MIGRATED, false)) {
            return;
        }
        synchronized (LOCK) {
            if (p.getBoolean(KEY_MIGRATED, false)) {
                return;
            }
            File base = baseFile(app);
            if (base.exists()) {
                p.edit().putBoolean(KEY_MIGRATED, true).apply();
                clearLegacyTable(app);
                return;
            }
            File tmp = new File(base.getParentFile(), base.getName() + ".tmp");
            int count = 0;
            try {
                AppDatabase db = AppDatabase.getInstance(app);
                deleteQuietly(tmp);
                try (BufferedWriter writer = new BufferedWriter(
                        new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), IO_BUFFER)) {
                    String last = "";
                    while (true) {
                        List<AppInfoEntity> page = db.appInfoDAO().getAfter(last, MIGRATION_PAGE_SIZE);
                        if (page == null || page.isEmpty()) {
                            break;
                        }
                        for (AppInfoEntity entity : page) {
                            if (entity == null) {
                                continue;
                            }
                            String pkg = entity.getPackageName();
                            int flags = (entity.isAllowed() ? FLAG_ALLOWED : 0)
                                    | (entity.isDisallowed() ? FLAG_DISALLOWED : 0);
                            if (pkg == null || pkg.isEmpty() || flags == 0) {
                                continue;
                            }
                            writer.write(pkg);
                            writer.write('\t');
                            writer.write(Integer.toString(flags));
                            writer.write('\n');
                            count++;
                        }
                        last = page.get(page.size() - 1).getPackageName();
                        if (page.size() < MIGRATION_PAGE_SIZE) {
                            break;
                        }
                    }
                    writer.flush();
                }
                if (count > 0) {
                    syncFile(tmp);
                    replaceFile(tmp, base);
                } else {
                    deleteQuietly(tmp);
                }
                p.edit().putBoolean(KEY_MIGRATED, true).apply();
                clearLegacyTable(app);
                XLog.tag(TAG).i("Migrated app rules from DB [rules=%d]", count);
            } catch (Exception e) {
                XLog.tag(TAG).e("App rules migration from DB failed: %s", e.getMessage());
                deleteQuietly(tmp);
            }
        }
    }

    // ------------------------------------------------------------------ internals

    private boolean matches(long baseSize, long baseMtime, long journalSize, long journalMtime) {
        return this.sourceSize == baseSize
                && this.sourceMtime == baseMtime
                && this.journalSize == journalSize
                && this.journalMtime == journalMtime;
    }

    private int lookupBase(String packageName) {
        if (buf == null || baseCount == 0) {
            return 0;
        }
        long a = hash1(packageName);
        long b = hash2(packageName);
        int lo = 0;
        int hi = baseCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int off = HEADER_SIZE + mid * ENTRY_SIZE;
            long m = buf.getLong(off);
            if (m < a) {
                lo = mid + 1;
            } else if (m > a) {
                hi = mid - 1;
            } else {
                int i = mid;
                while (i >= 0 && buf.getLong(HEADER_SIZE + i * ENTRY_SIZE) == a) {
                    int o = HEADER_SIZE + i * ENTRY_SIZE;
                    if (buf.getLong(o + 8) == b) {
                        return buf.get(o + 16) & 3;
                    }
                    i--;
                }
                i = mid + 1;
                while (i < baseCount && buf.getLong(HEADER_SIZE + i * ENTRY_SIZE) == a) {
                    int o = HEADER_SIZE + i * ENTRY_SIZE;
                    if (buf.getLong(o + 8) == b) {
                        return buf.get(o + 16) & 3;
                    }
                    i++;
                }
                return 0;
            }
        }
        return 0;
    }

    private static AppRuleStore build(Context app, File base, long baseSize, long baseMtime,
                                      File indexFile, long journalSize, long journalMtime,
                                      File journalFile) {
        long startedAt = System.currentTimeMillis();
        try {
            LongList h1 = new LongList();
            LongList h2 = new LongList();
            ByteList flags = new ByteList();
            if (base.exists()) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(new FileInputStream(base), StandardCharsets.UTF_8), IO_BUFFER)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String pkg = packageOf(line);
                        int f = flagsOf(line);
                        if (pkg == null || f == 0) {
                            continue;
                        }
                        h1.add(hash1(pkg));
                        h2.add(hash2(pkg));
                        flags.add((byte) f);
                    }
                }
            }
            int count = h1.size;
            if (count > 1) {
                sortEntries(h1.data, h2.data, flags.data, 0, count - 1);
                int n = 0;
                for (int i = 0; i < count; i++) {
                    if (n > 0 && h1.data[n - 1] == h1.data[i] && h2.data[n - 1] == h2.data[i]) {
                        continue;
                    }
                    h1.data[n] = h1.data[i];
                    h2.data[n] = h2.data[i];
                    flags.data[n] = flags.data[i];
                    n++;
                }
                count = n;
            }
            int allowed = 0;
            int disallowed = 0;
            for (int i = 0; i < count; i++) {
                if ((flags.data[i] & FLAG_ALLOWED) != 0) allowed++;
                if ((flags.data[i] & FLAG_DISALLOWED) != 0) disallowed++;
            }
            File tmp = new File(indexFile.getParentFile(), indexFile.getName() + ".tmp");
            try (DataOutputStream dos = new DataOutputStream(
                    new BufferedOutputStream(new FileOutputStream(tmp), IO_BUFFER))) {
                dos.writeInt(MAGIC);
                dos.writeInt(VERSION);
                dos.writeLong(baseSize);
                dos.writeLong(baseMtime);
                dos.writeInt(count);
                dos.writeInt(allowed);
                dos.writeInt(disallowed);
                dos.writeInt(0);
                for (int i = 0; i < count; i++) {
                    dos.writeLong(h1.data[i]);
                    dos.writeLong(h2.data[i]);
                    dos.writeByte(flags.data[i]);
                }
                dos.flush();
            }
            if (!tmp.renameTo(indexFile)) {
                //noinspection ResultOfMethodCallIgnored
                indexFile.delete();
                if (!tmp.renameTo(indexFile)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return fromMemory(h1.data, h2.data, flags.data, count, allowed, disallowed,
                            baseSize, baseMtime, journalSize, journalMtime, journalFile);
                }
            }
            AppRuleStore mapped = tryMap(indexFile, baseSize, baseMtime, journalSize, journalMtime, journalFile);
            if (mapped != null) {
                XLog.tag(TAG).i("Built app rules index [rules=%d, ms=%d]",
                        count, System.currentTimeMillis() - startedAt);
                return mapped;
            }
            return fromMemory(h1.data, h2.data, flags.data, count, allowed, disallowed,
                    baseSize, baseMtime, journalSize, journalMtime, journalFile);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to build app rules index: %s", e.getMessage());
            return new AppRuleStore(null, 0, 0, 0, baseSize, baseMtime,
                    journalSize, journalMtime, readJournal(journalFile));
        }
    }

    private static AppRuleStore fromMemory(long[] h1, long[] h2, byte[] flags, int count,
                                           int allowed, int disallowed,
                                           long baseSize, long baseMtime,
                                           long journalSize, long journalMtime, File journalFile) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(HEADER_SIZE + count * ENTRY_SIZE);
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeInt(MAGIC);
            dos.writeInt(VERSION);
            dos.writeLong(baseSize);
            dos.writeLong(baseMtime);
            dos.writeInt(count);
            dos.writeInt(allowed);
            dos.writeInt(disallowed);
            dos.writeInt(0);
            for (int i = 0; i < count; i++) {
                dos.writeLong(h1[i]);
                dos.writeLong(h2[i]);
                dos.writeByte(flags[i]);
            }
            dos.flush();
            return new AppRuleStore(ByteBuffer.wrap(bos.toByteArray()), count, allowed, disallowed,
                    baseSize, baseMtime, journalSize, journalMtime, readJournal(journalFile));
        } catch (IOException e) {
            return new AppRuleStore(null, 0, 0, 0, baseSize, baseMtime,
                    journalSize, journalMtime, readJournal(journalFile));
        }
    }

    private static AppRuleStore tryMap(File indexFile, long baseSize, long baseMtime,
                                       long journalSize, long journalMtime, File journalFile) {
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
            if (mapped.getLong(8) != baseSize || mapped.getLong(16) != baseMtime) {
                return null;
            }
            int count = mapped.getInt(24);
            int allowed = mapped.getInt(28);
            int disallowed = mapped.getInt(32);
            if (count < 0 || allowed < 0 || disallowed < 0
                    || HEADER_SIZE + (long) count * ENTRY_SIZE != length) {
                return null;
            }
            return new AppRuleStore(mapped, count, allowed, disallowed,
                    baseSize, baseMtime, journalSize, journalMtime, readJournal(journalFile));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Map<String, Integer> readJournal(File journalFile) {
        if (journalFile == null || !journalFile.exists() || journalFile.length() == 0) {
            return Collections.emptyMap();
        }
        Map<String, Integer> map = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(journalFile), StandardCharsets.UTF_8), IO_BUFFER)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String pkg = packageOf(line);
                if (pkg == null) {
                    continue;
                }
                int flags = flagsOf(line);
                map.put(pkg, flags);
            }
        } catch (IOException e) {
            XLog.tag(TAG).w("Failed to read app rules journal: %s", e.getMessage());
        }
        return map;
    }

    private static void compact(Context app) {
        File base = baseFile(app);
        File journalFile = journalFile(app);
        Map<String, Integer> journal = readJournal(journalFile);
        if (journal.isEmpty()) {
            return;
        }
        File tmp = new File(base.getParentFile(), base.getName() + ".tmp");
        int written = 0;
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), IO_BUFFER)) {
            if (base.exists()) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(new FileInputStream(base), StandardCharsets.UTF_8), IO_BUFFER)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String pkg = packageOf(line);
                        if (pkg == null || journal.containsKey(pkg)) {
                            continue;
                        }
                        int flags = flagsOf(line);
                        if (flags == 0) {
                            continue;
                        }
                        writer.write(pkg);
                        writer.write('\t');
                        writer.write(Integer.toString(flags));
                        writer.write('\n');
                        written++;
                    }
                }
            }
            for (Map.Entry<String, Integer> entry : journal.entrySet()) {
                int flags = entry.getValue();
                if (flags == 0) {
                    continue;
                }
                writer.write(entry.getKey());
                writer.write('\t');
                writer.write(Integer.toString(flags));
                writer.write('\n');
                written++;
            }
            writer.flush();
        } catch (IOException e) {
            XLog.tag(TAG).e("Failed to compact app rules: %s", e.getMessage());
            deleteQuietly(tmp);
            return;
        }
        try {
            syncFile(tmp);
            replaceFile(tmp, base);
        } catch (IOException e) {
            XLog.tag(TAG).e("Failed to replace app rules base: %s", e.getMessage());
            deleteQuietly(tmp);
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        journalFile.delete();
        deleteIndex(app);
        GENERATION.incrementAndGet();
        CACHE.set(null);
        XLog.tag(TAG).i("Compacted app rules [rules=%d]", written);
        loadOrBuild(app);
    }

    private static String packageOf(String line) {
        if (line == null) {
            return null;
        }
        int tab = line.indexOf('\t');
        String pkg = tab > 0 ? line.substring(0, tab).trim() : line.trim();
        if (pkg.isEmpty() || pkg.startsWith("#") || !isValidPackage(pkg)) {
            return null;
        }
        return pkg;
    }

    private static int flagsOf(String line) {
        if (line == null) {
            return 0;
        }
        int tab = line.indexOf('\t');
        if (tab < 0) {
            return 0;
        }
        return parseFlags(line.substring(tab + 1).trim());
    }

    private static int parseFlags(String s) {
        try {
            int v = Integer.parseInt(s);
            return v & 3;
        } catch (NumberFormatException e) {
            return 0;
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

    private static void clearLegacyTable(Context app) {
        try {
            AppDatabase db = AppDatabase.getInstance(app);
            if (db != null) {
                db.appInfoDAO().deleteAll();
            }
        } catch (Exception e) {
            XLog.tag(TAG).w("Failed to clear legacy app_info table: %s", e.getMessage());
        }
    }

    private static void deleteIndex(Context app) {
        File index = indexFile(app);
        deleteQuietly(index);
        deleteQuietly(new File(index.getParentFile(), index.getName() + ".tmp"));
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static void syncFile(File file) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(file, true)) {
            fos.getFD().sync();
        }
    }

    private static void replaceFile(File tmp, File target) throws IOException {
        try {
            Files.move(tmp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            if (tmp.renameTo(target)) {
                return;
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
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

    private static void sortEntries(long[] a, long[] b, byte[] f, int lo, int hi) {
        while (lo < hi) {
            if (hi - lo < 16) {
                for (int i = lo + 1; i <= hi; i++) {
                    long ka = a[i];
                    long kb = b[i];
                    byte kf = f[i];
                    int j = i - 1;
                    while (j >= lo && a[j] > ka) {
                        a[j + 1] = a[j];
                        b[j + 1] = b[j];
                        f[j + 1] = f[j];
                        j--;
                    }
                    a[j + 1] = ka;
                    b[j + 1] = kb;
                    f[j + 1] = kf;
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
                    byte tf = f[i];
                    f[i] = f[j];
                    f[j] = tf;
                    i++;
                    j--;
                }
            }
            if (j - lo < hi - i) {
                sortEntries(a, b, f, lo, j);
                lo = i;
            } else {
                sortEntries(a, b, f, i, hi);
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

    private static final class ByteList {
        byte[] data = new byte[16];
        int size;

        void add(byte v) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size++] = v;
        }
    }
}
