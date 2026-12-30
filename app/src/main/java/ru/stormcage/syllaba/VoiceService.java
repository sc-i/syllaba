package ru.stormcage.syllaba;

import android.content.Context;
import android.content.ContextParams;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.RecognitionSupport;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.io.IOException;
import java.util.ArrayList;

/** Platform speech recognition entry point. All session state is confined to the main thread. */
public final class VoiceService extends RecognitionService {
    private Session active;
    // A fixed reason only, never the caller, language, audio or transcript.
    private static String lastIssue = "";
    static String lastIssue() { return lastIssue; }
    static String reason(int code) {
        switch (code) {
        case SpeechRecognizer.ERROR_AUDIO: return "Сбой звука. Проверьте микрофон или целостность PCM.";
        case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "Проверьте доступ к микрофону у клиента и Syllaba.";
        case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "Другая запись ещё обрабатывается.";
        case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "За отведённое время речь не началась.";
        case SpeechRecognizer.ERROR_NO_MATCH: return "Речь не распознана. Попробуйте другую фразу.";
        case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED: return "Запрошенный язык не поддерживается.";
        case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE: return "Установите нужный языковой пакет.";
        default: return "Ошибка запроса или проверки результата.";
        }
    }

    private final class Session implements ModelRoute.SystemClient {
        final Callback callback;
        final boolean partial;
        final boolean reportLanguage;
        final ArrayList<String> allowed;
        Engine engine;
        String lastPartial;
        boolean ready;
        boolean speaking;
        boolean ended;

        Session(Callback callback, Intent intent) {
            this.callback = callback;
            partial = intent.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            reportLanguage = Build.VERSION.SDK_INT >= 34
                && intent.getBooleanExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, false);
            allowed = reportLanguage ? intent.getStringArrayListExtra(
                RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES) : null;
        }

