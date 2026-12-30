package ru.stormcage.syllaba;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.LinkedHashMap;

/** One open audio item. No automatic transfer to the editor, keyboard, clipboard or history. */
final class HistoryReview implements Engine.Listener, SharedPreferences.OnSharedPreferenceChangeListener {
    interface Observer {
        void ready(float[] peaks,int durationMs);
        void changed();
        void unavailable(String message);
    }
    private final Context context;
    private final PrivateHistory.Item item;
    private final Observer observer;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private Thread loader;
    private Recording pcm;
    private Engine engine;
    private boolean closed;
    private static final class Version {
        final Languages.Pack pack;
        final String language,key;
        final boolean quiet;
        float gain=1f;
        String text="";
        Version(Languages.Pack pack,String language,boolean quiet,String key) {
            this.pack=pack;this.language=language;this.quiet=quiet;this.key=key;
        }
    }
    private Version pending,current;
    private final LinkedHashMap<String,Version> results=new LinkedHashMap<>(8,0.75f,true);
    private String status="";

    HistoryReview(Context c,PrivateHistory.Item item,Observer observer) {
        this.context=c.getApplicationContext();
        this.item=item;
        this.observer=observer;
    }
    boolean allowed() {
        return !closed && item.sound() && PrivateHistory.enabled(context,item.kind)
            && Policy.forApp(context,item.pkg).personal && item.file.isFile();
    }
    boolean canCopy() {
        return allowed() && !result().isEmpty() && Policy.forApp(context,item.pkg).share;
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences preferences,String key) {
        if(!closed && checkAccess() && pcm!=null) observer.changed();
    }
    private boolean checkAccess() {
        if(closed) return false;
        if(allowed()) return true;
        unavailable("Запись удалена или доступ к ней отключён.");
        return false;
    }
    private void unavailable(String message) {
        if(closed) return;
        close();
        observer.unavailable(message);
    }
    void open() {
        if(loader!=null || pcm!=null || !checkAccess()) return;
        Prefs.get(context).registerOnSharedPreferenceChangeListener(this);
        loader=new Thread(()->{
            try {
                HistoryAudio audio=HistoryAudio.load(item.file);
                ui.post(()->{
                    loader=null;
                    if(!checkAccess()) return;
                    pcm=audio.pcm;
                    observer.ready(audio.peaks,audio.durationMs);
                });
            } catch (IOException|RuntimeException|OutOfMemoryError ex) {
                ui.post(()->unavailable("Не удалось прочитать запись. Проверьте файл и свободную память."));
            }
        },"Syllaba-history-read");
        loader.start();
    }
    boolean busy() { return engine!=null; }
    String status() { return status; }
    String result() { return current==null?"":current.text; }
    String label() {
        return current==null?"":Languages.label(current.language)+" · "+current.pack.id
            +(current.quiet?" · "+SessionTiming.gainLabel(current.gain):"");
    }
    boolean modeChanged(boolean quiet) { return current!=null && current.quiet!=quiet; }
    void repeat(boolean quiet) {
        if(current!=null) recognize(current.pack,current.language,quiet);
    }
    private String key(Languages.Pack pack,String code,boolean quiet) {
        return pack.id+"/"+code+"/"+RecordingLimits.beam(context,pack)+"/"+quiet;
    }
    boolean cached(Languages.Pack pack,String code,boolean quiet) {
        return results.containsKey(key(pack,code,quiet));
    }
    void recognize(Languages.Pack pack,String code,boolean quiet) {
        if(!checkAccess() || pcm==null || busy()) return;
        if(pack==null || !pack.codes.contains(code) || !pack.installed(context)) {
            update("Этот язык недоступен. Выберите установленный пакет.");
            return;
        }
        String id=key(pack,code,quiet);
        Version previous=results.get(id);
        if(previous!=null) {
            current=previous;
            update("Показан уже проверенный вариант.");
            return;
        }
        if(RecordingLimits.low(context)) {
            update("Недостаточно памяти. Освободите память и повторите.");
            return;
        }
        try {
            pending=new Version(pack,code,quiet,id);
            engine=Engine.fromRecording(context,pack,code,pcm,quiet,this);
            engine.start();
        } catch (IllegalArgumentException ex) {
            engine=null;pending=null;
            update("Пакет недоступен. Выберите другой язык.");
            return;
        }
        update("Готовлю модель…");
    }
    void cancel() {
        if(!busy()) return;
        engine.cancel();
        engine=null;pending=null;
        if(checkAccess()) update("Проверка отменена.");
    }
    void close() {
        if(closed) return;
        closed=true;
        Prefs.get(context).unregisterOnSharedPreferenceChangeListener(this);
        if(loader!=null) loader.interrupt();
        if(engine!=null) engine.cancel();
        engine=null;
        loader=null;
        pcm=null;
        results.clear();
        current=pending=null;status="";
    }
    private void update(String next) { status=next; observer.changed(); }
    @Override public void state(String value) {
        if(busy() && "refining".equals(value) && checkAccess()) update("Проверяю запись…");
    }
    @Override public void progress(long decoded,long total) {
        if(busy() && checkAccess()) {
            String next=Engine.progressLabel(decoded,total);
            if(!next.equals(status)) update(next);
        }
    }
    @Override public void quietGain(float factor) {
        if(busy() && pending!=null) pending.gain=factor;
    }
    @Override public void result(String text) {
        if(!busy() || !checkAccess()) return;
        engine=null;
        current=pending;
        pending=null;
        current.text=text;
        results.put(current.key,current);
        if(results.size()>6) results.remove(results.keySet().iterator().next());
        update("Проверена вся запись.");
    }
    @Override public void error(int code,String message) {
        if(!busy() || !checkAccess()) return;
        engine=null;pending=null;
        update(message);
    }
    @Override public void level(float normalized,long ms) {}
    @Override public void text(String text,int stable) {}
}
