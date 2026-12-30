package ru.stormcage.syllaba;

/** Literal, leftmost-longest substitutions in a finished transcript. */
final class TermRules {
    private TermRules() {}

    static String key(String source) {
        if (source == null) return "";
        StringBuilder out = new StringBuilder(source.length());
        boolean space = false;
        for (int i = 0; i < source.length();) {
            int c = source.codePointAt(i);
            i += Character.charCount(c);
            if (horizontal(c)) {
                space = out.length() > 0;
            } else {
                if (lineBreak(c)) return "";
                if (space) out.append(' ');
                out.appendCodePoint(fold(c));
                space = false;
            }
        }
        return out.toString();
    }

    static String apply(String text, String[] from, String[] to) {
        return substitute(text,from,to,false,false).text;
    }

    static final class Result {
        final String text;
        final boolean explicitEnd;
        Result(String text,boolean explicitEnd) {this.text=text; this.explicitEnd=explicitEnd;}
    }
    private static boolean mark(char c) { return ".,:;!?…。，、！？".indexOf(c)>=0; }

    /** In an ASR transcript the untouched tail keeps its origin even if an earlier word changed. */
    static Result substitute(String text,String[] from,String[] to,boolean transcript,boolean explicitEnd) {
        if (text == null || text.isEmpty() || from == null || to == null) return new Result(text,explicitEnd);
        int count = Math.min(from.length, to.length);
        if (count == 0) return new Result(text,explicitEnd);
        String[] keys = new String[count];
        for (int i = 0; i < count; i++) {
            String k = key(from[i]);
            if (!k.isEmpty() && !key(to[i]).isEmpty()) keys[i] = k;
        }

        StringBuilder result = null;
        int copied = 0;
        int limit = nextAddress(text, 0);
        for (int at = 0; at < text.length();) {
            if (at == limit) {
                while (at < text.length() && !separator(text.charAt(at))) at++;
                limit = nextAddress(text, at);
                continue;
            }
            int c = text.codePointAt(at);
            int best = -1, end = at;
            if (!separator(c) && (at == 0 || !word(text.codePointBefore(at)))) {
                int first = fold(c);
                for (int i = 0; i < count; i++) {
                    if (keys[i] == null || keys[i].codePointAt(0) != first) continue;
                    int match = matchEnd(text, at, limit, keys[i]);
                    if (match > end) {
                        best = i;
                        end = match;
                    }
                }
            }
            if (best < 0) {
                at += Character.charCount(c);
            } else {
                if (result == null) result = new StringBuilder(text.length());
                String replacement=to[best];
                if (transcript && end==text.length()) explicitEnd=true;
                else if (transcript && end==text.length()-1 && mark(text.charAt(end))
                        && mark(replacement.charAt(replacement.length()-1))) {
                    // A spoken ending outranks a rule's ending. Both outrank the model's stop.
                    if (explicitEnd) replacement=replacement.substring(0,replacement.length()-1);
                    else { end++; explicitEnd=true; }
                }
                result.append(text, copied, at).append(replacement);
                copied = at = end;
            }
        }
        return new Result(result == null ? text : result.append(text, copied, text.length()).toString(),explicitEnd);
    }

    private static int matchEnd(String text, int at, int limit, String key) {
        for (int i = 0; i < key.length();) {
            if (at >= limit) return -1;
            int expected = key.codePointAt(i);
            i += Character.charCount(expected);
            int actual = text.codePointAt(at);
            if (expected == ' ') {
                if (!horizontal(actual)) return -1;
                do { at++; } while (at < limit && horizontal(text.charAt(at)));
            } else {
                if (fold(actual) != expected) return -1;
                at += Character.charCount(actual);
            }
        }
        return at < text.length() && word(text.codePointAt(at)) ? -1 : at;
    }

    // Protect the entire non-space token, including paths and queries. Look
    // ahead so even a multiword rule cannot consume the start of an address.
    private static int nextAddress(String text, int start) {
        int token = start;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (separator(c)) {
                token = i + 1;
            } else if (c == '@' || text.startsWith("//", i)
                    || (c == '.' && i > token && i + 1 < text.length()
                        && word(text.codePointBefore(i)) && word(text.codePointAt(i + 1)))) {
                return token;
            }
        }
        return text.length();
    }

    private static int fold(int c) {
        return Character.toLowerCase(Character.toUpperCase(c));
    }

    static boolean word(int c) {
        int type = Character.getType(c);
        return Character.isLetterOrDigit(c) || type == Character.CONNECTOR_PUNCTUATION
            || type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
            || type == Character.ENCLOSING_MARK;
    }

    private static boolean separator(int c) {
        return horizontal(c) || lineBreak(c);
    }

    private static boolean horizontal(int c) {
        return c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR;
    }

    private static boolean lineBreak(int c) {
        return (c >= '\n' && c <= '\r') || c == 0x85 || c == 0x2028 || c == 0x2029;
    }
}
