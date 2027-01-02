package ru.stormcage.syllaba;

import static android.speech.SpeechRecognizer.*;

import android.content.Context;
import android.os.*;
import android.system.*;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicBoolean;

/** One owner of the microphone. Native calls are serialized, capture never waits for decoding. */
final class Engine {
    interface Listener {
        default void modelReady(String packId) {}
        default void refinementStarted(int width) {}
        /** Requested quiet-speech mode, including ×1 for unchanged recordings. */
        default void quietGain(float factor) {}
        default void segment(String words) {}
        default void hint(String note) {}
        default void recovered(Engine source) {}
        default void detected(String code) {}
        default void progress(long decoded, long total) {}
        /** Unverified live transcript; never treat it as a completed second pass. */
        default void unverified(String text) {
            error(ERROR_CLIENT, "Не удалось проверить запись целиком.");
        }
        /** The model recovered a reply but could not transcribe the first speaker turn. */
        default void missingOpening(String text) {
            unverified(text);
        }
        /** Fraction of the configured post-speech silence timeout, 0..1. */
        default void silence(float fraction) {}
        void state(String state);
        void level(float normalized, long elapsedMs);
        void text(String text, int stable);
        void result(String text);
        void error(int code, String message);
    }
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService ASR =
        Executors.newSingleThreadExecutor(r -> new Thread(r, "Syllaba-ASR"));
    private static final AtomicReference<Engine> OWNER = new AtomicReference<>();
    private static final int RATE = 16000, FRAME = 1280, LIMIT = RATE * CaptureClock.LIMIT_SECONDS;
    static String progressLabel(long decoded, long total) {
        long seconds = (total + RATE - 1) / RATE;
        if (seconds < 5) return "Проверяю запись…";
        long complete = decoded == total ? seconds : decoded / RATE;
        return "Проверено " + complete + " из " + seconds + " с";
    }
    private static volatile String issue = "";
    private static volatile String loadedPack="";
    private static volatile boolean evict;
    private static final AtomicBoolean warming=new AtomicBoolean();
    private static long model;
    static String lastIssue() {return issue;}
    static boolean busy(){ return OWNER.get()!=null || warming.get(); }
    static String prepared() {return loadedPack==null?"":loadedPack;}
    static void unload(){
        evict=true;
        UI.removeCallbacks(RELEASE);
        RELEASE.run();
    }
    static void prepare(Context c, Consumer<String> callback) {
        if (OWNER.get()!=null || !warming.compareAndSet(false,true)) {callback.accept("Дождитесь окончания диктовки");return;}
        Context app=c.getApplicationContext();
        String selected=Prefs.language(app);
        ASR.execute(()->{
            String message="Модель готова";
            try {
                Languages.Pack pack=ModelRoute.resolve(app,ModelRoute.EDITOR,selected);
                if(pack==null) message="Сначала установите языковой пакет";
                else if(RecordingLimits.low(app)) message="Мало памяти. Подготовка отложена";
                else load(app,pack);
            } catch (Exception|LinkageError|OutOfMemoryError ex) {
                message="Не удалось подготовить модель. Проверьте пакет и свободное место.";
            } finally {
                warming.set(false);
                scheduleRelease(app);
            }
            String feedback=message;
            UI.post(()->callback.accept(feedback));
        });
    }
    private static void scheduleRelease(Context c) {
        UI.removeCallbacks(RELEASE);
        UI.postDelayed(RELEASE,evict?0:RecordingLimits.lifetime(c));
    }
    private static void load(Context c,Languages.Pack pack) throws IOException {
        if (model!=0 && !pack.id.equals(loadedPack)) {
            Native.free(model);model=0;loadedPack="";
        }
        if (model==0) {
            String path=pack.builtin()?ModelFiles.asset(c,"en-ru-uk.tzf"):ModelFiles.checkedPath(c,pack);
            model=Native.load(path, ModelFiles.asset(c,"silero_vad.onnx"),
                ModelFiles.asset(c,"tinypar.tpar"),ModelFiles.asset(c,"tinylid.bin"));
            if(model==0)throw new IOException("model");
            loadedPack=pack.id;
        }
    }
    private static final Runnable RELEASE = () -> ASR.execute(() -> {
        if (OWNER.get() == null && !warming.get()) {
            if(model!=0) Native.free(model);
            model = 0;loadedPack="";evict=false;
        }
    });
    private final Context context;
    private volatile Listener listener;
    private final String language;
    private final int silence;
    private final ParcelFileDescriptor fd;
    // Let decoding catch up after a CPU stall. Thirty seconds of PCM16 is
    // at most 960 kB of samples, allocated only as frames arrive.
    private final BlockingQueue<short[]> queue = new ArrayBlockingQueue<>(30 * RATE / FRAME);
    private enum Input { READY, STARTING, RECORDING, STOPPED }
    private final AtomicReference<Input> input = new AtomicReference<>(Input.READY);
    private volatile boolean cancelled, paused, ended;
    private volatile Exception captureFailure;
    private volatile long pausedAtMs;
    private Languages.Pack selectedPack;
    private volatile FinalPass finalPass;
    private final int focusMode;
    // AudioManager can notify from another thread, including inside requestAudioFocus.
    private final AtomicBoolean focusInterrupted=new AtomicBoolean();
    private volatile Languages.Pack activePack;
    private volatile String forcedLanguage;
    private long handle;
    private int count, captured;
    private String detected = "";
    private final boolean personal, local, useHints;
    private Recording recording;
    private boolean replay, fileOnly;
    private volatile boolean limited;
    private volatile int segmentRequest;
    private volatile long lastSpeechMs;
    private int zeroSamples;
    private boolean timedOut;
    private volatile int tailSamples=-1;
    private volatile boolean warned;
    private final int firstMs,tailMs;
    private final DraftCadence drafts;
    private long lastMemoryCheck;
    private String pendingWords, hints;
    private int pendingStable;
    private Runnable terminal;
    private final Object textLock=new Object();
    private boolean dispatchPending;
    private final Runnable emit=this::emitText;
    private void emitText(){
        String words;int stable;
        synchronized(textLock){
            words=pendingWords;stable=pendingStable;dispatchPending=false;pendingWords=null;
            if(words!=null)drafts.delivered(SystemClock.uptimeMillis());
        }
        Listener l=listener;
        if(!cancelled && words!=null && l!=null) l.text(words,stable);
    }
    private final Transcript transcript = new Transcript();

