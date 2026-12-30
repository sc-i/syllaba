package ru.stormcage.syllaba;

/** Classifies editor feedback without retaining a history of typed text. */
final class DraftCheck {
    static final int CONTEXT = 32;
    enum Result { MATCH, SHORTENED, CHANGED, REJECTED, STALE }
    /** After a successful write only. Never spend this budget before a write. */
    static int retryAfter(Result read, int attempt) {
        if (read == Result.MATCH || read == Result.REJECTED) return 0;
        switch (attempt) {
            case 0: return 48;
            case 1: return 96;
            case 2: return 176;
            default: return 0;
        }
    }
    static int readLength(String anchor, String sent) {
        // Even at the start of an empty field, ask for enough text to notice
        // that the cursor moved. A zero-length read always appears to match.
        return (anchor == null ? 0 : CONTEXT) + sent.length();
    }
    static Result compareLive(String anchor, String previous, String sent, CharSequence actual) {
        if (actual == null) return Result.STALE;
        Result result = compare(anchor, sent, actual);
        if (result != Result.CHANGED) return result;
        // A shorter revision can expose only a suffix of the previous draft.
        // A longer one may also expose text preceding the 32-character anchor.
        String old = (anchor == null ? "" : anchor) + previous;
        int limit = readLength(anchor, sent);
        if (old.length() > limit) old = old.substring(old.length() - limit);
        String read = actual.toString();
        if (read.equals(old) || (anchor != null && anchor.length() == CONTEXT
            && read.length() <= limit && read.endsWith(old))) return Result.STALE;
        return Result.CHANGED;
    }
    static int liveRetryAfter(Result read, int attempt) {
        // Unrelated text or an active selection ends live editing immediately.
        return read == Result.CHANGED ? 0 : retryAfter(read, attempt);
    }
    static Result compare(String anchor, String sent, CharSequence actual) {
        if (actual == null)
            return Result.CHANGED;
        String read = actual.toString();
        if (anchor == null)
            return sent.equals(read) ? Result.MATCH : Result.CHANGED;
        if (read.equals(anchor + sent))
            return Result.MATCH;
        // A length filter can keep the first few characters or reject all of them.
        // Never infer a range to delete from this classification.
        // Asking for the original length can expose earlier text if the field
        // shortened the draft. Check the suffix after the original anchor.
        int pos = anchor.isEmpty() ? 0 : read.lastIndexOf(anchor);
        if (pos >= 0) {
            String tail = read.substring(pos + anchor.length());
            if (tail.length() < sent.length() && sent.startsWith(tail))
                return Result.SHORTENED;
        }
        return Result.CHANGED;
    }
}
