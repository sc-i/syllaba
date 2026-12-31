package ru.stormcage.syllaba;

import android.content.Context;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.content.SharedPreferences;
import java.util.*;

final class Prefs {
    static SharedPreferences get(Context c) {
        return c.getSharedPreferences("syllaba", Context.MODE_PRIVATE);
    }
    static DraftDisplay draftDisplay(Context c) {
        SharedPreferences p=get(c);
        return DraftDisplay.from(p.getBoolean("live",true),p.getBoolean("deferPreview",false),
                p.getBoolean("stablePreview",false));
    }
    static boolean automatic(String code) {
        return "auto".equals(code) || "auto-all".equals(code)
            || (code != null && code.startsWith("auto:"));
    }
    static String nativeLanguage(String code) {
        return "auto".equals(code) ? "auto-ru-en" : "auto-all".equals(code) ? "auto" : code;
    }
    static String displayCode(String code) {
        return automatic(code) ? "Авто" : Languages.base(code).toUpperCase(Locale.ROOT);
    }
    static String title(String mode) {
        if (!automatic(mode)) return Languages.label(mode);
        ArrayList<String> names = new ArrayList<>();
        for (String code : Languages.choices(mode)) names.add(displayCode(code));
        return "Авто · " + String.join(" + ", names);
    }
    static String language(Context c) {
        return get(c).getString("lang", "auto");
    }
    @SuppressWarnings("deprecation")
    static String requestLanguage(Context context, Intent intent) {
        Object tag = intent.hasExtra(RecognizerIntent.EXTRA_LANGUAGE)
            ? intent.getExtras().get(RecognizerIntent.EXTRA_LANGUAGE) : null;
        if (tag != null && !(tag instanceof String)) return "";
        return requestLanguage((String)tag,
            get(context).getString("service-language", ""), language(context));
    }
    static String requestLanguage(String tag, String service, String general) {
        if (tag != null && !tag.trim().isEmpty()) return Languages.resolveTag(tag);
        return service.isEmpty() ? general : service;
    }
    static void select(Context c, String mode, Languages.Pack pack) {
        if (pack == null || !pack.accepts(mode) || !pack.installed(c)) return;
        String oldMode = language(c);
        Languages.Pack old = ModelRoute.resolve(c, ModelRoute.EDITOR, oldMode);
        SharedPreferences.Editor e = get(c).edit().putString("lang", mode).putString("pack", pack.id)
            .putString("last-" + pack.id, mode);
        if (old != null && old != pack)
            e.putString("previous-pack", old.id).putString("previous-mode", oldMode);
        if (automatic(mode)) e.putString("group-" + pack.id, mode);
        e.apply();
    }
    static final class Pin {
        final Languages.Pack pack;
        final String mode;
        Pin(Languages.Pack pack, String mode) { this.pack = pack; this.mode = mode; }
        String key() { return pack.id + "/" + mode; }
    }
    static Pin previous(Context c) {
        Languages.Pack previous = ModelCatalog.byId(get(c).getString("previous-pack", ""));
        String mode = get(c).getString("previous-mode", "");
        if (previous == null || !previous.accepts(mode) || !previous.installed(c)
                || previous.id.equals(get(c).getString("pack", Languages.BUILTIN))) return null;
        return new Pin(previous,mode);
    }
    static List<Pin> pins(Context c) {
        ArrayList<Pin> list = new ArrayList<>();
        for (String entry : get(c).getString("pins", "").split(";")) {
            int slash = entry.indexOf('/');
            if (slash < 1) continue;
            Languages.Pack pack = ModelCatalog.byId(entry.substring(0, slash));
            String mode = entry.substring(slash + 1);
            if (pack != null && pack.accepts(mode) && pack.installed(c)) list.add(new Pin(pack, mode));
            if (list.size() == 2) break;
        }
        return list;
    }
    static boolean hasPins(Context c) { return !pins(c).isEmpty(); }
    static void savePins(Context c, List<Pin> list) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (Pin pin : list) {
            if (pin.pack.accepts(pin.mode) && pin.pack.installed(c)) keys.add(pin.key());
            if (keys.size() == 2) break;
        }
        get(c).edit().putString("pins", String.join(";", keys)).apply();
    }
    static void cycle(Context c) {
        String task=ModelRoute.keyboardTarget(c);
        String current=ModelRoute.language(c,task);
        List<Pin> pinned = pins(c);
        if (!pinned.isEmpty()) {
            Pin first = pinned.get(0);
            boolean onFirst = first.mode.equals(current)
                && first.pack == ModelRoute.resolve(c,task,current);
            if (!onFirst || pinned.size() == 2) {
                Pin next = pinned.get(onFirst ? 1 : 0);
                ModelRoute.bind(c,task,next.pack,next.mode);
                return;
            }
        }
        Languages.Pack p = ModelRoute.resolve(c,task,current);
        if (p == null) return;
        if (!pinned.isEmpty() && p.codes.size()==1) {
            ModelRoute.bind(c,task,ModelCatalog.byId(Languages.BUILTIN),"auto");
            return;
        }
        String group = ModelRoute.group(c,task,p);
        LinkedHashSet<String> order = new LinkedHashSet<>();
        if (p.builtin()) order.add("auto");
        if (group != null && p.accepts(group)) order.add(group);
        order.addAll(p.builtin() ? Arrays.asList("ru", "en", "uk", "auto-all") : p.codes);
        ArrayList<String> list = new ArrayList<>(order);
        ModelRoute.bind(c,task,p,list.get((list.indexOf(current) + 1) % list.size()));
    }
    static int silence(Context c) { return get(c).getInt("silence", 0); }
    static boolean option(Context c, String key, boolean fallback) {
        return get(c).getBoolean(key, fallback);
    }
    static String vocabulary(Context c) { return get(c).getString("vocabulary", ""); }
}