    Engine(Context context, String language, int silenceMs, ParcelFileDescriptor fd, Listener listener) {
        this(context,language,silenceMs,fd,listener,false);
    }
    Engine(Context context, String language, int silenceMs, ParcelFileDescriptor fd, Listener listener, boolean personal) {
        // A word correction may use the same local lexicon as the draft. It
        // must never replace the original recording in audio history.
        useHints=personal;
        this.personal=personal && !(listener instanceof ReviewRetake);
        local=(listener instanceof VoiceIme || listener instanceof ReviewRetake
            || (listener instanceof MainActivity && !(listener instanceof RecognizeActivity)) || personal);
        firstMs=RecordingLimits.first(context);
        tailMs=RecordingLimits.tail(context);
        drafts=RecordingLimits.drafts(context,local);
        selectedPack=ModelRoute.forListener(context,language,listener);
        finalPass=new FinalPass(RecordingLimits.beam(context,selectedPack),local && RecordingLimits.quiet(context));
        focusMode=local && fd==null ? RecordingLimits.focus(context) : RecordingFocus.KEEP;
        if(local) recording=new Recording();
        // Keep the service's attribution context, but never pin an Activity during decoding.
        this.context = context instanceof android.app.Activity ? context.getApplicationContext() : context;
        this.listener = listener;
        this.language = language;
        this.silence = silenceMs;
        this.fd = fd;
    }
    private String appPackage;
    void app(String pkg){appPackage=pkg;}
    private String app(){return appPackage!=null?appPackage:context.getPackageName();}
    private boolean automatic;
    void start() {
        start(false);
    }
    void start(boolean automatic) {
        this.automatic = automatic;
        // A replacement may queue immediately after cancellation. The ASR worker
        // joins the previous capture thread before starting the next one.
        Engine previous;
        do {
            previous = OWNER.get();
            if (previous != null && !previous.cancelled) {
                closeFd();
                post(l -> l.error(ERROR_RECOGNIZER_BUSY, "Микрофон уже занят другой диктовкой"));
                return;
            }
        } while (!OWNER.compareAndSet(previous, this));
        UI.removeCallbacks(RELEASE);
        post(l -> l.state("loading"));
        ASR.execute(this::run);
    }
    void pause(boolean value) {
        if (!stopping() && !cancelled && paused!=value) {
            paused = value;segmentRequest=0;
        }
    }
    // The correction belongs to this recording only. Changing models after
    // opening a native session would invalidate its stored audio and decoder.
    java.util.List<String> correctionOptions() {
        Languages.Pack pack = activePack;
        return pack == null ? java.util.Collections.emptyList() : pack.codes;
    }
    boolean chooseRefinementLanguage(String code) {
        if (!paused || stopping() || cancelled || ended || activePack == null) return false;
        if (code != null && !code.isEmpty() && !correctionOptions().contains(code)) return false;
        forcedLanguage = code == null || code.isEmpty() ? null : code;
        return true;
    }
    String refinementLanguage() { return forcedLanguage; }
    FinalPass pausedOptions() {
        return paused && listener instanceof VoiceIme && local && !replay && fd==null
            && !stopping() && !cancelled && !ended && activePack!=null ? finalPass : null;
    }
    boolean changeOptions(FinalPass expected,FinalPass selected) {
        if(expected==null || selected==null || pausedOptions()!=expected || segmentRequest!=0) return false;
        finalPass=selected;
        return true;
    }
    // Never open a new input for a retry. Ownership of the sealed samples moves to the new engine.
    Engine retry(Listener l) {
        if(!retryable())return null;
        Engine e=new Engine(context,language,0,null,l,personal);
        e.selectedPack=activePack!=null?activePack:selectedPack;
        e.finalPass=finalPass;
        e.recording=recording;recording=null;
        e.appPackage=appPackage;
        e.replay=true;e.forcedLanguage=forcedLanguage;e.hints=hints;
        return e;
    }
    boolean retryable(){return !fileOnly && !cancelled && recording!=null && recording.size()>0 && recording.size()==count && stopping();}
    // History owns the sealed PCM. This path has no audio source, live decoder, insertion
    // target or history writer. It still shares model residency and exclusive ASR admission.
    static Engine fromRecording(Context c,Languages.Pack pack,String code,Recording pcm,boolean quiet,Listener listener) {
        if(pack==null || !pack.codes.contains(code) || !pack.installed(c)
                || pcm==null || pcm.size()<=0 || pcm.size()>LIMIT)
            throw new IllegalArgumentException("Expected a complete local recording and a single installed language");
        Engine result=new Engine(c.getApplicationContext(),code,0,null,listener);
        result.selectedPack=pack;
        result.finalPass=new FinalPass(RecordingLimits.beam(c,pack),quiet);
        result.recording=pcm;
        result.replay=true;
        result.fileOnly=true;
        return result;
    }
    void forget() { recording=null; }
    void requestSegment(){
        if(paused && !stopping() && !cancelled && local && segmentRequest==0) {
            segmentRequest=1;
            post(l->l.hint("Проверяю записанный отрезок…"));
        }
    }
    // The settings refer to the current recording. A change to global preferences
    // while paused must not change its decoder or a retry on the same samples.
    private float configureRefinement(long session,FinalPass options) {
        String correction=forcedLanguage;
        if(correction!=null) Native.refineLanguage(session,correction);
        if(options.width!=RecordingLimits.STANDARD_BEAM) Native.refineBeam(session,options.width);
        return options.quiet ? Native.refineQuiet(session,true) : 1f;
    }
    private void runSegment(){
        if(segmentRequest!=1 || !paused || stopping() || cancelled) return;
        segmentRequest=2;
        String result="";
        long temp=0;
        try{
            Recording pcm=recording;
            if(pcm==null || limited || pcm.size()==0) return;
            temp=Native.begin(model,Prefs.nativeLanguage(language),hints);
            for(short[] f:pcm.frames){
                if(!paused||stopping()||cancelled||segmentRequest!=2)return;
                Native.push(temp,f,f.length);
            }
            Native.finish(temp);
            configureRefinement(temp,finalPass);
            Transcript segment = new Transcript();
            String next=segment.refined(Native.refineUntil(temp,null,
                () -> !paused || stopping() || cancelled || segmentRequest!=2));
            if(!segment.missingOpening && Native.refinedSamples(temp)==pcm.size()) result=next;
        }catch(Exception|LinkageError ignored){
        }finally{
            if(temp!=0) Native.close(temp);
            String value=result;
            if(segmentRequest==2) {
                segmentRequest=0;
                post(l->{if(paused && !stopping())l.segment(value);});
            }
        }
    }
    private Runnable reviewOnly(String text, boolean missingOpening) {
        return () -> post(l -> {
            if(local && personal && recording!=null && Policy.keepInterrupted(context))
                Policy.interruptedAudio(context,app(),recording.frames);
            if(retryable()) l.recovered(this);
            if (missingOpening) l.missingOpening(text);
            else l.unverified(text);
        });
    }

