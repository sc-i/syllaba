package ru.stormcage.syllaba;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.icu.text.BreakIterator;
import android.os.Build;
import android.text.Layout;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.method.ScrollingMovementMethod;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.UnderlineSpan;
import android.view.animation.DecelerateInterpolator;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import java.util.Locale;

/** Read-only streaming transcript with a stable prefix and a mutable recognition tail. */
public class LiveTranscriptView extends TextView {
    static final int REVEAL_PERCENT = 94;
    private String previous = "";
    private int previousStable;
    private boolean wasStreaming;
    private long revisionAt;
    private final BreakIterator chars = BreakIterator.getCharacterInstance(Locale.getDefault());
    private final BreakIterator oldChars = BreakIterator.getCharacterInstance(Locale.getDefault());
    private final Fade fade = new Fade();
    private final ValueAnimator reveal = ValueAnimator.ofFloat(0f, 1f);
    private final TailUnderline underline = new TailUnderline();
    private ForegroundColorSpan tailColor;

    private boolean scrollPending, followEnd, caretPending;
    private int scrollAnchor;
    // A normal post can run before the first measurement or after a stale
    // layout. Settle once per frame, after wrapping for the actual width.
    private final ViewTreeObserver.OnPreDrawListener restoreScroll = () -> {
        boolean caret = caretPending;
        cancelScroll();
        if (getScrollY() != scrollAnchor) return true; // manual scroll wins
        if (caret && revealCaret()) return true;
        int bottom = maxScroll();
        scrollTo(0, followEnd ? bottom : Math.min(scrollAnchor, bottom));
        return true;
    };

    private void scheduleScroll(int anchor) {
        scrollAnchor = anchor;
        if (scrollPending) return;
        scrollPending = true;
        getViewTreeObserver().addOnPreDrawListener(restoreScroll);
    }

    protected final void requestCaretReveal() {
        caretPending = true;
        scheduleScroll(getScrollY());
        invalidate();
    }

    protected boolean revealCaret() { return false; }

    private void cancelScroll() {
        if (scrollPending) getViewTreeObserver().removeOnPreDrawListener(restoreScroll);
        scrollPending = caretPending = false;
    }

    public LiveTranscriptView(Context context) {
        super(context);
        updatePalette();
        setTextSize(17);
        setLineSpacing(0, 1.08f);
        setIncludeFontPadding(false);
        // Keep earlier lines in place when the recognizer changes the last word.
        setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        setHorizontallyScrolling(false);
        setVerticalScrollBarEnabled(false);
        setMovementMethod(ScrollingMovementMethod.getInstance());
        // Use TextView's mutable buffer for incremental updates, without a key listener or input focus.
        setText("", BufferType.EDITABLE);
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setTextIsSelectable(false);
        reveal.setDuration(180);
        reveal.setInterpolator(new DecelerateInterpolator());
        reveal.addUpdateListener(a -> {
            fade.alpha = Fade.INITIAL + (1f - Fade.INITIAL) * a.getAnimatedFraction();
            invalidate();
        });
    }

