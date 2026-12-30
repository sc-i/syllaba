package ru.stormcage.syllaba;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.PersistableBundle;
import android.widget.Toast;

/** Only verified local dictation goes through this stage. No client requests or partial text. */
final class FinalText {
    static final class Versions {
        final String live, checked, commands, rendered;
        final boolean explicit;
        final SpokenCommands.Choice choice;
        private final SpokenCommands.Result spoken;
        private final Replacements replacements;
        private final boolean auto;

        Versions(String live,String checked,SpokenCommands.Result spoken,boolean auto,Replacements replacements) {
            this.live = live;
            this.checked = checked;
            this.commands = spoken.text;
            this.choice = spoken.choice;
            this.spoken = spoken;
            this.auto = auto;
            this.replacements = choice==null ? null : replacements;
            TermRules.Result result=replacements==null ? null : replacements.render(commands,spoken.explicitEnd);
            this.rendered = result==null ? commands : result.text;
            this.explicit = !auto || (result==null ? spoken.explicitEnd : result.explicitEnd);
        }

        Versions choose(int index) {
            SpokenCommands.Result next=spoken.choose(index);
            return next==spoken ? this : new Versions(live,checked,next,auto,replacements);
        }
    }

    static int mode(Context c) {
        int selected = Prefs.get(c).getInt("spokenCommands", 0);
        return selected == 1 || selected == 2 || selected == SpokenCommands.ONLY ? selected : 0;
    }
    static boolean onlyCommands(Context c) {
        return !Prefs.option(c,"literal",false) && mode(c)==SpokenCommands.ONLY;
    }
    static String action(Context c,String text) {
        return onlyCommands(c) ? SpokenCommands.action(text,Prefs.option(c,"commandNav",false),
            Prefs.option(c,"commandEdit",false)) : "";
    }
    static boolean openTerm(android.app.Activity editor,String checked) {
        if (!onlyCommands(editor) || !Prefs.option(editor,"commandTerms",false)
            || !Policy.forApp(editor,editor.getPackageName()).personal) return false;
        String term=SpokenCommands.term(checked);
        if (term.isEmpty()) return false;
        editor.startActivity(new android.content.Intent(editor,ReplacementsActivity.class)
            .putExtra(ReplacementsActivity.EXTRA_TERMS,true)
            .putExtra(ReplacementsActivity.EXTRA_HINT,term));
        return true;
    }
    static boolean suggest(Context c) {
        return Prefs.option(c,"suggestTerms",true) && !Prefs.option(c,"literal",false) && !onlyCommands(c);
    }
    static String apply(Context c, String text) {
        return versions(c,"",text).rendered;
    }
    static Versions versions(Context c, String live, String checked) {
        return versions(c, live, checked, true);
    }
    static Versions versions(Context c, String live, String checked, boolean personal) {
        int mode = mode(c);
        if (Prefs.option(c,"literal",false))
            return new Versions(live,checked,new SpokenCommands.Result(checked,true),false,null);
        boolean auto = Prefs.option(c,"modelMarks",true);
        String text = auto ? checked : TextEdges.withoutModelMarks(checked);
        // Commands are parsed before user substitutions so replacement text cannot issue commands.
        SpokenCommands.Result next=SpokenCommands.parse(text,mode);
        boolean replace=personal && mode!=SpokenCommands.ONLY && Prefs.option(c,Replacements.ENABLED,true)
            && Prefs.get(c).contains(Replacements.LIST);
        return new Versions(live,checked,next,auto,replace ? Replacements.read(c) : null);
    }

    static String insert(Context c,CharSequence before,CharSequence selected,CharSequence after,String words) {
        return insert(c,before,selected,after,words,onlyCommands(c));
    }
    static String insert(Context c,CharSequence before,CharSequence selected,CharSequence after,
                         String words, boolean explicit) {
        if (Prefs.option(c,"literal",false) || words.isEmpty()) return words;
        return TextEdges.insert(before==null?"":before.toString(),selected==null?"":selected.toString(),
            after==null?"":after.toString(),words,explicit,Prefs.option(c,"smart",true),
            before!=null && Prefs.option(c,"capital",false),Prefs.option(c,"joinSpaces",true),
            after!=null && Prefs.option(c,"trailingSpace",false));
    }
    static boolean doubleSpace(Context c,String draft,int cursor) {
        return !Prefs.option(c,"literal",false) && Prefs.option(c,"doubleSpace",false)
            && TextEdges.doubleSpace(draft,cursor);
    }
    static ClipData clip(String value) {
        ClipData data = ClipData.newPlainText("Syllaba", value);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
        data.getDescription().setExtras(extras);
        return data;
    }
    static boolean copy(Context c, String value) {
        try {
            c.getSystemService(ClipboardManager.class).setPrimaryClip(clip(value));
            return true;
        } catch (RuntimeException e) {
            Toast.makeText(c, "Не удалось скопировать. Текст остался на экране.",Toast.LENGTH_LONG).show();
            return false;
        }
    }
}