    void finishWithTail(){
        if(local && fd==null && !replay && !paused && input.get()==Input.RECORDING && tailMs>0) {
            if(tailSamples<0) tailSamples=tailMs*16;
        }else stop();
    }
    private boolean stopping() {
        return input.get() == Input.STOPPED;
    }
    void stop() {
        input.set(Input.STOPPED);
    }
    void cancel() {
        cancelled = true;
        stop();
        listener = null;
        UI.removeCallbacks(emit);
    }
    private void closeFd() {
        if (fd != null)
            try {
                fd.close();
            } catch (IOException ignored) {
            }
    }
    private void post(Consumer<Listener> action) {
        if (cancelled) return;
        UI.post(() -> {
            Listener current = listener;
            if (current != null && !cancelled) action.accept(current);
        });
    }
    private void run() {
        Thread capture = null;
        try {
            if (cancelled)
                return;
            Languages.Pack pack = selectedPack;
            if (pack == null || !pack.installed(context)) {
                failure(ERROR_LANGUAGE_UNAVAILABLE, "Откройте настройки Syllaba и скачайте языковой пакет.");
                return;
            }
            if(local) issue="";
            limited=RecordingLimits.low(context);
            if(limited) limitPreview();
            // The input thread starts only after admission. The bounded queue protects
            // the start of the utterance while the verified model is being loaded.
            if(fd==null && !replay && !stopping()) {
                capture=new Thread(this::microphone,"Syllaba-PCM");
                capture.start();
            }
            load(context,pack);
            if(cancelled)return;
            if(hints==null)hints=useHints?Lexicon.hints(context):"";
            handle=fileOnly ? Native.beginFile(model,language,hints)
                : Native.begin(model,Prefs.nativeLanguage(language),hints);
            activePack=pack;
            RecordingLimits.observe();
            post(l->l.modelReady(pack.id));
            if(replay) {
                for(short[] f:recording.frames) {
                    if(cancelled)return;
                    count+=f.length;
                    if(fileOnly) Native.appendFile(handle,f,f.length);
                    else Native.push(handle,f,f.length);
                }
                if(count!=recording.size())throw new IllegalStateException("Recording size changed");
            } else if (fd != null) {
                post(l -> l.state("listening"));
                readFile();
            } else if(capture!=null) {
                while (!cancelled && (!ended || !queue.isEmpty())) {
                    short[] audio = queue.poll(80, TimeUnit.MILLISECONDS);
                    if (audio != null && !cancelled && count < LIMIT)
                        decode(audio, audio.length);
                    if(paused && queue.isEmpty())runSegment();
                }
            }
            if (cancelled)
                return;
            if (captureFailure instanceof SecurityException)
                throw (SecurityException) captureFailure;
            if (captureFailure != null || (fd == null && !replay && captured != count)) {
                failure(ERROR_AUDIO,captureFailure!=null && "Decoding too slow".equals(captureFailure.getMessage())
                    ? "Не успеваю обработать звук. Завершите другие приложения и повторите."
                    : "Микрофон занят или недоступен. Проверьте разрешение и другие приложения.");
                return;
            }
            if(fd==null && !replay && count>0 && count<4000) {
                failure(ERROR_NO_MATCH,"Слишком короткая запись. Повторите ещё раз.");return;
            }
            if (count == 0) {
                // A quick stop or empty input has no audio for language selection.
                failure(ERROR_NO_MATCH, "Не расслышал. Попробуйте ещё раз.");
                return;
            }
            flushText();
            post(l -> { l.silence(0f); l.state("refining"); });
            String fallback = transcript.text.trim();
            String full;
            try {
                update(Native.finish(handle),true);
                flushText();
                if (cancelled) return;
                if (!transcript.text.trim().isEmpty()) fallback = transcript.text.trim();
                FinalPass options=finalPass;
                float gain=configureRefinement(handle,options);
                post(l -> {
                    l.refinementStarted(options.width);
                    if(options.quiet) l.quietGain(gain);
                });
                final int total = count;
                full = transcript.refined(Native.refineUntil(handle, samples -> {
                    if (samples < total) post(l -> l.progress(samples, total));
                }, () -> cancelled));
                if (cancelled) return;
                RecordingLimits.observe();
                if (Native.refinedSamples(handle) != count || (full.trim().isEmpty() && !fallback.isEmpty()))
                    throw new IllegalStateException("Incomplete second pass");
                reportLanguage();
                post(l -> l.progress(total, total));
            } catch (RuntimeException | org.json.JSONException | LinkageError e) {
                if(cancelled) return;
                // Keep the last successfully parsed draft even if finish failed mid-event.
                if (fallback.isEmpty()) throw e;
                terminal = reviewOnly(fallback, false);
                return;
            }
            if (transcript.missingOpening && !full.trim().isEmpty())
                terminal = reviewOnly(full, true);
            else if (full.trim().isEmpty())
                failure(timedOut?ERROR_SPEECH_TIMEOUT:ERROR_NO_MATCH, timedOut?"Время ожидания речи истекло":"Не расслышал. Попробуйте ещё раз.");
            else
                terminal=()->post(l->{
                    if(local && personal && recording!=null && Policy.keepAudio(context))
                        Policy.rememberAudio(context,app(),recording.frames);
                    forget();
                    l.result(full);
                });
        } catch (SecurityException ex) {
            failure(ERROR_INSUFFICIENT_PERMISSIONS, "Откройте доступ к микрофону");
        } catch (IOException | ErrnoException ex) {
            failure(ERROR_AUDIO,
                fd == null ? "Не удалось открыть модель. Проверьте свободное место." : "Ошибка чтения аудио");
        } catch(OutOfMemoryError ex) {
            evict=true;
            recording=null;
            failure(ERROR_AUDIO,"Недостаточно памяти. Освободите память и повторите.");
        } catch (Exception | LinkageError ex) {
            failure(ERROR_CLIENT, "Не удалось обработать речь. Повторите запись.");
        } finally {
            stop();
            if (capture != null) awaitCapture(capture);
            closeFd();
            queue.clear();
            if (handle != 0) {
                Native.close(handle);
                handle = 0;
            }
            if (OWNER.compareAndSet(this, null)) {
                scheduleRelease(context);
            }
            if(cancelled) recording=null;
            if(terminal!=null && !cancelled) terminal.run();
            terminal=null;
        }
    }
    private void limitPreview(){
        limited=true;
        evict=true;
        // Final recognition continues to use the native recording. Drop only the optional replay copy.
        if(!replay)recording=null;
        post(l->l.hint(!replay && drafts.interval(false)<drafts.interval(true)
            ? "Мало памяти · обновляю текст реже" : "Мало памяти"));
    }
    private void failure(int code, String msg) {
        flushText();
        if (local) issue=msg;
        terminal=()->post(l -> {
            if(local && personal && recording!=null && recording.size()>0)Policy.interruptedAudio(context,app(),recording.frames);
            forget();
            l.error(code,msg);
        });
    }

