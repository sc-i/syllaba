package ru.stormcage.syllaba;

import android.content.Context;
import android.os.*;
import android.net.Uri;
import android.content.pm.PackageManager;
import java.io.*;
import java.net.*;
import java.security.*;

import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.HttpsURLConnection;

/** Install one pinned catalogue item from a local document or an explicit HTTPS request. */
final class ModelDownload {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    interface Listener { void changed(); }
    static ModelDownload active;
    static Listener listener;
    final Languages.Pack pack;
    final String mode;
    final boolean local;
    private final ModelImport document;
    volatile int progress;
    volatile boolean cancelled, committing;
    synchronized void cancel() {
        if (committing || cancelled) return;
        cancelled = true;
        if (local) document.cancel();
    }
    private synchronized void beginCommit() throws InterruptedIOException {
        check();
        committing = true;
        ui.post(ModelDownload::notifyUi);
    }
    String error;
    boolean finished;
    private static void notifyUi() {
        if (listener != null) listener.changed();
    }
    ModelDownload(Languages.Pack pack, String mode, boolean local) {
        this.pack = pack;
        this.mode = mode;
        this.local = local;
        document = local ? new ModelImport() : null;
    }

    static boolean online(Context context) {
        return context.checkSelfPermission(android.Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED;
    }
    static void start(Context c, Languages.Pack pack, String mode) { start(c, pack, mode, null); }
    static void start(Context c, Languages.Pack pack, String mode, Uri source) {
        if (source == null ? !online(c) : !ModelImport.accepts(source)) return;
        if (pack == null || pack.builtin() || !pack.accepts(mode) || pack.installed(c)) return;
        if (active != null && !active.finished) return;
        ModelDownload task = new ModelDownload(pack, mode, source != null);
        active = task;
        Context app = c.getApplicationContext();
        worker.execute(() -> {
            String failure = null;
            try {
                task.fetch(app, source);
            } catch (ModelFiles.LowMemory | OutOfMemoryError ex) {
                failure = "Недостаточно оперативной памяти. Закройте другие приложения.";
            } catch (ModelFiles.NoSpace ex) {
                failure = "Не хватает места для установки пакета.";
            } catch (InvalidObjectException ex) {
                failure = invalidMessage(ex);
            } catch (java.util.zip.ZipException | EOFException ex) {
                failure = "Не удалось распаковать архив. Проверьте формат gzip и полноту файла.";
            } catch (LinkageError ex) {
                failure = "Не удалось открыть библиотеку распознавания на этом устройстве.";
            } catch (Exception ex) {
                if (diskFull(ex)) failure = "Во время установки закончилось место. Освободите память и повторите.";
                else if (task.committing) failure = "Не удалось сохранить пакет в хранилище приложения.";
                else failure = task.local ? "Не удалось прочитать файл. Выберите доступный архив ещё раз."
                    : "Не удалось получить пакет. Проверьте подключение и повторите.";
            }
            String message = failure;
            ui.post(() -> {
                if (active != task) return;
                task.error = message;
                task.finished = true;
                notifyUi();
            });
        });
        notifyUi();
    }
    static String invalidMessage(InvalidObjectException error) {
        switch (String.valueOf(error.getMessage())) {
        case "size": return "Файл неполный или его размер отличается от указанного в каталоге.";
        case "digest": return "SHA-256 архива не совпадает. Выберите файл из указанной ревизии.";
        case "Not TZF": return "В архиве отсутствует модель поддерживаемого формата TZF.";
        case "Unsupported model": case "Incompatible model":
            return "Движок не смог открыть модель или подтвердить языки пакета.";
        default: return "Пакет не соответствует каталогу. Проверьте модель и версию.";
        }
    }
    static boolean diskFull(Throwable error) {
        for (Throwable cause=error; cause!=null; cause=cause.getCause()) {
            if (cause instanceof android.system.ErrnoException &&
                    ((android.system.ErrnoException)cause).errno==android.system.OsConstants.ENOSPC) return true;
            if (cause.getMessage()!=null && cause.getMessage().contains("ENOSPC")) return true;
        }
        return false;
    }
    static void space(long free,long needed) throws ModelFiles.NoSpace {
        if (free<needed) throw new ModelFiles.NoSpace();
    }
    private void check() throws InterruptedIOException {
        if (cancelled) throw new InterruptedIOException();
    }
    void fetch(Context context, Uri source) throws Exception {
        check();
        if (!ModelCatalog.compatible(pack, ModelCatalog.API) || pack.builtin() || !pack.accepts(mode)
                || (local ? !ModelImport.accepts(source) : source != null || !online(context)))
            throw new InvalidObjectException("Invalid source or pack");
        if (pack.installed(context)) return;
        File dir = ModelFiles.folder(context);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException();
        File compressed = new File(dir,"pack.download"), temp = new File(dir,"pack.unpacked");
        try {
            // The catalogue is the manifest. Each official gzip has exactly one fixed output.
            // Neither gzip metadata nor SAF display names can select a destination.
            java.nio.file.Files.deleteIfExists(compressed.toPath());
            java.nio.file.Files.deleteIfExists(temp.toPath());
            space(dir.getUsableSpace(), pack.installSpace() + ModelFiles.missing(context, false));
            if (local) document.read(context.getContentResolver(), source, this, compressed, temp);
            else download(compressed, temp);
            // Close the source before committing. A provider failure must not undo an installation.
            check();
            ModelFiles.probe(context, pack, temp);
            check();
            String rawHash = ModelFiles.hash(temp);
            beginCommit();
            ModelFiles.publish(context, pack, temp, rawHash);
        } finally {
            compressed.delete();
            temp.delete();
        }
    }
    private void download(File compressed, File temp) throws IOException {
        URL url = new URL("https://huggingface.co/TelegramMessenger/TinyASR/resolve/"
            + ModelCatalog.REVISION + "/models/" + pack.id + ".tzf.gz");
        for (int redirects = 0; redirects < 6; redirects++) {
            check();
            if (!"https".equals(url.getProtocol())) throw new IOException();
            HttpsURLConnection con = (HttpsURLConnection) url.openConnection();
            con.setInstanceFollowRedirects(false);
            con.setUseCaches(false);
            con.setConnectTimeout(15000);
            con.setReadTimeout(25000);
            con.setRequestProperty("Accept-Encoding", "identity");
            try {
                int status = con.getResponseCode();
                if (status >= 300 && status < 400 && con.getHeaderField("Location") != null) {
                    url = new URL(url, con.getHeaderField("Location"));
                    continue;
                }
                if (status != 200) throw new IOException();
                try (InputStream in = con.getInputStream()) {
                    unpack(in, compressed, temp);
                }
                return;
            } finally {
                con.disconnect();
            }
        }
        throw new IOException();
    }
    void unpack(InputStream in, File compressed, File temp) throws IOException {
        check();
        if (!ModelCatalog.compatible(pack, ModelCatalog.API)) throw new InvalidObjectException("Unknown pack");
        MessageDigest digest = ModelFiles.digest();
        byte[] buffer = new byte[65536];
        int total = 0, n;
        try (FileOutputStream out = new FileOutputStream(compressed)) {
            while ((n = in.read(buffer)) != -1) {
                check();
                if (n == 0 || n > pack.bytes - total) throw new InvalidObjectException("size");
                out.write(buffer,0,n);
                digest.update(buffer,0,n);
                total += n;
                int next = (int)(97L * total / pack.bytes);
                if (next != progress) {
                    progress = next;
                    ui.post(ModelDownload::notifyUi);
                }
            }
        }
        check();
        if (total != pack.bytes) throw new InvalidObjectException("size");
        if (!pack.sha.equals(ModelFiles.hex(digest.digest()))) throw new InvalidObjectException("digest");
        total = 0;
        try (FileInputStream file = new FileInputStream(compressed);
             GZIPInputStream gzip = new GZIPInputStream(file, 65536);
             FileOutputStream out = new FileOutputStream(temp)) {
            while ((n = gzip.read(buffer)) != -1) {
                check();
                if (n > pack.raw - total) throw new InvalidObjectException("size");
                out.write(buffer,0,n);
                total += n;
            }
            out.getFD().sync();
        }
        if (total != pack.raw) throw new InvalidObjectException("size");
        check();
    }
}
