package ru.stormcage.syllaba;

import android.content.Context;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** A bounded, private, non-backed-up store. No directory is created until an opted-in write. */
final class PrivateHistory {
    static final String TEXT = "text", PENDING = "queue", DRAFT = "draft", AUDIO = "wav", INCOMPLETE = "partial";
    private static final int MAX_TEXT = 256 * 1024;
    private static final String PREFIX = "history.";
    private static final ThreadPoolExecutor WRITER = new ThreadPoolExecutor(0,1,20,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(2), r -> new Thread(r,"Syllaba-local-audio"));
    private static long last, generation;
    private static File initialized;

    static String option(String kind) { return INCOMPLETE.equals(kind) ? DRAFT : kind; }
    static boolean enabled(Context c, String kind) {
        return Prefs.option(c,PREFIX + option(kind),false);
    }
    static synchronized boolean set(Context c, String kind, boolean allow) {
        Prefs.get(c).edit().putBoolean(PREFIX + option(kind),allow).apply();
        return allow || clear(c,option(kind));
    }
    private static File folder(Context c) { return new File(c.getNoBackupFilesDir(),"history-v1"); }

    static final class Item {
        final File file;
        final String pkg, kind;
        final long time;
        Item(File file, long time, String pkg, String kind) {
            this.file=file;
            this.time=time;
            this.pkg=pkg;
            this.kind=kind;
        }
        boolean sound() { return AUDIO.equals(kind) || INCOMPLETE.equals(kind); }
        String text() {
            if (sound() || file.length() > MAX_TEXT) return "";
            try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
                byte[] bytes = new byte[(int)file.length()];
                input.readFully(bytes);
                return new String(bytes,StandardCharsets.UTF_8);
            } catch (IOException error) { return ""; }
        }
        boolean remove() { return file.delete() || !file.exists(); }
    }

    static synchronized List<Item> items(Context c) {
        ArrayList<Item> result = new ArrayList<>();
        File dir = folder(c);
        File[] files = dir.listFiles();
        if (files == null) return result;
        for (File file : files) {
            String name = file.getName();
            if (name.endsWith(".part")) {
                if (!dir.equals(initialized)) file.delete();
                continue;
            }
            String[] fields = name.split("-",3);
            if (fields.length!=3 || !Policy.valid(fields[1])) continue;
            try {
                long time = Long.parseLong(fields[0]);
                result.add(new Item(file,time,fields[1],fields[2]));
                last = Math.max(last,time);
            } catch (NumberFormatException ignored) {}
        }
        initialized=dir;
        result.sort((a,b) -> Long.compare(b.time,a.time));
        return result;
    }

    static synchronized boolean clear(Context c, String kind) {
        boolean ok = true;
        generation++;
        for (Item item : items(c)) if (kind == null || option(item.kind).equals(kind)) ok &= item.remove();
        File[] partial = folder(c).listFiles((dir,name) -> name.endsWith(".part"));
        if (partial != null) for (File file : partial)
            if (kind == null || file.getName().endsWith("-"+kind+".part")
                || (DRAFT.equals(kind) && file.getName().endsWith("-"+INCOMPLETE+".part")))
                ok &= file.delete() || !file.exists();
        return ok;
    }

    static synchronized String pending(Context c, String source, String consume, boolean nameOnly) {
        if (!enabled(c,PENDING)) return "";
        String target = Policy.origin(c);
        if (!Policy.forApp(c,target).personal) return "";
        for (Item item : items(c)) {
            if (!PENDING.equals(item.kind)) continue;
            if (source!=null && !source.equals(item.pkg) || !Policy.canRestore(c,item.pkg,target)) continue;
            String value = item.text();
            if (value.isEmpty()) continue;
            if (consume == null) return nameOnly ? item.pkg : value;
            if (!value.equals(consume)) continue;
            if (!item.remove()) Policy.warn(c,"Не удалось убрать фразу из очереди.");
            break;
        }
        return "";
    }

    private static synchronized File start(Context c,String pkg,String kind,long ticket) throws IOException {
        if (ticket != generation || !enabled(c,kind) || !Policy.forApp(c,pkg).personal || !Policy.valid(pkg)) return null;
        File dir = folder(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        if (!dir.equals(initialized)) items(c);
        last=Math.max(last+1,System.currentTimeMillis());
        File file = new File(dir,last+"-"+pkg+"-"+kind+".part");
        if (!file.createNewFile()) throw new IOException();
        return file;
    }
    private static synchronized void publish(Context c,File temp,String pkg,String kind,long ticket) throws IOException {
        if (ticket != generation || !enabled(c,kind) || !Policy.forApp(c,pkg).personal) return;
        File target = new File(temp.getParentFile(),temp.getName().substring(0,temp.getName().length()-5));
        if (!temp.renameTo(target)) throw new IOException();
        int remaining = AUDIO.equals(kind) || INCOMPLETE.equals(kind) ? 3 : 20;
        for (Item item : items(c))
            if (kind.equals(item.kind) && --remaining < 0 && !item.remove()) throw new IOException();
    }
    static synchronized void text(Context c, String pkg, String kind, String value) {
        if (!enabled(c,kind) || value == null || value.trim().isEmpty()) return;
        File temp = null;
        try {
            byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
            if (bytes.length>MAX_TEXT) throw new IOException();
            temp=start(c,pkg,kind,generation);
            if (temp == null) return;
            try (OutputStream out=new FileOutputStream(temp)) { out.write(bytes); }
            publish(c,temp,pkg,kind,generation);
        } catch (IOException error) {
            Policy.warn(c,"Не удалось сохранить текст в истории.");
        } finally {
            if (temp!=null) temp.delete();
        }
    }

    static synchronized void audio(Context c,String pkg,String kind,List<short[]> frames) {
        if (!enabled(c,kind) || !Policy.forApp(c,pkg).personal || frames == null || frames.isEmpty()) return;
        Context app=c.getApplicationContext();
        long ticket=generation;
        // Recording only appends immutable copies. The engine is free to release its list immediately.
        List<short[]> snapshot = new ArrayList<>(frames);
        try {
            WRITER.execute(() -> writeAudio(app,pkg,kind,snapshot,ticket));
        } catch (RejectedExecutionException full) {
            Policy.warn(c,"Хранилище занято. Эта аудиозапись не сохранена.");
        }
    }

    private static void writeAudio(Context c,String pkg,String kind,List<short[]> frames,long ticket) {
        File temp=null;
        try {
            int samples=0;
            for (short[] frame : frames) {
                if (frame == null || frame.length > Recording.LIMIT - samples) return;
                samples+=frame.length;
            }
            if (samples == 0) return;
            temp=start(c,pkg,kind,ticket);
            if (temp == null) return;
            FileOutputStream opened;
            synchronized (PrivateHistory.class) {
                if (ticket!=generation || !temp.isFile()) return;
                opened=new FileOutputStream(temp);
            }
            try (FileOutputStream stream=opened) {
                ByteBuffer buf=ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN);
                buf.putInt(0x46464952).putInt(samples*2+36).putInt(0x45564157).putInt(0x20746d66)
                    .putInt(16).putShort((short)1).putShort((short)1).putInt(16000).putInt(32000)
                    .putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(samples*2);
                for (short[] frame : frames) for (short sample : frame) {
                    if (!buf.hasRemaining()) {
                        stream.write(buf.array());
                        buf.clear();
                    }
                    buf.putShort(sample);
                }
                stream.write(buf.array(),0,buf.position());
            }
            publish(c,temp,pkg,kind,ticket);
        } catch (IOException error) {
            if (enabled(c,kind)) Policy.warn(c,"Не удалось сохранить аудиозапись.");
        } finally {
            if (temp!=null) temp.delete();
        }
    }
}
