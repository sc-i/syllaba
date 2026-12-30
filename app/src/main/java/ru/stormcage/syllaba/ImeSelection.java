package ru.stormcage.syllaba;

import android.app.Application;
import android.content.ComponentName;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

/** Tracks transitions only while Syllaba is running. Stores no keyboard IDs or input. */
public final class ImeSelection extends Application {
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if((level>=TRIM_MEMORY_RUNNING_LOW && level<=TRIM_MEMORY_RUNNING_CRITICAL)
            || level>=TRIM_MEMORY_BACKGROUND)Engine.unload();
    }
    @Override public void onLowMemory(){ super.onLowMemory();Engine.unload(); }
    private static final String AWAY = "otherImeSelected";
    private AutoStartGate gate;
    // Volatile session state only. The platform may report our own subtype as
    // "previous" on a switch. Never guess a keyboard or save its ID to disk.
    private ComponentName lastOther, observedPrevious;
    private long observedAt;
    static java.util.List<android.view.inputmethod.InputMethodInfo> returnKeyboards(Context c) {
        java.util.List<android.view.inputmethod.InputMethodInfo> keyboards = new java.util.ArrayList<>();
        android.view.inputmethod.InputMethodManager manager = c.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (manager == null) return keyboards;
        for (android.view.inputmethod.InputMethodInfo ime : manager.getEnabledInputMethodList()) {
            if (ime.getPackageName().equals(c.getPackageName())) continue;
            boolean text = ime.getSubtypeCount() == 0;
            for (int i = 0; i < ime.getSubtypeCount(); ++i) {
                android.view.inputmethod.InputMethodSubtype type = ime.getSubtypeAt(i);
                if (!type.isAuxiliary() && "keyboard".equalsIgnoreCase(type.getMode())) {text = true; break;}
            }
            if (text) keyboards.add(ime);
        }
        return keyboards;
    }
    static String returnChoice(Context c) {
        return Prefs.get(c).getString("returnKeyboard","");
    }
    ComponentName previousInMemory() {
        return SystemClock.elapsedRealtime() - observedAt < 360000L ? observedPrevious : null;
    }
    private final ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) {
            refresh();
        }
    };

    // The system can bind a newly selected IME before or after its secure
    // setting notification. Confirm the protected broadcast against the
    // actual setting. Neither signal is allowed to start audio directly.
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (gate == null || !Intent.ACTION_INPUT_METHOD_CHANGED.equals(intent.getAction()))
                return;
            String id = intent.getStringExtra("input_method_id");
            if (refresh() && id != null && new ComponentName(context, VoiceIme.class)
                .equals(ComponentName.unflattenFromString(id)))
                gate.selected(SystemClock.elapsedRealtime());
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        // A selected keyboard must be visible even when automatic audio is disabled.
        gate = new AutoStartGate(Prefs.option(this, AWAY, false));
        IntentFilter filter = new IntentFilter(Intent.ACTION_INPUT_METHOD_CHANGED);
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(changes, filter, Context.RECEIVER_NOT_EXPORTED);
        else
            registerReceiver(changes, filter);
        getContentResolver().registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, observer);
        refresh();
    }

    boolean refresh() {
        if (gate == null)
            return false;
        String current;
        try {
            current = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        } catch (SecurityException e) {
            current = null;
        }
        ComponentName ime = current == null ? null : ComponentName.unflattenFromString(current);
        if (ime == null) {
            lastOther = observedPrevious = null;
            gate.discard();
            return false;
        }
        boolean ours = new ComponentName(this, VoiceIme.class).equals(ime);
        if (!ours) {
            observedPrevious = null;
            lastOther = ime;
        } else if (lastOther != null) {
            observedPrevious = lastOther;
            observedAt = SystemClock.elapsedRealtime();
            lastOther = null;
        }
        boolean before = gate.wasAway();
        gate.observe(ours, SystemClock.elapsedRealtime());
        if (gate.wasAway() != before)
            Prefs.get(this).edit().putBoolean(AWAY, gate.wasAway()).apply();
        return ours;
    }

    boolean ready() {
        return refresh() && gate.ready(SystemClock.elapsedRealtime());
    }

    boolean requestPanel() {
        return refresh() && gate.requestPanel(SystemClock.elapsedRealtime());
    }

    void preparingView() {
        if (refresh()) gate.preparingView(SystemClock.elapsedRealtime());
    }

    boolean take(boolean eligible) {
        return refresh() && gate.take(SystemClock.elapsedRealtime(), eligible);
    }

    void discard() {
        if (gate != null)
            gate.discard();
    }
}