    void updatePalette() {
        setTextColor(Design.text(getContext()));
        setHintTextColor(Design.muted(getContext()));
        int color = Design.accent(getContext());
        if (tailColor != null && tailColor.getForegroundColor() == color) return;
        ForegroundColorSpan next = new ForegroundColorSpan(color);
        if (tailColor != null && getText() instanceof Editable editable) {
            int start = editable.getSpanStart(tailColor), end = editable.getSpanEnd(tailColor);
            if (start >= 0 && end > start) {
                editable.removeSpan(tailColor);
                editable.setSpan(next,start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        tailColor = next;
    }

    @Override protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        updatePalette();
    }

    public void hintText(String hint) {
        String next = hint == null ? "" : hint;
        if (!TextUtils.equals(next, getHint())) setHint(next);
    }

    /** stable is a UTF-16 offset in text, rounded down to a whole grapheme. */
    public void render(String text, int stable, boolean streaming) {
        String next = text == null ? "" : text;
        int offset = streaming ? Math.max(0, Math.min(stable, next.length())) : next.length();
        if (wasStreaming == streaming && offset == previousStable && next.equals(previous)) return;

        int oldScroll = getScrollY();
        if (!scrollPending || oldScroll != scrollAnchor) {
            followEnd = oldScroll >= maxScroll() - Math.round(8 * getResources().getDisplayMetrics().density);
        }
        reveal.cancel();
        fade.alpha = 1f;
        boolean appended=next.startsWith(previous);
        if (wasStreaming && streaming && !appended && !previous.isEmpty() && !next.isEmpty()
                && isAttachedToWindow() && Prefs.option(getContext(),"hapticRevision",false)) {
            long now=android.os.SystemClock.uptimeMillis();
            if (now-revisionAt>=650) {
                revisionAt=now;
                SessionFeedback.haptic(this,"revision");
            }
        }
        previousStable = offset;
        wasStreaming = streaming;
        if (!(getText() instanceof Editable)) setText(previous,BufferType.EDITABLE);
        Editable display = getEditableText();
        display.removeSpan(tailColor);
        display.removeSpan(underline);
        display.removeSpan(fade);
        if (next.isEmpty()) {
            previous = "";
            chars.setText("");
            oldChars.setText("");
            display.clear();
            resetScroll();
            return;
        }

        chars.setText(next);
        if (!previous.equals(next)) replaceChange(display,next);
        boolean animate = false;
        if (streaming && offset < next.length()) {
            int stableEnd = boundary(chars, offset);
            display.setSpan(tailColor, stableEnd, next.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            display.setSpan(underline, stableEnd, next.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (appended && PanelSettingsActivity.motion(getContext()) && isAttachedToWindow()) {
                // Corrections recolour in place. Animate only wholly new graphemes.
                int start = Math.max(stableEnd, Math.max(previous.length(), next.length() - 96));
                if (!chars.isBoundary(start)) start=chars.following(start);
                if (start < next.length()) {
                    animate = true;
                    fade.alpha = Fade.INITIAL;
                    display.setSpan(fade, start, next.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        previous = next;
        if (animate) reveal.start();
        scheduleScroll(oldScroll);
    }

    private void replaceChange(Editable display,String next) {
        int start=0, end=previous.length(), limit=next.length();
        while (start<end && start<limit && previous.charAt(start)==next.charAt(start)) start++;
        while (end>start && limit>start && previous.charAt(end-1)==next.charAt(limit-1)) {
            end--;
            limit--;
        }
        oldChars.setText(previous);
        // Align both boundaries, including a joiner or diacritic appended to the last glyph.
        while (start>0 && (!chars.isBoundary(start) || !oldChars.isBoundary(start))) start--;
        while (end<previous.length() && (!oldChars.isBoundary(end) || !chars.isBoundary(limit))) {
            end++;
            limit++;
        }
        display.replace(start,end,next,start,limit);
        oldChars.setText("");
    }

    public void resetScroll() {
        cancelScroll();
        scrollTo(0, 0);
    }

    private int maxScroll() {
        Layout layout = getLayout();
        return layout == null ? 0 : Math.max(0, layout.getHeight() - (getHeight() - getCompoundPaddingTop() - getCompoundPaddingBottom()));
    }

    private static int boundary(BreakIterator iterator, int offset) {
        if (iterator.isBoundary(offset)) return offset;
        int preceding = iterator.preceding(offset);
        return preceding == BreakIterator.DONE ? 0 : preceding;
    }

    @Override protected void onDetachedFromWindow() {
        reveal.cancel();
        fade.alpha = 1f;
        cancelScroll();
        super.onDetachedFromWindow();
    }

    private static final class TailUnderline extends UnderlineSpan {
        @Override public void updateDrawState(TextPaint paint) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                paint.underlineColor = (paint.getColor() & 0x00ffffff) | 0x60000000;
                paint.underlineThickness = Math.max(1f, paint.density * .8f);
            } else {
                super.updateDrawState(paint);
            }
        }
    }

    private static final class Fade extends CharacterStyle {
        static final float INITIAL = REVEAL_PERCENT / 100f;
        float alpha = 1f;
        @Override public void updateDrawState(TextPaint paint) {
            paint.setAlpha(Math.round(paint.getAlpha() * alpha));
        }
    }
}
