package ru.stormcage.syllaba;

import android.content.Context;
import java.util.function.Consumer;

/** One recording for a local selection. No host editor, commit or recovery path. */
final class ReviewRetake implements Engine.Listener {
    private final String original;
    private final int anchor, cursor;
    final int start, end;
    private final Engine.Listener meter;
    private final Consumer<ReviewRetake> update;
    private boolean closed;
    String partial = "", checked, failure;
    int stable;

    ReviewRetake(String draft, ReviewCaret.Range range, Engine.Listener meter, Consumer<ReviewRetake> update) {
        original = draft;
        anchor = range.anchor;
        cursor = range.cursor;
        start = range.start(-1);
        end = range.end(-1);
        this.meter = meter;
        this.update = update;
    }

    boolean matches(String draft, ReviewCaret.Range range) {
        return start >= 0 && end <= original.length() && original.equals(draft)
            && anchor == range.anchor && cursor == range.cursor
            && ReviewCaret.floor(original,start) == start && ReviewCaret.floor(original,end) == end;
    }

    String replacement(Context context, boolean personal) {
        if (checked == null || checked.trim().isEmpty()) return null;
        FinalText.Versions words = FinalText.versions(context,partial,checked,personal);
        if (words.choice != null || words.rendered.trim().isEmpty()) return null;
        String insert = FinalText.insert(context, original.substring(0,start), original.substring(start,end),
            original.substring(end), words.rendered, words.explicit);
        return insert.trim().isEmpty() ? null : insert;
    }

    void cancel() { closed = true; }
    @Override public void state(String value) { if (!closed) meter.state(value); }
    @Override public void level(float normalized,long elapsedMs) { if (!closed) meter.level(normalized,elapsedMs); }
    @Override public void silence(float value) { if (!closed) meter.silence(value); }
    @Override public void progress(long decoded,long total) { if (!closed) meter.progress(decoded,total); }
    @Override public void hint(String note) { if (!closed) meter.hint(note); }
    @Override public void text(String text,int stable) {
        if (closed) return;
        partial = text;
        this.stable = stable;
        update.accept(this);
    }
    @Override public void result(String text) {
        if (closed) return;
        closed = true;
        checked = text;
        update.accept(this);
    }
    // Engine.Listener.unverified also ends here. A partial can never replace the selection.
    @Override public void error(int code,String message) {
        if (closed) return;
        closed = true;
        failure = message;
        update.accept(this);
    }
}
