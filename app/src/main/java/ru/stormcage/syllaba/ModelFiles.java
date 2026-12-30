package ru.stormcage.syllaba;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Shared pinned resources. Uncompressed hashes also protect existing files across APK upgrades. */
final class ModelFiles {
    static final class Asset {
        final String name, hash;
        final int length;
        Asset(String name, int length, String hash) {
            this.name = name;
            this.length = length;
            this.hash = hash;
        }
    }

    static final Asset[] ASSETS = {
        new Asset("en-ru-uk.tzf", 38257705, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
        new Asset("silero_vad.onnx", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        new Asset("tinylid.bin", 4443098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc"),
        new Asset("tinypar.tpar", 809036, "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9")
    };
    static final class LowMemory extends IOException {}
    static final class NoSpace extends IOException {}
    private static final Map<File, Long> verifiedAssets = new HashMap<>();

    static File folder(Context c) { return new File(c.getNoBackupFilesDir(), "models-1"); }
    static long missing(Context c, boolean includeBuiltin) {
        long total = 0;
        for (Asset entry : ASSETS) {
            if (!includeBuiltin && entry == ASSETS[0]) continue;
            if (new File(folder(c), entry.name).length() != entry.length) total += entry.length;
        }
        return total;
    }
    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
    static String hash(File file) throws IOException {
        byte[] buffer = new byte[65536];
        MessageDigest sha = digest();
        try (InputStream input = new FileInputStream(file)) {
            int n;
            while ((n = input.read(buffer)) != -1) sha.update(buffer, 0, n);
        }
        return hex(sha.digest());
    }
    static synchronized String asset(Context c, String name) throws IOException {
        Asset expected = null;
        for (Asset item : ASSETS) if (name.equals(item.name)) expected = item;
        if (expected == null) throw new InvalidObjectException("Unknown asset");
        File dir = folder(c);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Storage unavailable");
        File file = new File(dir, name);
        if (file.length() != expected.length || (!Long.valueOf(file.lastModified()).equals(verifiedAssets.get(file))
                && !expected.hash.equals(hash(file)))) {
            if (dir.getUsableSpace() < expected.length) throw new NoSpace();
            File tmp = new File(dir, name + ".part");
            try {
                try (InputStream in = new GZIPInputStream(c.getAssets().open(name + ".gz"), 65536);
                        FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buffer = new byte[65536];
                    int total = 0, n;
                    while ((n = in.read(buffer)) != -1) {
                        if (n > expected.length - total) throw new InvalidObjectException("Asset too large");
                        out.write(buffer, 0, n);
                        total += n;
                    }
                    out.getFD().sync();
                }
                if (tmp.length() != expected.length || !expected.hash.equals(hash(tmp)))
                    throw new InvalidObjectException("Wrong bundled model");
                if (!tmp.renameTo(file)) throw new IOException("Storage unavailable");
            } finally { tmp.delete(); }
        }
        verifiedAssets.put(file, file.lastModified());
        return file.getAbsolutePath();
    }

    private static SharedPreferences receipts(Context c) {
        return c.getSharedPreferences("verified-models", Context.MODE_PRIVATE);
    }
    private static String stamp(File file) { return ModelCatalog.API + "/" + file.lastModified() + "/"; }

    // Fast UI check. The ASR worker additionally hashes all bytes before opening the file.
    static boolean ready(Context c, Languages.Pack pack) {
        File file = pack.file(c);
        if (file.length() != pack.raw || !file.isFile()) return false;
        String receipt = receipts(c).getString(pack.sha, "");
        String prefix = stamp(file);
        return receipt.length() == prefix.length() + 64 && receipt.startsWith(prefix);
    }
    static String checkedPath(Context c, Languages.Pack pack) throws IOException {
        if (!ModelCatalog.compatible(pack, ModelCatalog.API)) throw new InvalidObjectException("Unknown pack");
        if (pack.builtin()) return asset(c, ASSETS[0].name);
        synchronized (pack) {
            File file = pack.file(c);
            if (!pack.installed(c)) throw new InvalidObjectException("Model not verified");
            if (!(stamp(file) + hash(file)).equals(receipts(c).getString(pack.sha, ""))) {
                if (file.exists()) receipts(c).edit().putString(pack.sha, "damaged").apply();
                throw new InvalidObjectException("Model integrity");
            }
            return file.getAbsolutePath();
        }
    }
    static void remember(Context c, Languages.Pack p, File file, String hash) throws IOException {
        if (!receipts(c).edit().putString(p.sha, stamp(file) + hash).commit()) throw new IOException("Receipt");
    }
    static void forget(Context c, Languages.Pack pack) {
        receipts(c).edit().remove(pack.sha).apply();
    }

    /** Called only after the archive, size and native probe have all passed. */
    static void publish(Context c, Languages.Pack pack, File candidate, String rawHash) throws IOException {
        if (!ModelCatalog.compatible(pack, ModelCatalog.API) || pack.builtin()
                || !candidate.equals(new File(folder(c), "pack.unpacked"))
                || !candidate.isFile() || candidate.length() != pack.raw)
            throw new InvalidObjectException("Invalid destination");
        synchronized (pack) {
            if (pack.installed(c)) return;
            File dest = pack.file(c);
            // Same-directory rename preserves mtime. A prepared receipt must never
            // validate the old bytes, even if the process dies before the rename.
            if (dest.exists() && dest.lastModified() == candidate.lastModified()) {
                if (!candidate.setLastModified(candidate.lastModified() + 2000)
                        || dest.lastModified() == candidate.lastModified()) throw new IOException("Timestamp");
            }
            SharedPreferences prefs = receipts(c);
            String old = prefs.getString(pack.sha, null);
            boolean published = false;
            try {
                remember(c, pack, candidate, rawHash);
                published = candidate.renameTo(dest);
                if (!published) throw new IOException("Cannot install package");
            } finally {
                // commit() can update in-memory preferences even when disk I/O fails.
                if (!published) prefs.edit().putString(pack.sha, old).apply();
            }
        }
    }

    static void memoryCheck(boolean low, long available, long threshold, int raw) throws LowMemory {
        if (low || available - threshold < raw * 2L) throw new LowMemory();
    }
    static void probe(Context c, Languages.Pack pack, File candidate) throws IOException {
        if (!ModelCatalog.compatible(pack, ModelCatalog.API) || candidate.length() != pack.raw)
            throw new InvalidObjectException("Unknown pack");
        try (DataInputStream in = new DataInputStream(new FileInputStream(candidate))) {
            int magic = in.readInt();
            if (magic < 0x545a4631 || magic > 0x545a4637) throw new InvalidObjectException("Not TZF");
        }
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(info);
        memoryCheck(info.lowMemory, info.availMem, info.threshold, pack.raw);
        long model = 0, session = 0;
        String vad = asset(c, "silero_vad.onnx"), para = asset(c, "tinypar.tpar"), lid = asset(c, "tinylid.bin");
        try {
            model = Native.load(candidate.getAbsolutePath(), vad, para, lid);
            if (model == 0) throw new InvalidObjectException("Unsupported model");
            // The native API checks every candidate against the file's actual language table.
            session = Native.begin(model, "auto:" + String.join(",", pack.codes), "");
            if (session == 0) throw new InvalidObjectException("Incompatible model");
        } catch (IllegalStateException ex) {
            if (String.valueOf(ex.getMessage()).toLowerCase(Locale.ROOT).contains("memory")) throw new LowMemory();
            throw new InvalidObjectException("Unsupported model");
        } finally {
            if (session != 0) Native.close(session);
            if (model != 0) Native.free(model);
        }
    }

    /** Recheck private downloads on the catalogue worker, never on a UI callback. */
    static void audit(Context c) {
        long update;
        try { update = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime; }
        catch (android.content.pm.PackageManager.NameNotFoundException ex) { update = 0; }
        for (Languages.Pack pack : ModelCatalog.PACKS) {
            if (pack.builtin()) continue;
            synchronized (pack) {
                File file = pack.file(c);
                if (!file.isFile() || file.length() != pack.raw) continue;
                String receipt = receipts(c).getString(pack.sha, "");
                try {
                    if (ready(c, pack)) {
                        checkedPath(c, pack);
                    } else if (!Engine.busy()) {
                        // Pre-receipt APKs only wrote hash-qualified private files after
                        // checking the archive. Never adopt a new unreceipted import.
                        boolean legacy = receipt.isEmpty() && file.lastModified() < update;
                        if (!legacy && !receipt.matches("[0-9]+/[0-9]+/[0-9a-f]{64}")) continue;
                        String rawHash = hash(file);
                        // Reuse a previous engine's file only if its recorded hash still matches.
                        if (!legacy && !receipt.endsWith("/" + rawHash)) continue;
                        probe(c, pack, file);
                        remember(c, pack, file, rawHash);
                    }
                } catch (IOException | LinkageError | OutOfMemoryError ignored) {
                    // A failed check leaves the source available for reinstallation.
                }
            }
        }
    }

    static boolean losesMode(Context c, String mode, List<Languages.Pack> removed) {
        if (mode == null || mode.isEmpty()) return false;
        boolean affected = false;
        for (Languages.Pack pack : ModelCatalog.PACKS) {
            if (!pack.accepts(mode)) continue;
            if (removed.contains(pack)) affected = true;
            else if (pack.installed(c)) return false;
        }
        return affected;
    }
    static List<String> affectedProfiles(Context c, List<Languages.Pack> removed) {
        List<String> affected = new ArrayList<>();
        for (String pkg : Policy.profiles(c))
            if (losesMode(c, Policy.profile(c,pkg).language, removed)) affected.add(pkg);
        return affected;
    }

    /** The caller confirms the active fallback and checks Engine.busy() on the UI thread. */
    static boolean remove(Context c, List<Languages.Pack> entries) {
        for (Languages.Pack pack : entries)
            if (!ModelCatalog.compatible(pack, ModelCatalog.API) || pack.builtin()) return false;
        String active = Prefs.get(c).getString("pack", Languages.BUILTIN);
        String service = Prefs.get(c).getString("service-language", "");
        boolean legacyService = ModelRoute.id(c, ModelRoute.SERVICE).isEmpty();
        boolean complete = true;
        List<Languages.Pack> removed = new ArrayList<>();
        for (Languages.Pack pack : entries) {
            if (!pack.file(c).delete()) { complete = false; continue; }
            removed.add(pack);
            forget(c, pack);
            if (pack.id.equals(active)) Prefs.select(c, "auto", ModelCatalog.byId(Languages.BUILTIN));
        }
        Prefs.savePins(c, Prefs.pins(c));
        ModelRoute.removed(c, removed);
        if (legacyService && losesMode(c,service,removed)) Prefs.get(c).edit().remove("service-language").apply();
        for (String pkg : affectedProfiles(c,removed)) {
            Policy old = Policy.profile(c,pkg);
            Policy.save(c,pkg,new Policy(old.capture,old.personal,old.share,old.review,old.copyOnly,""));
        }
        return complete;
    }

    private ModelFiles() {}
}
