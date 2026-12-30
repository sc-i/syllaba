package ru.stormcage.syllaba;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;
import java.util.Objects;

/** One confirmed reply. A PendingIntent identifies its creator, not its final component. */
final class RecognitionDelivery {
    // Both the query and the results list carry the text in a deferred reply.
    private static final int MAX_TEXT = 12000;
    private final Activity owner;
    private final String caller, recipient;
    private final PendingIntent pending;
    private final Bundle extras;
    private boolean attempted;

    private RecognitionDelivery(Activity owner, String caller, String recipient,
                                PendingIntent pending, Bundle extras) {
        this.owner = owner;
        this.caller = caller;
        this.recipient = recipient;
        this.pending = pending;
        this.extras = extras;
    }

    @SuppressWarnings("deprecation")
    static RecognitionDelivery from(Activity activity) {
        try {
            Intent request = activity.getIntent();
            if (request == null || !RecognizerIntent.ACTION_RECOGNIZE_SPEECH.equals(request.getAction()))
                return null;
            String caller = activity.getCallingPackage();
            if (caller != null && !Policy.valid(caller)) return null;
            Bundle args = request.getExtras();
            // External audio belongs to VoiceService. Never substitute a live microphone.
            if (args != null && (args.containsKey(RecognizerIntent.EXTRA_AUDIO_SOURCE)
                    || args.containsKey(RecognizerIntent.EXTRA_AUDIO_INJECT_SOURCE))) return null;
            String dataKey = RecognizerIntent.EXTRA_RESULTS_PENDINGINTENT_BUNDLE;
            String pendingKey = RecognizerIntent.EXTRA_RESULTS_PENDINGINTENT;
            if (args == null || !args.containsKey(pendingKey)) {
                if (caller == null || (args != null && args.containsKey(dataKey))) return null;
                return new RecognitionDelivery(activity, caller, caller, null, null);
            }
            Object token = args.get(pendingKey);
            if (!(token instanceof PendingIntent)) return null;
            PendingIntent pending = (PendingIntent) token;
            String creator = pending.getCreatorPackage();
            if (!Policy.valid(creator) || (caller != null && !caller.equals(creator))
                    || pending.getCreatorUid() < 0
                    || !Process.myUserHandle().equals(pending.getCreatorUserHandle())
                    || (Build.VERSION.SDK_INT >= 31 && pending.isImmutable())) return null;
            Bundle extras = new Bundle();
            if (args.containsKey(dataKey)) {
                Object data = args.get(dataKey);
                if (!(data instanceof Bundle) || !copyExtras((Bundle) data, extras, false)) return null;
            }
            return new RecognitionDelivery(activity, caller, creator, pending, extras);
        } catch (RuntimeException malformed) {
            // Even looking up a key can unparcel a caller-supplied object on older Android.
            return null;
        }
    }

    // Rebuild from bounded scalar values. SearchView wraps its metadata in APP_DATA.
    @SuppressWarnings("deprecation")
    private static boolean copyExtras(Bundle source, Bundle dest, boolean nested) {
        if (source.size() > 16) return false;
        for (String key : source.keySet()) {
            if (key == null || key.length() > 80 || !key.matches("[A-Za-z0-9_.-]+")
                    || key.startsWith("android.") || "calling_package".equals(key) || "origin".equals(key)
                    || SearchManager.QUERY.equals(key)
                    || SearchManager.USER_QUERY.equals(key) || SpeechRecognizer.CONFIDENCE_SCORES.equals(key)
                    || SpeechRecognizer.RESULTS_RECOGNITION.equals(key)) return false;
            Object value = source.get(key);
            if (SearchManager.APP_DATA.equals(key)) {
                if (nested || !(value instanceof Bundle)) return false;
                Bundle appData = new Bundle();
                if (!copyExtras((Bundle) value, appData, true)) return false;
                dest.putBundle(key, appData);
            } else if (value instanceof String && ((String) value).length() <= 128) {
                dest.putString(key, (String) value);
            } else if (value instanceof Boolean) dest.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) dest.putInt(key, (Integer) value);
            else if (value instanceof Long) dest.putLong(key, (Long) value);
            else return false;
        }
        return true;
    }

    String recipient() { return recipient; }
    boolean deferred() { return pending != null; }

    synchronized boolean allowed(Context c) {
        if (attempted) return false;
        // A known caller and the creator must be the same package at admission.
        Policy policy = Policy.forApp(c, recipient);
        return policy.share && !policy.copyOnly && !Policy.oncePending(c);
    }

    synchronized String send(Activity activity, String text) {
        if (attempted) return "Этот запрос уже обработан.";
        if (text != null && text.length() > MAX_TEXT) return "Сократите текст до 12 000 знаков.";
        if (text == null || text.trim().isEmpty()) return "Нет текста для отправки.";
        try {
            if (owner != activity || activity.isFinishing() || activity.isDestroyed()
                    || !Objects.equals(caller, activity.getCallingPackage())) return "Запрос больше не активен.";
            if (!allowed(activity)) return "Правила приватности запрещают отправку текста.";
            ArrayList<String> results = new ArrayList<>(1);
            results.add(text);
            Intent result = new Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, results);
            attempted = true;
            if (pending == null) activity.setResult(Activity.RESULT_OK, result);
            else {
                result.putExtras(extras).putExtra(SearchManager.QUERY, text);
                pending.send(activity, Activity.RESULT_OK, result);
            }
            return "";
        } catch (PendingIntent.CanceledException | RuntimeException unavailable) {
            return "Не удалось передать текст. Получатель недоступен.";
        }
    }
}
