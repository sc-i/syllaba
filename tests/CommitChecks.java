package ru.stormcage.syllaba;

/** Delayed feedback from a browser editor, compared with a real edit or field limit. */
public final class CommitChecks {
    private static int checks;
    private static void check(DraftCheck.Result expected, int elapsed, String... snapshots) {
        verify("Я вижу ", null, "старый", expected, elapsed, snapshots);
    }

    private static void verify(String anchor, String previous, String sent,
                               DraftCheck.Result expected, int elapsed, String... snapshots) {
        checks++;
        int time = 0;
        for (int i = 0; i < snapshots.length; i++) {
            DraftCheck.Result result = previous == null ? DraftCheck.compare(anchor, sent, snapshots[i])
                : DraftCheck.compareLive(anchor, previous, sent, snapshots[i]);
            int delay = previous == null ? DraftCheck.retryAfter(result, i)
                : DraftCheck.liveRetryAfter(result, i);
            if (delay == 0) {
                if (expected != result || elapsed != time || i != snapshots.length - 1)
                    throw new AssertionError("Check " + checks + " ended with " + result + " at " + time);
                return;
            }
            time += delay;
        }
        throw new AssertionError("Check " + checks + " did not finish verification");
    }

    public static void main(String[] args) {
        String old = "Я вижу новый", text = "Я вижу старый", shortText = "Я вижу ста";
        check(DraftCheck.Result.MATCH, 0, text);
        check(DraftCheck.Result.MATCH, 48, old, text);
        check(DraftCheck.Result.MATCH, 144, null, old, text);
        check(DraftCheck.Result.MATCH, 320, old, old, old, text);
        check(DraftCheck.Result.CHANGED, 320, old, old, old, old);
        check(DraftCheck.Result.SHORTENED, 320, shortText, shortText, shortText, shortText);

        String before = "Я вижу ";
        verify(before, "", "старый", DraftCheck.Result.MATCH, 0, text);
        verify(before, "", "старый", DraftCheck.Result.MATCH, 48, before, text);
        verify("", "", "слово", DraftCheck.Result.MATCH, 144, "", null, "слово");
        verify(before, "новый", "старый", DraftCheck.Result.MATCH, 320, old, null, shortText, text);
        verify(before, "ста", "старый", DraftCheck.Result.MATCH, 48, shortText, text);
        verify(before, "старый", "", DraftCheck.Result.MATCH, 48, text, before);
        verify(before, "новый", "старый", DraftCheck.Result.STALE, 320, old, old, old, old);
        verify(before, "", "старый", DraftCheck.Result.SHORTENED, 320,
            shortText, shortText, shortText, shortText);
        verify(before, "", "старый", DraftCheck.Result.CHANGED, 0, "Другое поле");
        verify(before, "новый", "старый", DraftCheck.Result.CHANGED, 48, old, "Я вижу другой");
        verify(null, "", "текст", DraftCheck.Result.CHANGED, 0, "правка");
        verify(null, "", "текст", DraftCheck.Result.MATCH, 48, null, "текст");

        // A 32-character anchor can have more text before it. Revisions in
        // either direction change how much the editor returns on a stale read.
        String anchor = "0123456789abcdef0123456789abcdef";
        verify(anchor, "был", "стал", DraftCheck.Result.MATCH, 48, "!" + anchor + "был", anchor + "стал");
        verify(anchor, "было", "нет", DraftCheck.Result.MATCH, 48,
            anchor.substring(1) + "было", anchor + "нет");
        verify("", "", "слово", DraftCheck.Result.STALE, 320, null, null, null, null);
        if (DraftCheck.liveRetryAfter(DraftCheck.Result.REJECTED, 0) != 0
            || DraftCheck.retryAfter(DraftCheck.Result.REJECTED, 0) != 0)
            throw new AssertionError("Explicit rejection must be final");
        if (DraftCheck.readLength("", "") == 0
            || DraftCheck.compare("", "", "сдвиг") != DraftCheck.Result.CHANGED
            || DraftCheck.compare(before, "старый", old) != DraftCheck.Result.CHANGED)
            throw new AssertionError("Pre-write checks must not accept stale snapshots");
        System.out.println("PASS: " + checks + " commit/preview feedback sequences and guard checks");
    }
}
