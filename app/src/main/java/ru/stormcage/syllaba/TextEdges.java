package ru.stormcage.syllaba;

/** Boundary rules for a fresh insertion. Never returns edits to neighbouring text. */
final class TextEdges {
    private TextEdges() {}

    private static final String OPEN = "([{«“‘「『【（《〈";
    private static final String CLOSE = ")]}»”’」』】）》〉";
    private static final String END = ".!?…！？。";
    private static final String MARKS = END + ",:;，、；：";

    private static boolean space(int c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static boolean compact(int c) {
        // Do not guess spacing from the UI locale or the first language in a group.
        return Ideographs.contains(c) || c >= 0x3000 && c <= 0x30ff
            || c >= 0xff01 && c <= 0xff9f || c >= 0xe00 && c <= 0xeff
            || c >= 0x1000 && c <= 0x109f || c >= 0x1780 && c <= 0x17ff;
    }

    static boolean attaches(String text) {
        if (text.isEmpty()) return false;
        int c = text.codePointAt(0);
        return space(c) || (CLOSE + MARKS + "%-/\\_'").indexOf(c) >= 0 || compact(c)
            // Dalvik and modern ICU disagree on U+200B. A zero-width
            // break already separates the runs. Never add a visible gap.
            || c >= 0x200b && c <= 0x200d || c >= 0x1f3fb && c <= 0x1f3ff
            || c >= 0xe0020 && c <= 0xe007f || Character.getType(c) == Character.NON_SPACING_MARK
            || Character.getType(c) == Character.COMBINING_SPACING_MARK
            || Character.getType(c) == Character.ENCLOSING_MARK;
    }

    private static boolean gap(String left, String right) {
        if (left.isEmpty() || right.isEmpty() || attaches(right)) return false;
        int last = left.codePointBefore(left.length());
        if (space(last) || compact(last) || (OPEN + "@#/-\\_'").indexOf(last) >= 0 || last == 0x200d)
            return false;
        return Character.isLetterOrDigit(last) || (CLOSE + MARKS).indexOf(last) >= 0
            || Character.getType(last) == Character.NON_SPACING_MARK
            || Character.getType(last) == Character.COMBINING_SPACING_MARK
            || Character.getType(last) == Character.ENCLOSING_MARK
            || Character.getType(last) == Character.OTHER_SYMBOL || last >= 0x1f000 && last <= 0x1faff;
    }

    private static boolean sentenceStart(String left) {
        for (int i = left.length(); i > 0;) {
            int c = left.codePointBefore(i);
            i -= Character.charCount(c);
            if (c == '\n' || c == '\r' || c == 0x2028 || c == 0x2029) return true;
            if (space(c) || (OPEN + CLOSE).indexOf(c) >= 0) continue;
            if (c == '.' && SmartReplacement.abbreviation(left.substring(0,i + 1))) return false;
            if (c == '-' || c == '•' || c == '—')
                return left.substring(left.lastIndexOf('\n', i) + 1, i).trim().isEmpty();
            return END.indexOf(c) >= 0;
        }
        return true;
    }

    private static boolean address(String token) {
        if (token.indexOf('@') >= 0 || token.contains("://") || token.startsWith("www.")) return true;
        for (int i = 1; i + 1 < token.length(); i++)
            if (token.charAt(i) == '.' && Character.isLetterOrDigit(token.codePointBefore(i))
                    && Character.isLetterOrDigit(token.codePointAt(i + 1))) return true;
        return false;
    }

    private static String capitalized(String value) {
        int start = 0;
        while (start < value.length() && OPEN.indexOf(value.charAt(start)) >= 0) start++;
        if (start == value.length()) return value;
        int first = value.codePointAt(start);
        if (!Character.isLowerCase(first)) return value;
        int end = start + Character.charCount(first);
        while (end < value.length() && !space(value.charAt(end))) {
            if (Character.isUpperCase(value.codePointAt(end))) return value;
            end++;
        }
        if (address(value.substring(start,end))) return value;
        return value.substring(0,start) + new String(Character.toChars(Character.toUpperCase(first)))
            + value.substring(start + Character.charCount(first));
    }

    // Drop a model's trailing stop only before a visible continuation on the same line.
    // A question, an ellipsis, an explicit mark or an edited version is never inferred here.
    private static String continuation(String value, String after) {
        int end=value.length()-1;
        if (end<1 || value.charAt(end)!='.' || value.charAt(end-1)=='.'
            || SmartReplacement.abbreviation(value) || after.isEmpty()) return value;
        int at=0;
        while (at<after.length() && (after.charAt(at)==' ' || after.charAt(at)=='\t')) at++;
        if (at==after.length()) return value;
        int next=after.codePointAt(at);
        if (!Character.isLowerCase(next) && ".,:;!?…".indexOf(next)<0) return value;
        int begin=end;
        while (begin>0 && !space(value.charAt(begin-1))) begin--;
        return address(value.substring(begin,end)) ? value : value.substring(0,end);
    }

    private static boolean containsWord(String text) {
        for(int i=0;i<text.length();) {
            int c=text.codePointAt(i);
            if(Character.isLetterOrDigit(c)) return true;
            i+=Character.charCount(c);
        }
        return false;
    }

    static String insert(String before, String selected, String after, String words, boolean explicit,
                         boolean smart, boolean capital, boolean spaces, boolean trailing) {
        if (words.isEmpty()) return words;
        if (!selected.isEmpty()) {
            if (!smart) return words;
            String result = SmartReplacement.format(before, selected, after, words, explicit);
            // A punctuation-only selection is a boundary between words.
            if (containsWord(selected)
                    || result.isEmpty() || !Character.isLetterOrDigit(result.codePointAt(0))) return result;
            String sign=selected.trim();
            if (!explicit && sign.length()==1 && MARKS.contains(sign)
                    && Character.isLetterOrDigit(result.codePointBefore(result.length())))
                result+=sign;
            words = result;
        } else if (smart && !explicit) words=continuation(words,after);
        if (capital && sentenceStart(before)) words = capitalized(words);
        return spaced(before,after,words,spaces,trailing);
    }

    // Preview only the boundaries that already exist. An optional trailing
    // space for the next utterance belongs to the confirmed text.
    static String preview(String before,String after,String words,boolean literal,boolean spaces) {
        if(literal || !spaces || words.isEmpty()) return words;
        return spaced(before==null?"":before,after==null?"":after,words,true,false);
    }

    private static String spaced(String before,String after,String words,boolean spaces,boolean trailing) {
        boolean left = spaces && gap(before, words);
        boolean right = spaces && gap(words, after) || trailing && after.isEmpty() && gap(words, "a");
        return (left ? " " : "") + words + (right ? " " : "");
    }

    static boolean doubleSpace(String draft, int cursor) {
        if (cursor < 2 || cursor > draft.length() || draft.charAt(cursor - 1) != ' ') return false;
        if (cursor < draft.length() && (space(draft.codePointAt(cursor)) || attaches(draft.substring(cursor))))
            return false;
        int end = cursor - 1, start = end;
        while (start > 0 && !space(draft.charAt(start - 1))) start--;
        int last = draft.codePointBefore(end);
        return Character.isLetterOrDigit(last) && !compact(last) && !address(draft.substring(start,end));
    }

    // Applied only to fresh ASR text, before explicit commands and substitutions.
    // Keep decimals, initials, internal punctuation and complete addresses.
    static String withoutModelMarks(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length();) {
            if (space(text.charAt(i))) {
                out.append(text.charAt(i++));
                continue;
            }
            int start = i;
            while (i < text.length() && !space(text.charAt(i))) i++;
            String token = text.substring(start,i);
            int end = token.length();
            while (end > 0 && MARKS.indexOf(token.charAt(end - 1)) >= 0) end--;
            if (end == 0 || address(token) || token.endsWith(".") && SmartReplacement.abbreviation(token))
                out.append(token);
            else out.append(token,0,end);
        }
        return out.toString();
    }
}