        @Override public void detected(String code) {
            if (!current() || !reportLanguage || Build.VERSION.SDK_INT < 34)
                return;
            String tag = Languages.tag(code);
            if (allowed != null && !allowed.isEmpty() && !allowed.contains(tag)) {
                boolean included = false;
                for (Object candidate : allowed) {
                    if (candidate instanceof String && code.equals(Languages.resolveTag((String)candidate))) {
                        included = true;
                        break;
                    }
                }
                if (!included) return;
            }
            Bundle data = new Bundle();
            data.putString(SpeechRecognizer.DETECTED_LANGUAGE, tag);
            data.putInt(SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL,
                SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL_UNKNOWN);
            callback.languageDetection(data);
        }
        boolean current() {
            return active == this;
        }
        void disconnected() {
            if (current()) {
                active = null;
                if (engine != null)
                    engine.cancel();
            }
        }
        void beginSpeech() throws RemoteException {
            if (!speaking) {
                speaking = true;
                callback.beginningOfSpeech();
            }
        }
        void endSpeech() throws RemoteException {
            if (speaking && !ended) {
                ended = true;
                callback.endOfSpeech();
            }
        }
        @Override
        public void state(String state) {
            if (!current())
                return;
            try {
                if ("listening".equals(state) && !ready) {
                    ready = true;
                    callback.readyForSpeech(new Bundle());
                } else if ("refining".equals(state)) {
                    endSpeech();
                }
            } catch (RemoteException e) {
                disconnected();
            }
        }
        @Override
        public void level(float normalized, long elapsedMs) {
            if (!current() || !ready || ended)
                return;
            try {
                float rms = Math.max(0.00001f, Math.min(1f, normalized));
                callback.rmsChanged((float) (20.0 * Math.log10(rms)));
            } catch (RemoteException e) {
                disconnected();
            }
        }
        @Override
        public void text(String text, int stable) {
            if (!current() || ended || text == null || text.trim().isEmpty() || text.equals(lastPartial))
                return;
            try {
                beginSpeech();
                if (partial) {
                    lastPartial = text;
                    callback.partialResults(resultBundle(text));
                }
            } catch (RemoteException e) {
                disconnected();
            }
        }
        @Override
        public void result(String text) {
            if (!current())
                return;
            active = null;
            try {
                if (text == null || text.trim().isEmpty()) {
                    endSpeech();
                    lastIssue = reason(SpeechRecognizer.ERROR_NO_MATCH);
                    callback.error(SpeechRecognizer.ERROR_NO_MATCH);
                } else {
                    beginSpeech();
                    endSpeech();
                    lastIssue = "";
                    callback.results(resultBundle(text));
                }
            } catch (RemoteException ignored) {
            }
        }
        @Override
        public void unverified(String text) {
            // RecognitionService has no standard final-result flag for an unchecked draft.
            // Return an error rather than presenting it as a verified final result.
            error(SpeechRecognizer.ERROR_CLIENT, "Не удалось проверить запись целиком.");
        }
        @Override
        public void error(int code, String message) {
            if (!current())
                return;
            active = null;
            try {
                endSpeech();
                lastIssue = reason(code);
                callback.error(code);
            } catch (RemoteException ignored) {
            }
        }
    }

    private static Bundle resultBundle(String text) {
        Bundle bundle = new Bundle();
        ArrayList<String> results = new ArrayList<>();
        results.add(text);
        bundle.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, results);
        return bundle;
    }

    private String language(Intent intent) {
        // A detection request only enables callbacks. It must not override EXTRA_LANGUAGE.
        String requested = Prefs.requestLanguage(this, intent);
        if (Build.VERSION.SDK_INT < 34 || !Prefs.automatic(requested)
            || !intent.getBooleanExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, false))
            return requested;
        return restrict(requested, intent.getStringArrayListExtra(
            RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES));
    }

    static String restrict(String mode, ArrayList<String> allowed) {
        if (!Prefs.automatic(mode) || allowed == null || allowed.isEmpty()) return mode;
        ArrayList<String> choices = new ArrayList<>();
        for (String code : Languages.choices(mode)) {
            for (Object tag : allowed) {
                if (tag instanceof String && code.equals(Languages.resolveTag((String)tag))) {
                    choices.add(code);
                    break;
                }
            }
        }
        return choices.isEmpty() ? "" : Languages.mode(choices);
    }

    static int silenceMillis(Object input) {
        long value = 1400;
        if (input instanceof Number) value = ((Number)input).longValue();
        else if (input instanceof String) {
            try { value = Long.parseLong(((String)input).trim()); }
            catch (NumberFormatException ignored) {}
        }
        return (int)Math.max(500L, Math.min(10000L, value));
    }

    @SuppressWarnings("deprecation")
    private static boolean matches(Intent intent, String key, int expected) {
        return !intent.hasExtra(key) || Integer.valueOf(expected).equals(intent.getExtras().get(key));
    }

    private static boolean validLanguage(String language) {
        return Prefs.automatic(language) || Languages.supported(language);
    }

    @SuppressWarnings("deprecation")
    static boolean validAudioFormat(Intent intent) {
        // The extra names are compile-time constants even on Oreo. Never resolve a
        // legacy URI or fall back to the microphone for an unsupported stream.
        if (intent.hasExtra(RecognizerIntent.EXTRA_AUDIO_INJECT_SOURCE)) return false;
        if (!intent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE)) return true;
        return Build.VERSION.SDK_INT >= 33
            && matches(intent, RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            && matches(intent, RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            && matches(intent, RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000);
    }

    @Override
    protected void onStartListening(Intent intent, Callback callback) {
        if (active != null) {
            sendError(callback, SpeechRecognizer.ERROR_RECOGNIZER_BUSY);
            return;
        }
        ParcelFileDescriptor fd = null;
        if (Build.VERSION.SDK_INT >= 33) {
            fd = intent.getParcelableExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, ParcelFileDescriptor.class);
        }
        if (!validAudioFormat(intent) || (intent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE) && fd == null)) {
            close(fd);
            sendError(callback, SpeechRecognizer.ERROR_CLIENT);
            lastIssue = "Неверный внешний поток. Нужен PCM16, моно, 16 кГц на Android 13 или новее.";
            return;
        }
        String lang = language(intent);
        if (!validLanguage(lang)) {
            close(fd);
            sendError(callback, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED);
            return;
        }
        if (ModelRoute.resolve(this,ModelRoute.SERVICE,lang) == null) {
            close(fd);
            sendError(callback, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE);
            return;
        }
        Bundle extras = intent.getExtras();
        int silence = silenceMillis(extras == null ? null :
            extras.get(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS));
        Session session = new Session(callback, intent);
        active = session;
        try {
            Context context = this;
            // Attribute work to the caller before returning from onStartListening.
            // A supplied audio stream never opens the microphone. Only AudioRecord
            // captures live input and checks both attribution links on that path.
            if (Build.VERSION.SDK_INT >= 31) {
                context = createContext(new ContextParams.Builder()
                                            .setNextAttributionSource(callback.getCallingAttributionSource())
                                            .build());
            }
            session.engine = new Engine(context, lang, silence, fd, session);
            session.engine.start();
        } catch (RuntimeException e) {
            active = null;
            if (session.engine != null)
                session.engine.cancel();
            else
                close(fd);
            sendError(callback, e instanceof SecurityException
                ? SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS : SpeechRecognizer.ERROR_CLIENT);
        }
    }

    @Override
    protected void onStopListening(Callback callback) {
        if (active != null && active.callback == callback)
            active.engine.stop();
    }

    @Override
    protected void onCancel(Callback callback) {
        if (active != null && active.callback == callback) {
            Session session = active;
            active = null;
            session.engine.cancel();
        }
    }

    @Override
    public void onCheckRecognitionSupport(Intent intent, SupportCallback callback) {
        if (!validLanguage(language(intent))) {
            callback.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED);
            return;
        }
        if (!validAudioFormat(intent)) {
            callback.onError(SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT);
            return;
        }
        callback.onSupportResult(new RecognitionSupport.Builder()
                                     .setInstalledOnDeviceLanguages(Languages.tags(this,true))
                                     .setSupportedOnDeviceLanguages(Languages.tags(this,false))
                                     .build());
    }

    @Override
    public void onDestroy() {
        if (active != null) {
            Session session = active;
            active = null;
            session.engine.cancel();
        }
        super.onDestroy();
    }

    private static void sendError(Callback callback, int code) {
        lastIssue = reason(code);
        try {
            callback.error(code);
        } catch (RemoteException ignored) {
        }
    }

    private static void close(ParcelFileDescriptor fd) {
        if (fd != null)
            try {
                fd.close();
            } catch (IOException ignored) {
            }
    }
}
