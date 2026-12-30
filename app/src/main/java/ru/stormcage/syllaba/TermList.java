package ru.stormcage.syllaba;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Separate presentation order from lookup keys. New or edited entries go last. */
final class TermList {
    static final int WORD_LIMIT = 200;
    private TermList() {}

    static ArrayList<String> terms(String text) {
        ArrayList<String> out = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = start;
            while (end < text.length() && ",\r\n".indexOf(text.charAt(end)) < 0) end++;
            String term = text.substring(start, end).trim();
            // Legacy lists use literal quotes. Decode only a complete quoted field
            // with an embedded comma, which could not be stored as one term before.
            if (term.startsWith("\"") && end < text.length() && text.charAt(end) == ',') {
                int begin = text.indexOf('"',start);
                int close = quotedEnd(text,begin);
                if (close > end) {
                    term = text.substring(begin + 1,close).replace("\"\"","\"").trim();
                    end = close + 1;
                    while (end < text.length() && ",\r\n".indexOf(text.charAt(end)) < 0) end++;
                }
            }
            if (!TermRules.key(term).isEmpty()) out.add(term);
            start = end + 1;
        }
        return out;
    }

    static int quotedEnd(String text, int start) {
        for (int i = start + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') return -1;
            if (c != '"') continue;
            if (i + 1 < text.length() && text.charAt(i + 1) == '"') { i++; continue; }
            int after = i+1;
            while (after < text.length() && (text.charAt(after)==' ' || text.charAt(after)=='\t')) after++;
            return after == text.length() || ",\r\n".indexOf(text.charAt(after)) >= 0 ? i : -1;
        }
        return -1;
    }

    static String storage(String term) {
        return term.indexOf(',') < 0 ? term : "\"" + term.replace("\"","\"\"") + "\"";
    }

    static String append(String current, List<String> terms) {
        if (terms.isEmpty()) return current;
        ArrayList<String> fields = new ArrayList<>();
        if (!current.isEmpty()) fields.add(current);
        for (String term : terms) fields.add(storage(term));
        String display = String.join(", ",fields);
        // Literal quotes at the edges of two different terms can otherwise
        // turn into one quoted comma field. A line break is unambiguous.
        if (display.length() > 800 || display.indexOf('"') >= 0
                && terms(display).size() != terms(current).size() + terms.size())
            return String.join("\n",fields);
        return display;
    }

    static String duplicate(String text) {
        Set<String> seen = new HashSet<>();
        for (String term : terms(text)) if (!seen.add(TermRules.key(term))) return term;
        return "";
    }

    static boolean contains(String vocabulary, String value) {
        String key = TermRules.key(value);
        for (String term : terms(vocabulary)) if (key.equals(TermRules.key(term))) return true;
        return false;
    }

    static String updated(String current, String edited) {
        Set<String> keep = new HashSet<>(terms(edited));
        ArrayList<String> out = new ArrayList<>();
        for (String term : terms(current)) if (keep.remove(term)) out.add(term);
        for (String term : terms(edited)) if (keep.remove(term)) out.add(term);
        return append("",out);
    }

    static String recent(String text, int limit) {
        return String.join(", ",recentTerms(text,limit));
    }

    static int words(String term) {
        return TermRules.key(term).split(" ").length;
    }

    static List<String> recentTerms(String text, int limit) {
        return new Preview(text,limit).included;
    }

    /** Preview the exact input to TinyASR before its own phrase filtering. */
    static final class Preview {
        final List<String> included = new ArrayList<>(), excluded = new ArrayList<>();
        final int wordCount;

        Preview(String text, int limit) {
            List<String> all = terms(text);
            int count = 0;
            boolean full = false;
            for (int i = all.size()-1; i >= 0; i--) {
                String term = all.get(i);
                int size = words(term);
                // Skip an impossible term. Stop at the first whole phrase that
                // would fit on its own but no longer fits beside the newer ones.
                if (size <= limit && count + size > limit) full = true;
                if (size > limit || full) {
                    excluded.add(term);
                } else {
                    included.add(term);
                    count += size;
                }
            }
            Collections.reverse(included);
            Collections.reverse(excluded);
            wordCount = count;
        }
    }

    static String prioritize(String text, String term) {
        ArrayList<String> all = terms(text);
        if (words(term) > WORD_LIMIT || !all.remove(term)) return text;
        all.add(term);
        String updated = append("",all);
        return terms(updated).equals(all) ? updated : text;
    }

    static boolean overlap(String first, String second) {
        String a = " " + TermRules.key(first) + " ", b = " " + TermRules.key(second) + " ";
        if (a.contains(b) || b.contains(a)) return true;
        for (int n = 3; n < Math.min(a.length(), b.length()); n++)
            if (a.regionMatches(0,b,b.length()-n,n) || b.regionMatches(0,a,a.length()-n,n)) return true;
        return false;
    }
}
