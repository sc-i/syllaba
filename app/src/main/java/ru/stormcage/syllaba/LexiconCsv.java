package ru.stormcage.syllaba;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/** One physical line per entry. A broken quote must not consume the next entry. */
final class LexiconCsv {
    static final int MAX_BYTES = 3_000_000, MAX_ROWS = 1000;
    final Lexicon local;
    final boolean terms;
    final ArrayList<Row> rows = new ArrayList<>();
    private final BitSet selected = new BitSet();
    private int valid;

    static final class Row {
        final String source, target, error;
        final int length;
        Row(String source, String target, String error) {
            this.source = source;
            this.target = target;
            this.error = error;
            length = error == null && target == null ? TermList.storage(source).length() : 0;
        }
        String label(int number) {
            String text = error != null ? error : target == null ? source : source + "  →  " + target;
            return number + ".  " + text;
        }
    }

    private LexiconCsv(Lexicon local, boolean terms) {
        this.local = local;
        this.terms = terms;
    }

    static LexiconCsv read(InputStream in, Lexicon local, boolean terms) throws IOException {
        byte[] bytes = new byte[MAX_BYTES];
        int size = 0;
        while (size < bytes.length) {
            int n = in.read(bytes,size,bytes.length-size);
            if (n == -1) break;
            if (n == 0) throw new IOException();
            size += n;
        }
        if (size == MAX_BYTES && in.read() != -1) throw new Lexicon.Invalid("Выберите CSV до 3 МБ.");
        LexiconCsv review = new LexiconCsv(local,terms);
        Map<String,Integer> seen = new HashMap<>();
        for (String item : terms ? TermList.terms(local.vocabulary) : local.rules.from)
            seen.put(TermRules.key(item),0);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(bytes,0,size),StandardCharsets.UTF_8.newDecoder()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int number = review.rows.size() + 1;
                if (number > MAX_ROWS) throw new Lexicon.Invalid("В CSV больше 1000 строк. Разделите файл.");
                if (number == 1 && line.startsWith("\ufeff")) line = line.substring(1);
                try {
                    review.rows.add(parse(line,terms,seen,number));
                    review.valid++;
                } catch (Lexicon.Invalid e) {
                    review.rows.add(new Row(null,null,e.getMessage()));
                }
            }
        } catch (CharacterCodingException e) {
            throw new Lexicon.Invalid("Сохраните CSV в кодировке UTF-8 и повторите импорт.");
        }
        if (review.rows.isEmpty()) throw new Lexicon.Invalid("В файле нет строк.");
        review.selectAll(true);
        return review;
    }

    private static Row parse(String line, boolean terms, Map<String,Integer> seen, int number)
            throws Lexicon.Invalid {
        if (line.length() > 2 * Lexicon.MAX_VOCABULARY + 2)
            throw new Lexicon.Invalid("Слишком длинная строка");
        Lexicon.valid(line,false);
        if (line.trim().isEmpty()) throw new Lexicon.Invalid("Пустая строка");
        String[] fields = new String[terms ? 1 : 2];
        String columns = terms ? "Нужна одна колонка" : "Нужны две колонки";
        int pos = 0;
        for (int i = 0; i < fields.length; i++) {
            while (pos < line.length() && space(line.charAt(pos))) pos++;
            if (pos < line.length() && line.charAt(pos) == '"') {
                int end = TermList.quotedEnd(line,pos);
                if (end < 0) throw new Lexicon.Invalid("Проверьте кавычки");
                fields[i] = line.substring(pos+1,end).replace("\"\"","\"").trim();
                pos = end+1;
                while (pos < line.length() && space(line.charAt(pos))) pos++;
            } else {
                int start = pos;
                while (pos < line.length() && line.charAt(pos) != ',') {
                    if (line.charAt(pos) == '"') throw new Lexicon.Invalid("Проверьте кавычки");
                    pos++;
                }
                fields[i] = line.substring(start,pos).trim();
            }
            if ((pos < line.length()) != (i < fields.length-1)) throw new Lexicon.Invalid(columns);
            pos++;
        }
        String source = fields[0], target = terms ? null : fields[1];
        String key = TermRules.key(source);
        if (key.isEmpty() || !terms && TermRules.key(target).isEmpty())
            throw new Lexicon.Invalid("Пустая ячейка");
        if (terms) {
            if (TermList.storage(source).length() > Lexicon.MAX_VOCABULARY)
                throw new Lexicon.Invalid("Слишком длинная подсказка · до 800 знаков");
        } else {
            if (source.length() > 64 || target.length() > 96)
                throw new Lexicon.Invalid("Слишком длинная замена · до 64 и 96 знаков");
            String error = new Replacements().set(-1,source,target);
            if (error != null) throw new Lexicon.Invalid(error);
        }
        Integer prior = seen.putIfAbsent(key,number);
        if (prior != null) throw new Lexicon.Invalid(prior == 0
            ? (terms ? "Подсказка уже есть" : "Для этой фразы уже есть замена")
            : "Повтор строки " + prior);
        return new Row(source,target,null);
    }

    private static boolean space(char c) { return c == ' ' || c == '\t'; }

    int skipped() { return rows.size()-valid; }
    int count() { return selected.cardinality(); }
    boolean all() { return count() == valid; }
    boolean selected(int index) { return selected.get(index); }
    void select(int index, boolean on) {
        if (rows.get(index).error == null) selected.set(index,on);
    }
    void selectAll(boolean on) {
        for (int i=0; i<rows.size(); i++) select(i,on);
    }

    int limit() { return terms ? Lexicon.MAX_VOCABULARY : Replacements.LIMIT; }

    int used() {
        if (!terms) return local.rules.from.size()+count();
        // Avoid joining a whole oversized file on every checkbox change.
        int length = local.vocabulary.length();
        for (int i=selected.nextSetBit(0); i>=0; i=selected.nextSetBit(i+1))
            length += (length == 0 ? 0 : 1) + rows.get(i).length;
        return length > limit() ? length : vocabulary().length();
    }

    private String vocabulary() {
        ArrayList<String> additions = new ArrayList<>();
        for (int i=selected.nextSetBit(0); i>=0; i=selected.nextSetBit(i+1))
            additions.add(rows.get(i).source);
        return TermList.append(local.vocabulary,additions);
    }

    Lexicon result(Lexicon current) throws Lexicon.Invalid {
        if (!local.same(current)) throw new Lexicon.Invalid("Словарь изменился. Откройте CSV ещё раз.");
        if (count() == 0) throw new Lexicon.Invalid("Выберите строки.");
        if (used() > limit()) throw new Lexicon.Invalid("Не хватает места. Выберите меньше строк.");
        Replacements rules = local.rules.copy();
        if (terms) return new Lexicon(Lexicon.valid(vocabulary(),true),rules);
        for (int i=selected.nextSetBit(0); i>=0; i=selected.nextSetBit(i+1)) {
            Row row = rows.get(i);
            String error = rules.set(-1,row.source,row.target);
            if (error != null) throw new Lexicon.Invalid(error);
        }
        return new Lexicon(local.vocabulary,rules);
    }
}
