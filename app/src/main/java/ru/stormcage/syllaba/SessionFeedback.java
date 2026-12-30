package ru.stormcage.syllaba;

import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.View;

/** Optional feedback. Never change the system volume, routing or interruption policy. */
final class SessionFeedback {
    private SessionFeedback() {}
    static String suppression(boolean output,int ringer,boolean silent,int filter) {
        if (!output) return "Звуковой выход недоступен";
        if (ringer!=AudioManager.RINGER_MODE_NORMAL) return "Сигналы отключены беззвучным режимом";
        if (silent) return "Громкость уведомлений выключена";
        if (filter!=NotificationManager.INTERRUPTION_FILTER_ALL) return "Сигналы отключены режимом «Не беспокоить»";
        return "";
    }
    static String muted(Context context) {
        try {
            AudioManager audio = context.getSystemService(AudioManager.class);
            NotificationManager notifications = context.getSystemService(NotificationManager.class);
            if (audio==null || notifications==null) return "Звуковой выход недоступен";
            return suppression(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).length!=0,
                audio.getRingerMode(),audio.isStreamMute(AudioManager.STREAM_NOTIFICATION) ||
                    audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION)==0,
                notifications.getCurrentInterruptionFilter());
        } catch (RuntimeException unavailable) {
            return "Проверьте системные настройки звука";
        }
    }

    // Only call on the audio worker, before starting capture or after closing it.
    static void sound(Context context, String event) {
        try {
            if(SignalSettings.enabled(context,event)) SignalAudio.play(context,event,()->true);
        } catch(RuntimeException ignored) {
            // An inaccessible preference or a missing output must not fail the recording.
        }
    }

    static void haptic(View view, String action) {
        if (view == null || !Prefs.option(view.getContext(), "haptic", true)) return;
        int feedback=effect(action,Build.VERSION.SDK_INT);
        if (feedback<0) return;
        try { view.performHapticFeedback(feedback); }
        catch (RuntimeException unavailable) { /* Input still works without a haptic device. */ }
    }
    static int effect(String action,int sdk) {
        int feedback;
        switch (action) {
            case "holdStart": feedback = HapticFeedbackConstants.LONG_PRESS; break;
            case "holdLock": case "accept":
                feedback = sdk >= 30 ? HapticFeedbackConstants.CONFIRM
                    : HapticFeedbackConstants.VIRTUAL_KEY; break;
            case "threshold":
                feedback = sdk >= 30 ? HapticFeedbackConstants.REJECT
                    : HapticFeedbackConstants.LONG_PRESS; break;
            case "drag": case "revision":
                feedback = sdk >= 27 ? HapticFeedbackConstants.TEXT_HANDLE_MOVE
                    : HapticFeedbackConstants.CLOCK_TICK; break;
            case "stop": case "holdEnd": case "pause": case "cancel":
                feedback = sdk >= 27 ? HapticFeedbackConstants.KEYBOARD_RELEASE
                    : HapticFeedbackConstants.VIRTUAL_KEY; break;
            case "holdCancel": return -1; // the cancel threshold has its own pulse
            default: feedback = HapticFeedbackConstants.KEYBOARD_TAP;
        }
        return feedback;
    }
}
