package ru.stormcage.syllaba;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import java.util.ArrayList;

/** Literal corrections for verified dictations. No access to editor contents. */
final class Replacements {
    static final int LIMIT = 64;
    static final String ENABLED = "useReplacements";
    static final String LIST = "replacements.v1";
    final ArrayList<String> from = new ArrayList<>(), to = new ArrayList<>();

    static Replacements read(Context context) {
        return parse(Prefs.get(context).getString(LIST,"[]"));
    }
    static Replacements parse(String value) {
        Replacements rules = new Replacements();
        try {
            JSONArray a = new JSONArray(value);
            for (int i=0; i<a.length() && rules.from.size()<LIMIT; i++) {
                JSONArray pair = a.optJSONArray(i);
                if (pair == null || pair.length()!=2 || !(pair.opt(0) instanceof String)
                    || !(pair.opt(1) instanceof String)) continue;
                rules.set(-1,pair.getString(0),pair.getString(1));
            }
        } catch (JSONException ignored) { return new Replacements(); }
        return rules;
    }
    Replacements copy() {
        Replacements copy = new Replacements();
        copy.from.addAll(from);
        copy.to.addAll(to);
        return copy;
    }
    int find(String source) {
        String key=TermRules.key(source);
        for (int i=0; i<from.size(); i++)
            if (key.equals(TermRules.key(from.get(i)))) return i;
        return -1;
    }
    String set(int index,String source,String target) {
        try {
            Lexicon.valid(source,false);
            Lexicon.valid(target,false);
        } catch(Lexicon.Invalid e) {return e.getMessage();}
        String a=source.trim(), b=target.trim(), key=TermRules.key(a);
        if (key.isEmpty() || a.length()>64 || !a.codePoints().anyMatch(Character::isLetterOrDigit))
            return "Укажите слово или фразу до 64 символов";
        if (b.isEmpty() || b.length()>96 || TermRules.key(b).isEmpty())
            return "Введите замену до 96 символов";
        if (a.equals(b)) return "Написание уже совпадает";
        int other=find(a);
        if (other>=0 && other!=index) return "Такая фраза уже есть";
        if (index<0) {
            if (from.size()>=LIMIT) return "Можно добавить до 64 замен";
            from.add(a); to.add(b);
        } else {
            from.set(index,a); to.set(index,b);
        }
        return null;
    }
    String setVariants(int index,String source,String target,String variants) {
        Replacements next=copy();
        String error=next.set(index,source,target);
        if (error!=null) return error;
        for (String variant:variants.split("[,\\r\\n]+")) {
            if (variant.trim().isEmpty()) continue;
            error=next.set(-1,variant,target);
            if (error!=null) return "«"+variant.trim()+"» · "+error;
        }
        from.clear();
        from.addAll(next.from);
        to.clear();
        to.addAll(next.to);
        return null;
    }
    String conflict(int index,String source) {
        for (int i=0;i<from.size();i++) {
            if (i!=index && TermList.overlap(source,from.get(i))) return from.get(i);
        }
        return "";
    }
    String encode() {
        JSONArray list=new JSONArray();
        for (int i=0; i<from.size(); i++) list.put(new JSONArray().put(from.get(i)).put(to.get(i)));
        return list.toString();
    }
    void save(Context c) { Prefs.get(c).edit().putString(LIST,encode()).apply(); }
    String apply(String text) {
        return TermRules.apply(text,from.toArray(new String[0]),to.toArray(new String[0]));
    }
    TermRules.Result render(String text,boolean explicitEnd) {
        return TermRules.substitute(text,from.toArray(new String[0]),to.toArray(new String[0]),true,explicitEnd);
    }
    static String verified(Context c, String text) {
        if (!Prefs.option(c,ENABLED,true) || !Prefs.get(c).contains(LIST)) return text;
        return read(c).apply(text);
    }
    static String summary(Context c) {
        int count=read(c).from.size();
        if (count==0) return "Заменять заданные слова после проверки";
        return (Prefs.option(c,ENABLED,true) ? "Включено" : "Выключено")+"  ·  "+count+" из "+LIMIT;
    }
}
