package ru.stormcage.syllaba;

/** Suggest a single literal edit. Never stores either the draft or its correction. */
final class CorrectionPair {
    private CorrectionPair() {}

    static String[] from(String before, String after) {
        if (before == null || after == null || before.equals(after)) return null;
        int left = 0, end = before.length(), changedEnd = after.length();
        while (left < end && left < changedEnd && before.codePointAt(left) == after.codePointAt(left))
            left += Character.charCount(before.codePointAt(left));
        while (end > left && changedEnd > left && before.codePointBefore(end) == after.codePointBefore(changedEnd)) {
            int width = Character.charCount(before.codePointBefore(end));
            end -= width;
            changedEnd -= width;
        }
        // Grow both spans along their common edges, e.g. «кит» → «кот», «кот» → «коты».
        while (inside(before,left) || inside(after,left))
            left -= Character.charCount(before.codePointBefore(left));
        while (inside(before,end) || inside(after,changedEnd)) {
            int width = Character.charCount(before.codePointAt(end));
            end += width;
            changedEnd += width;
        }
        String old = before.substring(left,end).trim(), replacement = after.substring(left,changedEnd).trim();
        if (old.isEmpty() || old.length() > 64 || replacement.isEmpty() || replacement.length() > 96
                || !old.codePoints().anyMatch(Character::isLetterOrDigit)
                || !replacement.codePoints().anyMatch(Character::isLetterOrDigit)) return null;
        // Skip protected addresses, partial matches, and edits that would also alter other words.
        return after.equals(TermRules.apply(before, new String[]{old}, new String[]{replacement}))
            ? new String[]{old,replacement} : null;
    }

    private static boolean inside(String s, int i) {
        return i > 0 && i < s.length() && TermRules.word(s.codePointBefore(i)) && TermRules.word(s.codePointAt(i));
    }
}
