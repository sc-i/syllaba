package ru.stormcage.syllaba;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.List;

/** A task chooses an installed model and a mode together. Never guess a replacement for a broken binding. */
final class ModelRoute {
    static final String EDITOR = "editor", KEYBOARD = "keyboard", SERVICE = "service";
    interface SystemClient extends Engine.Listener {}
    private ModelRoute() {}

    static String title(String task) {
        return KEYBOARD.equals(task) ? "Голосовая клавиатура" :
            SERVICE.equals(task) ? "Служба Android" : "Редактор Syllaba";
    }
    static String language(Context c,String task) {
        if (!EDITOR.equals(task)) {
            String own=Prefs.get(c).getString(task+"-language","");
            if (!own.isEmpty()) return own;
        }
        return Prefs.language(c);
    }
    static String id(Context c,String task) {
        return Prefs.get(c).getString(EDITOR.equals(task)?"pack":task+"-pack","");
    }
    static boolean separate(Context c,String task) {
        return !EDITOR.equals(task) && (!id(c,task).isEmpty()
            || !Prefs.get(c).getString(task+"-language","").isEmpty());
    }
    static String keyboardTarget(Context c) {
        return separate(c,KEYBOARD) ? KEYBOARD : EDITOR;
    }
    static Languages.Pack resolve(Context c,String task,String mode) {
        if (mode==null || mode.isEmpty()) return null;
        String packId=id(c,task);
        if (!packId.isEmpty()) {
            Languages.Pack pinned=ModelCatalog.byId(packId);
            if (pinned!=null && pinned.accepts(mode)) return pinned.installed(c)?pinned:null;
            if (mode.equals(language(c,task))) return null;
        }
        // An explicit language from an Android client or application profile wins.
        // Old service-language entries lack a pack ID and retain legacy selection.
        if (!EDITOR.equals(task)) return resolve(c,EDITOR,mode);
        return Languages.installed(c,mode);
    }
    static Languages.Pack forListener(Context c,String language,Engine.Listener listener) {
        String task=listener instanceof VoiceIme || listener instanceof ReviewRetake ? KEYBOARD
            : listener instanceof SystemClient || listener instanceof RecognizeActivity ? SERVICE : EDITOR;
        return resolve(c,task,language);
    }
    static boolean bind(Context c,String task,Languages.Pack pack,String mode) {
        if (pack==null || !pack.accepts(mode) || !pack.installed(c)) return false;
        if (EDITOR.equals(task)) {
            Prefs.select(c,mode,pack);
            return true;
        }
        SharedPreferences.Editor change=Prefs.get(c).edit().putString(task+"-language",mode)
            .putString(task+"-pack",pack.id);
        if (Prefs.automatic(mode)) change.putString(task+"-group-"+pack.id,mode);
        change.apply();
        return true;
    }
    static String group(Context c,String task,Languages.Pack pack) {
        String original=Prefs.get(c).getString("group-"+pack.id,null);
        String saved=EDITOR.equals(task)||!separate(c,task)?original:
            Prefs.get(c).getString(task+"-group-"+pack.id,original);
        return saved!=null && pack.accepts(saved)?saved:null;
    }
    static void reset(Context c,String task) {
        if (!EDITOR.equals(task)) Prefs.get(c).edit().remove(task+"-language").remove(task+"-pack").apply();
    }
    static String removalMessage(Context c,List<Languages.Pack> removed) {
        StringBuilder text=new StringBuilder();
        for(String task:new String[]{KEYBOARD,SERVICE}) {
            String bound=id(c,task);
            for (Languages.Pack pack:removed) if (pack.id.equals(bound))
                text.append("\n").append(title(task)).append(" перейдёт на общий режим вместо ").append(bound).append(".");
        }
        return text.toString();
    }
    static void removed(Context c,List<Languages.Pack> removed) {
        for(String task:new String[]{KEYBOARD,SERVICE})
            for (Languages.Pack pack:removed) if (pack.id.equals(id(c,task))) reset(c,task);
    }
}
