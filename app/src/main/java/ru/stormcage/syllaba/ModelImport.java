package ru.stormcage.syllaba;

import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.CancellationSignal;
import java.io.*;

/** One temporary SAF read grant. Never treat a URI segment or provider filename as a path. */
final class ModelImport {
    private final CancellationSignal signal = new CancellationSignal();
    private volatile InputStream reading;

    static boolean accepts(Uri uri) {
        return uri != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
            && uri.getAuthority() != null && !uri.getAuthority().isEmpty();
    }

    void read(ContentResolver resolver, Uri source, ModelDownload task, File compressed, File temp)
            throws IOException {
        if (!accepts(source)) throw new InvalidObjectException("Invalid document");
        try (AssetFileDescriptor asset = resolver.openAssetFileDescriptor(source, "r", signal)) {
            if (asset == null) throw new IOException("Cannot open document");
            long length = asset.getLength();
            if (length >= 0 && length != task.pack.bytes) throw new InvalidObjectException("size");
            // A provider can return a pipe or a slice of a file. Still count and hash every byte.
            try (InputStream input = asset.createInputStream()) {
                reading = input;
                task.unpack(input, compressed, temp);
            } finally {
                reading = null;
            }
        }
    }

    void cancel() {
        // Both provider cancellation and closing a pipe may block. Do neither on the UI thread.
        new Thread(() -> {
            signal.cancel();
            InputStream input = reading;
            if (input != null) {
                try { input.close(); } catch (IOException ignored) {}
            }
        }, "Syllaba-cancel-import").start();
    }
}