    // On the ASR worker only. A timeout must not allow a second AudioRecord to
    // start while the previous recorder is still releasing its hardware.
    private static void awaitCapture(Thread capture) {
        boolean interrupted = false;
        while (capture.isAlive()) {
            try {
                capture.join();
            } catch (InterruptedException ignored) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void enqueue(short[] frame, int length, int total) throws IOException {
        if (cancelled || length == 0) return;
        meter(frame, length, total);
        if (!queue.offer(length == frame.length ? frame : Arrays.copyOf(frame, length)))
            throw new IOException("Decoding too slow");
    }

    private void microphone() {
        capture(()->Microphone.open(context,RATE),null);
    }

    private void focusLost() { focusInterrupted.set(true); }

    // Only the PCM worker starts/stops the device or acquires/releases audio focus.
    void capture(Microphone.Factory source,RecordingFocus.Driver driver) {
        RecordingFocus focus=driver==null ? new RecordingFocus(context,focusMode,this::focusLost)
                                          : new RecordingFocus(driver,focusMode,this::focusLost);
        Microphone mic = null;
        boolean pausedForAudio=false;
        try {
            if (cancelled || stopping()) return;
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            if(!SignalPreview.beforeCapture()) throw new IOException("Signal output busy");
            if (cancelled || stopping()) return;
            mic=source.open();
            boolean hot = false;
            boolean resumed=false;
            int filled = 0;
            short[] frame = new short[FRAME];
            long lastData = 0;
            while (!cancelled && !stopping() && captured < LIMIT) {
                if (focusInterrupted.get()) {
                    if(tailSamples>=0) { stop(); break; }
                    pause(true);
                }
                if (paused) {
                    if (hot) mic.stop();
                    focus.release();
                    boolean interrupted=focusInterrupted.getAndSet(false);
                    pausedForAudio=interrupted;
                    if (hot && local && !interrupted) mic.sound("pause");
                    hot = false;
                    input.compareAndSet(Input.RECORDING, Input.READY);
                    enqueue(frame, filled, captured);
                    filled = 0;
                    pausedAtMs = captured / 16L;
                    post(l -> {
                        if (!stopping() && paused && tailSamples<0) {
                            l.silence(0f);
                            l.state("paused");
                            if(interrupted) l.hint("Звук нужен другому приложению. Чтобы возобновить запись, нажмите «Продолжить».");
                        }
                    });
                    // A release can schedule a tail just as another app interrupts.
                    // Never wait for a resume after the user requested completion.
                    while (paused && !stopping() && tailSamples<0) Thread.sleep(35);
                    if (tailSamples>=0) stop();
                    continue;
                }
                if (!hot) {
                    // Stop permanently revokes the start/resume permit. If it
                    // races an in-flight platform start, release without reading.
                    // A release of a held dictation button during the focus request,
                    // start tone or platform start must not schedule an audio tail.
                    if (!input.compareAndSet(Input.READY, Input.STARTING)) break;
                    if (cancelled || stopping()) break;
                    boolean granted=focus.acquire();
                    if (!cancelled && !stopping() && !paused && !focusInterrupted.get() && local)
                        mic.sound(resumed?"resume":"start");
                    if (cancelled || stopping()) break;
                    if (paused || focusInterrupted.get()) {
                        input.compareAndSet(Input.STARTING, Input.READY);
                        continue;
                    }
                    mic.start();
                    if (!input.compareAndSet(Input.STARTING, Input.RECORDING)) break;
                    pausedForAudio=false;
                    resumed=true;
                    hot = true;
                    lastData = SystemClock.elapsedRealtime();
                    post(l -> {
                        if (!stopping() && !paused && !focusInterrupted.get() && tailSamples<0) {
                            l.state("listening");
                            if(!granted) l.hint("Android отклонил запрос. Музыка и видео могут продолжить играть.");
                        }
                    });
                }
                if (paused || stopping() || cancelled || focusInterrupted.get()) continue;
                int room = Math.min(FRAME - filled, LIMIT - captured);
                int n = mic.read(frame, filled, room);
                if (cancelled) return;
                if (n < 0 || n > room) throw new IOException();
                if (n == 0) {
                    if (paused || stopping()) continue;
                    if (SystemClock.elapsedRealtime() - lastData >= 15000)
                        throw new IOException("No audio from recorder");
                    Thread.sleep(10);
                    continue;
                }
                lastData = SystemClock.elapsedRealtime();
                captured += n;
                if(tailSamples>=0 && (tailSamples-=n)<=0) stop();
                filled += n;
                if (filled == FRAME) {
                    enqueue(frame, filled, captured);
                    filled = 0;
                    frame = new short[FRAME];
                }
            }
            enqueue(frame, filled, captured);
        } catch (Exception e) {
            // A concurrent stop must not hide a lost frame or a failed read.
            if (!cancelled)
                captureFailure = e;
        } finally {
            try {
                if (mic != null) mic.release();
            } catch (RuntimeException e) {
                if (!cancelled && captureFailure == null) captureFailure = e;
            } finally {
                focus.release();
                ended = true; // Publish captured and the last queued fragment to ASR.
                if (mic!=null && local && captured>0 && !pausedForAudio && !focusInterrupted.get())
                    mic.sound(cancelled?"cancel":"stop");
            }
        }
    }
    private void readFile() throws Exception {
        byte[] raw = new byte[FRAME * 2];
        short[] frame = new short[FRAME];
        int carry = 0, idle = 0;
        StructPollfd p = new StructPollfd();
        p.fd = fd.getFileDescriptor();
        p.events = (short) OsConstants.POLLIN;
        StructPollfd[] fds = {p};
        while (!stopping()) {
            if (paused) {
                post(l -> l.state("paused"));
                while (paused && !stopping()) { runSegment();Thread.sleep(30); }
                if (stopping()) break;
                idle = 0;
                post(l -> l.state("listening"));
            }
            if (Os.poll(fds, 100) == 0) {
                if (++idle > 150)
                    throw new IOException("No audio");
                continue;
            }
            idle = 0;
            int read = Os.read(p.fd, raw, carry, raw.length - carry);
            if (read <= 0) {
                if (fd.canDetectErrors()) fd.checkError();
                if (carry != 0) throw new IOException("Incomplete PCM16 sample");
                break;
            }
            // Never report a truncated input stream as a fully checked recording.
            int bytes = read + carry, n = bytes / 2;
            if (bytes > 2 * (LIMIT - count)) throw new IOException("Recording exceeds five minutes");
            for (int i = 0; i < n; ++i) frame[i] = (short) ((raw[i * 2] & 255) | raw[i * 2 + 1] << 8);
            carry = bytes % 2;
            if (carry != 0)
                raw[0] = raw[bytes - 1];
            if (n > 0) {
                meter(frame, n, count + n);
                decode(frame, n);
            }
        }
    }
    private void meter(short[] samples, int n, int total) {
        double power = 0;
        for (int i = 0; i < n; i++) power += (double) samples[i] * samples[i];
        float level = (float) Math.min(1, Math.sqrt(Math.sqrt(power / n) / 6000));
        if(power>n*420.0*420.0)lastSpeechMs=total/16L;
        if(fd==null && !replay) {
            zeroSamples=power==0?zeroSamples+n:0;
            if(zeroSamples>=2*RATE && zeroSamples-n<2*RATE){
                String warning="Нет сигнала микрофона. Проверьте системный выключатель и другие приложения";
                if(local)issue=warning;
                post(l->l.hint(warning));
            }
        }
        if(!warned && total>=RATE*240) {
            warned=true;
            post(l->l.hint("Осталась минута · следующую часть можно добавить отдельно"));
        }
        post(l -> l.level(level, total / 16L));
    }
    private long lastChange, lastSilenceReport = -1000;
    private float lastSilenceFraction;
    private void reportLanguage() {
        if (!Prefs.automatic(language))
            return;
        String code = Native.language(handle);
        if (!code.isEmpty() && !code.equals(detected)) {
            detected = code;
            post(l -> l.detected(code));
        }
    }
    private void decode(short[] audio, int n) throws Exception {
        if(recording!=null)recording.append(audio,n);
        count += n;
        if(!limited && count-lastMemoryCheck>=5*RATE) {
            lastMemoryCheck=count;
            RecordingLimits.observe();
            if(RecordingLimits.low(context))limitPreview();
        }
        update(Native.push(handle, audio, n),false);
        reportLanguage();
        if (fd == null && (automatic || silence > 0) && !paused && !stopping()) {
            long ms = count / 16L;
            long resumed = pausedAtMs;
            long quietMs = RecordingLimits.waiting(ms,Math.max(lastChange,lastSpeechMs),resumed,transcript.wordEndMs);
            float fraction = silence > 0 && !transcript.text.isEmpty()
                ? Math.min(1f, (float) quietMs / silence) : 0f;
            // Report at most four times a second, except an immediate reset on speech.
            if (ms - lastSilenceReport >= 250 || (fraction < lastSilenceFraction && fraction == 0f)) {
                lastSilenceReport = ms;
                lastSilenceFraction = fraction;
                post(l -> l.silence(fraction));
            }
            if(transcript.text.isEmpty() && ms-resumed>firstMs){timedOut=true;stop();}
            else if(silence>0 && !transcript.text.isEmpty() && quietMs>=silence)stop();
        }
    }
    private void update(String json, boolean finishing) throws org.json.JSONException {
        if (json == null || json.length() <= 2)
            return;
        String old = transcript.text;
        int confirmed = transcript.stable;
        transcript.events(json);
        String next = transcript.text;
        int stable = transcript.stable;
        if (!old.equals(next))
            lastChange = count / 16L;
        // Even a hidden draft drives silence detection and recovery on failed refinement.
        if (!replay && drafts.show(finishing) && (!old.equals(next) || confirmed != stable)) {
            synchronized(textLock) {
                pendingWords=next;pendingStable=stable;
                if(!dispatchPending) {
                    dispatchPending=true;
                    UI.postAtTime(emit,drafts.schedule(SystemClock.uptimeMillis(),limited));
                }
            }
        }
    }
    private void flushText(){
        synchronized(textLock){
            if(dispatchPending) {
                UI.removeCallbacks(emit);
                String words=pendingWords;
                int stable=pendingStable;
                pendingWords=null;
                dispatchPending=false;
                if(words!=null && drafts.shouldFlush(SystemClock.uptimeMillis()))post(l->l.text(words,stable));
            }
        }
    }
}
