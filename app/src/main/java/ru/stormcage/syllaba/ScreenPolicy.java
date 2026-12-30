package ru.stormcage.syllaba;

import android.content.Context;
import android.view.View;

/** A view-scoped request. It cannot change the device timeout or wake a locked device. */
final class ScreenPolicy {
    static final String KEY = "screenPolicy";
    static final int SYSTEM = 0, LISTENING = 1, PANEL = 2;

    static int mode(Context context) {
        return Prefs.get(context).getInt(KEY, SYSTEM);
    }

    static boolean keep(int mode, boolean visible, String phase) {
        return visible && (mode == PANEL || (mode == LISTENING && "listening".equals(phase)));
    }

    static void apply(View view, boolean visible, String phase) {
        if (view == null) return;
        boolean keep = keep(mode(view.getContext()), visible, phase);
        if (view.getKeepScreenOn() != keep) view.setKeepScreenOn(keep);
    }
}
