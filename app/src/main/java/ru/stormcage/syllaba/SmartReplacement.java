package ru.stormcage.syllaba;

/** Formats only the text to commit when replacing a selection. */
public final class SmartReplacement {
    private SmartReplacement() {}

    public static String format(String before, String selected, String after, String spoken) {
        return format(before, selected, after, spoken, false);
    }

    // Kept Java 7 / API 15 compatible for the shared Legacy build.
    static String format(String before, String selected, String after, String spoken, boolean keepMarks) {
        before = before == null ? "" : before;
        selected = selected == null ? "" : selected;
        after = after == null ? "" : after;
        spoken = spoken == null ? "" : spoken;
        String value = keepMarks ? spoken : trim(spoken);
        if (value.isEmpty())
            return "";

        String original = trim(selected);
        int left = lastNonSpace(before), right = firstNonSpace(after);
        int prefixEnd = original.isEmpty() ? 0 : firstNonSpace(selected);
        boolean atSentenceStart = left < 0 || sentenceEnd(before.codePointAt(left))
            || lineBreak(before, left, before.length()) || lineBreak(selected, 0, prefixEnd);
        int initial = value.codePointAt(0);
        if (!atSentenceStart && !original.isEmpty()
            && Character.isLowerCase(original.codePointAt(0)) && Character.isUpperCase(initial)
            && lowercaseInSentence(initial)
            && ordinaryInitial(value)) {
            value = new StringBuilder().appendCodePoint(Character.toLowerCase(initial))
                .append(value.substring(Character.charCount(initial))).toString();
        }

        boolean followingText = right >= 0 && Character.isLetterOrDigit(after.codePointAt(right));
        boolean followingPunctuation = right >= 0 && punctuation(after.codePointAt(right));
        int end = value.offsetByCodePoints(value.length(), -1);
        int mark = value.codePointAt(end);
        int originalEnd = original.isEmpty() ? -1 : original.codePointBefore(original.length());
        // A selected sentence end belongs to the replacement. The following
        // word can start another sentence even on the same line.
        boolean ended = sentenceEnd(originalEnd) && !followingPunctuation;
        if (!keepMarks && sentenceEnd(mark) && !ended && (followingText || followingPunctuation)
            && !(mark == '.' && followingText && abbreviation(value)))
            value = trimEnd(value.substring(0, end));
        else if (!keepMarks && followingPunctuation && mark == after.codePointAt(right))
            value = trimEnd(value.substring(0, end));

        if (!keepMarks && ended && !value.isEmpty()
                && !punctuation(value.codePointBefore(value.length()))) {
            int from = original.length();
            while (from > 0 && sentenceEnd(original.codePointBefore(from)))
                from -= Character.charCount(original.codePointBefore(from));
            value += original.substring(from);
        }
        // A spoken command can be a single punctuation mark. Formatting
        // must never turn a nonempty replacement into a deletion.
        if (value.isEmpty()) value = trim(spoken);
        // Selection handles often capture a line break or indentation.
        // Never normalize these characters into one space or consume them.
        if (!original.isEmpty()) {
            String prefix = selected.substring(0, prefixEnd);
            String suffix = selected.substring(prefix.length() + original.length());
            if (!prefix.isEmpty() && (!" ".equals(prefix) || (!before.isEmpty()
                    && !space(before.codePointBefore(before.length())) && !punctuation(value.codePointAt(0)))))
                value = prefix + value;
            if (!suffix.isEmpty() && (!" ".equals(suffix) || (!after.isEmpty()
                    && !space(after.codePointAt(0)) && !punctuation(after.codePointAt(0)))))
                value += suffix;
        }
        return value;
    }

    // API 16 has no UnicodeScript. Only lower-case a known sentence
    // initial. Keep Latin names and ambiguous or unknown scripts intact.
    private static boolean lowercaseInSentence(int initial) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(initial);
        return block == Character.UnicodeBlock.CYRILLIC || block == Character.UnicodeBlock.GREEK
            || block == Character.UnicodeBlock.GREEK_EXTENDED || block == Character.UnicodeBlock.ARMENIAN;
    }

    private static String trim(String s) {
        int start = firstNonSpace(s);
        if (start < 0) return "";
        int end = lastNonSpace(s);
        return s.substring(start, end + Character.charCount(s.codePointAt(end)));
    }
    private static String trimEnd(String s) {
        int end = lastNonSpace(s);
        return end < 0 ? "" : s.substring(0, end + Character.charCount(s.codePointAt(end)));
    }
    static boolean abbreviation(String s) {
        int end = s.length() - 1, start = end;
        while (start > 0) {
            int c = s.codePointBefore(start);
            if (!Character.isLetter(c)) break;
            start -= Character.charCount(c);
        }
        String word = s.substring(start, end);
        if (word.equals("г") || word.equals("ул") || word.equals("им") || word.equals("стр")
                || word.equals("др") || word.equals("Dr") || word.equals("Mr") || word.equals("Mrs")
                || word.equals("Ms") || word.equals("Prof")) return true;
        if (word.length() < 2 || word.length() > 5) return false;
        for (int i = 0; i < word.length();) {
            int c = word.codePointAt(i);
            if (!Character.isUpperCase(c)) return false;
            i += Character.charCount(c);
        }
        return true;
    }
    private static boolean ordinaryInitial(String value) {
        int first = value.codePointAt(0), nextIndex = Character.charCount(first);
        if (nextIndex >= value.length() || !Character.isLowerCase(value.codePointAt(nextIndex)))
            return false;
        for (int i = nextIndex; i < value.length();) {
            int c = value.codePointAt(i);
            if (!Character.isLetter(c))
                break;
            if (Character.isUpperCase(c))
                return false;
            i += Character.charCount(c);
        }
        return true;
    }
    private static boolean space(int c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static boolean lineBreak(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c == '\n' || c == '\r' || c == 0x2028 || c == 0x2029) return true;
        }
        return false;
    }

    private static int firstNonSpace(String s) {
        for (int i = 0; i < s.length();) {
            int c = s.codePointAt(i);
            if (!space(c)) return i;
            i += Character.charCount(c);
        }
        return -1;
    }
    private static int lastNonSpace(String s) {
        for (int i = s.length(); i > 0;) {
            int c = s.codePointBefore(i);
            i -= Character.charCount(c);
            if (!space(c)) return i;
        }
        return -1;
    }
    private static boolean sentenceEnd(int c) {
        return c == '.' || c == '!' || c == '?' || c == '…' || c == '。' || c == '！' || c == '？';
    }
    private static boolean punctuation(int c) {
        return sentenceEnd(c) || c == ',' || c == ';' || c == ':' || c == '，' || c == '、';
    }
}
