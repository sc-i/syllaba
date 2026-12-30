package ru.stormcage.syllaba;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Preview is strictly user-initiated. New taps replace old work, never form a playlist. */
final class SignalPreview {
    interface Player { String play(Context c,String event,BooleanSupplier active); }

    private static final ThreadPoolExecutor OUTPUT=new ThreadPoolExecutor(1,1,20,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),task->new Thread(task,"Syllaba-Preview"),
        new ThreadPoolExecutor.DiscardOldestPolicy());
    static { OUTPUT.allowCoreThreadTimeOut(true); }
    private static final Handler UI=new Handler(Looper.getMainLooper());
    private static final ReentrantLock PLAYING=new ReentrantLock();
    private static final AtomicLong captureEpoch=new AtomicLong();
    private final AtomicLong generation=new AtomicLong();
    private final Context app;
    private final Consumer<String> status;
    private final Player player;

    SignalPreview(Context c,Consumer<String> status) { this(c,status,SignalAudio::play); }

    SignalPreview(Context c,Consumer<String> status,Player player) {
        this.app=c.getApplicationContext();
        this.status=status;
        this.player=player;
    }

    void cancel() { generation.incrementAndGet(); }

    void play(String event) {
        long id=generation.incrementAndGet(),epoch=captureEpoch.get();
        if(SignalSettings.name(event).isEmpty()) return;
        if(Engine.busy()) { status.accept("Дождитесь окончания диктовки"); return; }
        BooleanSupplier current=()->id==generation.get() && epoch==captureEpoch.get() && !Engine.busy();
        OUTPUT.execute(()->{
            String answer;
            PLAYING.lock();
            try {
                if(!current.getAsBoolean()) return;
                answer=player.play(app,event,current);
            } catch(RuntimeException failure) {
                answer="Не удалось проиграть сигнал";
            } finally { PLAYING.unlock(); }
            String label=answer;
            if(!label.isEmpty()) UI.post(()->{ if(current.getAsBoolean()) status.accept(label); });
        });
    }

    // Engine already owns ASR admission before the PCM worker starts. Invalidate
    // queued previews and wait for an in-flight one to release its output.
    static boolean beforeCapture() {
        captureEpoch.incrementAndGet();
        try {
            if(!PLAYING.tryLock(650,TimeUnit.MILLISECONDS)) return false;
            PLAYING.unlock();
            return true;
        } catch(InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
