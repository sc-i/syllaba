package ru.stormcage.syllaba;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Check the originating field at admission and again before each handoff. */
final class Policy {
    private static final String PROFILE = "privacy.profile.", OLD_LANGUAGE = "app-language.";
    private static final String ONCE = "privacy.next";
    final boolean capture, personal, share, review, copyOnly;
    final String language;

    Policy(boolean capture, boolean personal, boolean share, boolean review, boolean copyOnly, String language) {
        this.capture = capture;
        this.personal = personal;
        this.share = share;
        this.review = review;
        this.copyOnly = copyOnly;
        this.language = language;
    }

    static boolean valid(String pkg) {
        return pkg != null && pkg.length() <= 220
            && pkg.matches("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z][a-zA-Z0-9_]*)*");
    }

    static Set<String> profiles(Context c) {
        Set<String> result = new TreeSet<>();
        for (String key : Prefs.get(c).getAll().keySet()) {
            String pkg = key.startsWith(PROFILE) ? key.substring(PROFILE.length())
                : key.startsWith(OLD_LANGUAGE) ? key.substring(OLD_LANGUAGE.length()) : "";
            if (valid(pkg)) result.add(pkg);
        }
        return result;
    }

    static Policy profile(Context c, String pkg) {
        SharedPreferences store = Prefs.get(c);
        String saved = store.getString(PROFILE + pkg, "");
        int sep = saved.indexOf('|');
        String flags = sep < 0 ? "" : saved.substring(0, sep);
        String lang = sep < 0 ? store.getString(OLD_LANGUAGE + pkg, "") : saved.substring(sep + 1);
        return new Policy(!flags.contains("m"), !flags.contains("p"), !flags.contains("s"),
            flags.contains("r"), flags.contains("c"), lang);
    }

    static void save(Context c, String pkg, Policy p) {
        if (!valid(pkg)) throw new IllegalArgumentException("Invalid package");
        SharedPreferences.Editor edit = Prefs.get(c).edit().remove(OLD_LANGUAGE + pkg);
        if (p == null) edit.remove(PROFILE + pkg);
        else edit.putString(PROFILE + pkg, (p.capture ? "" : "m") + (p.personal ? "" : "p")
            + (p.share ? "" : "s") + (p.review ? "r" : "") + (p.copyOnly ? "c" : "") + "|" + p.language);
        edit.apply();
    }

    private static EditorInfo field(Context c) {
        return c instanceof InputMethodService ? ((InputMethodService)c).getCurrentInputEditorInfo() : null;
    }
    static String origin(Context c) {
        EditorInfo e = field(c);
        return e == null ? c instanceof InputMethodService ? "" : c.getPackageName() : e.packageName;
    }
    static Policy forApp(Context c, String pkg) {
        EditorInfo e = field(c);
        boolean restricted = c instanceof InputMethodService && (e == null || pkg == null
            || !pkg.equals(e.packageName) || (e.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0);
        return effective(c, pkg, restricted);
    }
    static Policy effective(Context c, String pkg, boolean restricted) {
        Policy p = profile(c, pkg);
        boolean enabled = p.capture && pkg != null && !pkg.isEmpty();
        boolean personal = enabled && p.personal && !restricted;
        return new Policy(enabled, personal, personal && p.share, p.review || Prefs.option(c,"review",false),
            p.copyOnly || Prefs.option(c,"copyOnly",false), p.language.isEmpty() ? ModelRoute.language(c,c instanceof InputMethodService ? ModelRoute.KEYBOARD : ModelRoute.EDITOR) : p.language);
    }

    static boolean oncePending(Context c) { return Prefs.option(c, ONCE, false); }
    static synchronized void once(Context c) { Prefs.get(c).edit().putBoolean(ONCE,!oncePending(c)).apply(); }
    static void cancelOnce(Context c) { Prefs.get(c).edit().remove(ONCE).apply(); }
    static synchronized Policy begin(Context c, String pkg) {
        Policy p = forApp(c,pkg);
        if (!p.capture || !oncePending(c)) return p;
        cancelOnce(c);
        return new Policy(true,false,false,p.review,p.copyOnly,p.language);
    }

    static void remember(Context c, String text, boolean pending) {
        PrivateHistory.text(c, origin(c), pending ? PrivateHistory.PENDING : PrivateHistory.TEXT, text);
    }
    static void interrupted(Context c, String text) {
        PrivateHistory.text(c, origin(c), PrivateHistory.DRAFT, text);
    }
    static boolean canRestore(Context c, String source, String target) {
        if (!valid(source) || !valid(target) || oncePending(c) || !forApp(c,target).personal) return false;
        Policy initial=forApp(c.getApplicationContext(),source);
        return source.equals(target) ? initial.personal : initial.share;
    }
    static String pending(Context c) { return PrivateHistory.pending(c,null,null,false); }
    static String pendingSource(Context c) { return PrivateHistory.pending(c,null,null,true); }
    static boolean permitsPending(Context c,String text) {
        return text!=null && !text.isEmpty() && text.equals(pending(c));
    }
    static void consumed(Context c, String text) {
        consumed(c,null,text);
    }
    static void consumed(Context c,String source,String text) {
        if (text != null && !text.isEmpty()) PrivateHistory.pending(c,source,text,false);
    }
    static boolean keepAudio(Context c) { return PrivateHistory.enabled(c, PrivateHistory.AUDIO); }
    static boolean keepInterrupted(Context c) { return PrivateHistory.enabled(c, PrivateHistory.DRAFT); }
    static boolean audioAllowed(Context c, String pkg) { return keepAudio(c) && forApp(c,pkg).personal; }
    static void rememberAudio(Context c, List<short[]> frames) { rememberAudio(c,origin(c),frames); }
    static void rememberAudio(Context c, String pkg, List<short[]> frames) {
        PrivateHistory.audio(c,pkg,PrivateHistory.AUDIO,frames);
    }
    static void interruptedAudio(Context c, String pkg, List<short[]> frames) {
        PrivateHistory.audio(c,pkg,PrivateHistory.INCOMPLETE,frames);
    }

    static void warn(Context c, String message) {
        Context app = c.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app,message,Toast.LENGTH_LONG).show());
    }
    static final class Transfer {
        final String pkg, text;
        final String id = java.util.UUID.randomUUID().toString();
        Transfer(String pkg,String text) { this.pkg=pkg; this.text=text; }
    }
    private static Transfer transfer;
    static synchronized Transfer take(String id) {
        if (transfer == null || !transfer.id.equals(id)) return null;
        Transfer result=transfer;
        transfer=null;
        return result;
    }
    static void export(Context c, String text) { export(c,origin(c),text); }
    static void export(Context c, String pkg, String text) {
        if (text == null || text.trim().isEmpty() || !forApp(c,pkg).share) {
            warn(c,"Для этого текста экспорт недоступен.");
            return;
        }
        // Keep private text out of task intents, saved state and the recent-apps list.
        String id;
        synchronized (Policy.class) {
            transfer=new Transfer(pkg,text);
            id=transfer.id;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> take(id),30000);
        Intent intent = new Intent(c,PrivacyActivity.class).putExtra("export",id);
        if (!(c instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(intent);
        } catch (RuntimeException error) {
            take(id);
            warn(c,"Не удалось открыть экспорт. Текст остался на экране.");
        }
    }
}
