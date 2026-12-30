package ru.stormcage.syllaba;

import android.content.Context;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Versioned, bounded interchange. No access to preferences outside the two dictionary keys. */
final class Lexicon {
    static final int MAX_BYTES = 64 * 1024;
    static final int MAX_VOCABULARY = 800;
    private static final String FORMAT = "syllaba.lexicon";
    final String vocabulary;
    final Replacements rules;

    Lexicon(String vocabulary, Replacements rules) {
        this.vocabulary = vocabulary;
        this.rules = rules;
    }
    static Lexicon read(Context c) {
        return new Lexicon(Prefs.vocabulary(c), Replacements.read(c));
    }
    static String hints(Context c) {
        return TermList.recent(Prefs.vocabulary(c),TermList.WORD_LIMIT);
    }
    boolean same(Lexicon other) {
        return vocabulary.equals(other.vocabulary) && rules.from.equals(other.rules.from) && rules.to.equals(other.rules.to);
    }
    boolean empty() {
        return vocabulary.trim().isEmpty() && rules.from.isEmpty();
    }
    void save(Context c) {
        Prefs.get(c).edit().putString("vocabulary", vocabulary).putString(Replacements.LIST, rules.encode()).apply();
    }

    static class Invalid extends IOException {
        Invalid(String message) { super(message); }
        Invalid() { this("Выберите корректный файл словаря Syllaba в формате JSON."); }
    }

    static String valid(String value, boolean vocabulary) throws Invalid {
        if (vocabulary && value.length() > MAX_VOCABULARY)
            throw new Invalid("Словарь длиннее 800 знаков. Сократите список перед сохранением.");
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\t' || vocabulary && (cp == '\n' || cp == '\r')) continue;
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.SURROGATE
                    || cp >= 0x2028 && cp <= 0x202e || cp >= 0x2066 && cp <= 0x2069)
                throw new Invalid("Недопустимый управляющий символ в словаре или замене.");
        }
        return value;
    }

    String encode() throws IOException {
        StringWriter out = new StringWriter();
        try (JsonWriter writer = new JsonWriter(out)) {
            writer.beginObject().name("format").value(FORMAT).name("version").value(1);
            writer.name("vocabulary").value(valid(vocabulary,true));
            writer.name("replacements").beginArray();
            for (int i = 0; i < rules.from.size(); i++)
                writer.beginArray().value(valid(rules.from.get(i),false)).value(valid(rules.to.get(i),false)).endArray();
            writer.endArray().endObject();
        }
        return out.toString();
    }

    static Lexicon decode(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) != -1) {
            if (n == 0 || out.size() + n > MAX_BYTES) throw new Invalid("Выберите файл размером до 64 КиБ.");
            out.write(chunk, 0, n);
        }
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            Set<String> seen = new HashSet<>();
            String vocabulary = null;
            Replacements rules = new Replacements();
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!seen.add(name)) throw new Invalid();
                switch (name) {
                    case "format":
                        if (!FORMAT.equals(string(reader))) throw new Invalid();
                        break;
                    case "version":
                        if (reader.peek() != JsonToken.NUMBER || !"1".equals(reader.nextString()))
                            throw new Invalid("Эта версия файла словаря не поддерживается.");
                        break;
                    case "vocabulary":
                        vocabulary = valid(string(reader),true);
                        break;
                    case "replacements":
                        reader.beginArray();
                        while (reader.hasNext()) {
                            reader.beginArray();
                            String source = valid(string(reader),false), target = valid(string(reader),false);
                            reader.endArray();
                            if (source.length() > 64 || target.length() > 96)
                                throw new Invalid("Слишком длинная фраза в правиле №" + (rules.from.size()+1) + ".");
                            String error = rules.set(-1,source,target);
                            if (error != null) throw new Invalid("Правило №" + (rules.from.size()+1) + ". " + error);
                        }
                        reader.endArray();
                        break;
                    default: throw new Invalid();
                }
            }
            reader.endObject();
            if (seen.size() != 4 || reader.peek() != JsonToken.END_DOCUMENT) throw new Invalid();
            return new Lexicon(vocabulary, rules);
        } catch (Invalid e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new Invalid();
        }
    }

    private static String string(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new Invalid();
        return reader.nextString();
    }

    /** Preview built from snapshots. Existing rules always win until explicitly selected. */
    static final class Merge {
        final Lexicon local, incoming;
        final ArrayList<Integer> conflicts = new ArrayList<>(), additions = new ArrayList<>();
        final Set<Integer> selected = new HashSet<>();
        final String vocabulary;
        int duplicates;
        int repeatedTerms, addedTerms;

        Merge(Lexicon local, Lexicon incoming) throws Invalid {
            this.local = local;
            this.incoming = incoming;
            vocabulary = combine(local.vocabulary, incoming.vocabulary);
            if (vocabulary.length() > MAX_VOCABULARY)
                throw new Invalid("Вместе словари длиннее 800 знаков. Сократите один из них и повторите импорт.");
            for (int i = 0; i < incoming.rules.from.size(); i++) {
                int old = local.rules.find(incoming.rules.from.get(i));
                if (old < 0) additions.add(i);
                else if (local.rules.to.get(old).equals(incoming.rules.to.get(i))) duplicates++;
                else conflicts.add(i);
            }
            if (local.rules.from.size() + additions.size() > Replacements.LIMIT)
                throw new Invalid("После объединения получится больше 64 замен. Освободите место и повторите импорт.");
        }

        private String combine(String local, String incoming) {
            Set<String> keys = new HashSet<>();
            for (String term : TermList.terms(local)) keys.add(TermRules.key(term));
            ArrayList<String> added = new ArrayList<>();
            for (String term : TermList.terms(incoming)) {
                String key = TermRules.key(term);
                if (key.isEmpty()) continue;
                if (!keys.add(key)) { repeatedTerms++; continue; }
                added.add(term);
                addedTerms++;
            }
            if (local.isEmpty() && repeatedTerms==0) return incoming;
            return TermList.append(local,added);
        }

        boolean changed() {
            return !vocabulary.equals(local.vocabulary) || !additions.isEmpty() || !selected.isEmpty();
        }

        Lexicon result() {
            Replacements out = local.rules.copy();
            for (int i : additions) {
                out.from.add(incoming.rules.from.get(i));
                out.to.add(incoming.rules.to.get(i));
            }
            for (int i : conflicts) {
                if (!selected.contains(i)) continue;
                String source = incoming.rules.from.get(i);
                int at = out.find(source);
                out.from.set(at,source);
                out.to.set(at,incoming.rules.to.get(i));
            }
            return new Lexicon(vocabulary,out);
        }
    }
}
