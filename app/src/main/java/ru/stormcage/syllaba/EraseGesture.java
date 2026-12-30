package ru.stormcage.syllaba;

import android.icu.text.BreakIterator;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.InputConnection;
import java.util.function.IntConsumer;

/** Delay edits while the finger selects a range. A negative count denotes words. */
final class EraseGesture implements View.OnTouchListener {
    static final int DELAY = 420, REPEAT = 75;
    private final View key;
    private final int slop, pitch;
    private final IntConsumer preview, commit;
    private final Runnable repeat = this::tick;
    private boolean down, swiping;
    private float x,y;
    private int count,repeats,mode;
    EraseGesture(View key, IntConsumer preview, IntConsumer commit) {
        this.key=key;
        this.preview=preview;
        this.commit=commit;
        slop=ViewConfiguration.get(key.getContext()).getScaledTouchSlop();
        pitch=Design.dp(key.getContext(),18);
        key.setOnTouchListener(this);
    }

    static int start(String text, int end, int amount) {
        int offset=Math.max(0,Math.min(end,text.length()));
        if (amount==0 || offset==0) return offset;
        BreakIterator it=amount<0?BreakIterator.getWordInstance():BreakIterator.getCharacterInstance();
        it.setText(text);
        int left=Math.min(48,Math.abs(amount));
        while (offset>0 && left-->0) {
            if (amount<0) {
                while (offset>0 && Character.isWhitespace(text.codePointBefore(offset)))
                    offset-=Character.charCount(text.codePointBefore(offset));
                if (offset==0) break;
            }
            offset=Math.max(0,it.preceding(offset));
            // Older ICU builds may split a family emoji at a joiner.
            while (offset>0 && (text.codePointBefore(offset)==0x200d || text.codePointAt(offset)==0x200d))
                offset=Math.max(0,it.preceding(offset));
        }
        return offset;
    }

    static boolean delete(InputConnection ic, int amount) {
        if (ic==null || amount==0) return false;
        CharSequence selection=ic.getSelectedText(0);
        if (selection!=null && selection.length()>0) return ic.commitText("",1);
        CharSequence before=ic.getTextBeforeCursor(512,0);
        if (before==null || before.length()==0) return false;
        int offset=start(before.toString(),before.length(),amount);
        // Do not guess whether the first visible word is a complete one.
        if (offset==0 && before.length()>=512) return false;
        return ic.deleteSurroundingText(before.length()-offset,0);
    }

    static int interval(int repeats, boolean accelerate) {
        return accelerate ? Math.max(40,REPEAT-5*(repeats/4)) : REPEAT;
    }

    private void tick() {
        if (!down || swiping || !key.isPressed() || !key.isShown()) return;
        repeats++;
        if (repeats==1) SessionFeedback.haptic(key,"backspace");
        key.performClick();
        if (down) key.postDelayed(repeat,interval(repeats,Prefs.option(key.getContext(),"fastErase",false)));
    }
    void reset() {
        key.removeCallbacks(repeat);
        key.setPressed(false);
        if (swiping) preview.accept(0);
        swiping=down=false;
        count=repeats=0;
    }
    @Override public boolean onTouch(View v,MotionEvent event) {
        int action=event.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            reset();
            down=true;
            x=event.getRawX();
            y=event.getRawY();
            mode=Prefs.get(key.getContext()).getInt("eraseSwipe",0);
            key.setPressed(true);
            key.postDelayed(repeat,DELAY);
            return true;
        }
        if (!down) return true;
        if (action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_POINTER_DOWN) {
            reset();
            return true;
        }
        if (action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_UP) {
            float dx=x-event.getRawX();
            if (v.getLayoutDirection()==View.LAYOUT_DIRECTION_RTL) dx=-dx;
            float dy=Math.abs(y-event.getRawY());
            if (dy>slop*3 && (swiping || dy>Math.abs(dx)) || !swiping && dx < -2*slop) {
                reset();
                return true;
            }
            if (!swiping && dx>slop) {
                if (repeats>0 || mode==2) { reset(); return true; }
                swiping=true;
                key.removeCallbacks(repeat);
                if (key.getParent()!=null) key.getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (swiping) {
                int n=(mode==1?-1:1)*Math.max(0,Math.min(48,Math.round(dx/pitch)));
                if (n!=count) {
                    count=n;
                    preview.accept(n);
                    SessionFeedback.haptic(v,"drag");
                }
            }
            if (action==MotionEvent.ACTION_UP) {
                int n=count;
                boolean click=!swiping && repeats==0;
                reset();
                if (click) { SessionFeedback.haptic(key,"backspace"); key.performClick(); }
                else if (n!=0) commit.accept(n);
            }
        }
        return true;
    }
}
