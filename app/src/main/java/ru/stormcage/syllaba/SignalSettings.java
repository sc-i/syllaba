package ru.stormcage.syllaba;

import android.content.Context;

/** Signal output follows the system notification route, never the microphone route. */
final class SignalSettings {
    static final String THEME="signalTheme", VOLUME="signalVolume";

    static String[] themes() { return new String[]{"Системные","Капли","Струны"}; }

    private static int read(Context context,String key,int fallback,int max) {
        try {
            int value=Prefs.get(context).getInt(key,fallback);
            return value>=0 && value<=max ? value : fallback;
        } catch (ClassCastException invalid) { return fallback; }
    }

    static int theme(Context c) { return read(c,THEME,0,2); }
    static int volume(Context c) { return read(c,VOLUME,42,100); }

    static String name(String event) {
        if(event!=null) switch(event) {
            case "start": return "Начало";
            case "pause": return "Пауза";
            case "resume": return "Продолжение";
            case "stop": return "Завершение";
            case "cancel": return "Отмена";
        }
        return "";
    }

    static boolean enabled(Context context,String event) {
        try {
            return !name(event).isEmpty() && Prefs.option(context,"sound."+event,false);
        } catch (ClassCastException invalid) { return false; }
    }

    static String unavailable(Context c) {
        return volume(c)==0 ? "Громкость сигналов Syllaba на нуле" : SessionFeedback.muted(c);
    }

    static String status(Context c) {
        String problem=unavailable(c);
        return problem.isEmpty() ? "Звук зависит от громкости уведомлений" : problem;
    }

    private SignalSettings() {}
}
