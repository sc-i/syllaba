package ru.stormcage.syllaba;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** A finger owns one tap, hold, cancel or lock. Capture one axis after crossing the threshold. */
final class MicTouch implements View.OnTouchListener {
    private final View key;
    private final BooleanSupplier canStart;
    private final Runnable begin, finish, abort;
    private boolean down, held, swallow, horizontal;
    private final int slop;
    private final float density;
    private float downX, downY;
    private boolean cancelArmed;
    private Consumer<Boolean> cancelHint;
    private Runnable lock;
    private final Runnable arm = this::arm;

    MicTouch(View key, BooleanSupplier canStart, Runnable begin, Runnable finish, Runnable abort) {
        this.key = key;
        this.canStart = canStart;
        this.begin = begin;
        this.finish = finish;
        this.abort = abort;
        slop = ViewConfiguration.get(key.getContext()).getScaledTouchSlop();
        density = key.getResources().getDisplayMetrics().density;
        key.setOnTouchListener(this);
    }

    static String hint(View view) {
        return (view.getLayoutDirection()==View.LAYOUT_DIRECTION_RTL ? "Вправо" : "Влево")
            + " — отмена · вверх — фиксация";
    }
    MicTouch onLock(Runnable handler) { lock=handler; return this; }
    void onCancelHint(Consumer<Boolean> hint) {
        if (cancelHint == hint) return;
        setCancelArmed(false);
        cancelHint = hint;
    }

    private void setCancelArmed(boolean armed) {
        if (cancelArmed == armed) return;
        cancelArmed = armed;
        if (cancelHint != null) cancelHint.accept(armed);
    }

    private void arm() {
        if (down && !held && key.isShown() && canStart.getAsBoolean()) {
            held = true;
            if (key.getParent()!=null) key.getParent().requestDisallowInterceptTouchEvent(true);
            begin.run();
        }
    }

    boolean held() { return held; }

    void reset() {
        key.removeCallbacks(arm);
        swallow = down;
        down = held = horizontal = false;
        downX = downY = 0;
        key.setPressed(false);
        setCancelArmed(false);
    }

    @Override public boolean onTouch(View view, MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            reset();
            swallow=false;
            if (!canStart.getAsBoolean()) return false;
            down = true;
            // Screen coordinates stay stable if recording changes the key's layout.
            downX = e.getRawX();
            downY = e.getRawY();
            key.setPressed(true);
            key.postDelayed(arm, PanelSettingsActivity.holdMs(key.getContext()));
            return true;
        }
        if (!down) return swallow;
        if ((action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) && held) {
            float dx = downX - e.getRawX();
            float toward = key.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -dx : dx;
            float up = downY - e.getRawY();
            if (!horizontal && lock!=null && up>=64*density && up>1.25f*Math.abs(dx)) {
                reset();
                lock.run();
                return true;
            }
            if (cancelHint!=null) {
                if (toward>=64*density && toward>1.25f*Math.abs(up)) horizontal=true;
                setCancelArmed(horizontal && toward>=(cancelArmed?44:64)*density);
            }
        }
        if (action == MotionEvent.ACTION_MOVE && !held
            && (e.getX() < -slop || e.getY() < -slop || e.getX() >= view.getWidth() + slop
                || e.getY() >= view.getHeight() + slop)) {
            reset();
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
            || action == MotionEvent.ACTION_POINTER_DOWN) {
            boolean recording = held;
            boolean cancelled = cancelArmed;
            reset();
            if (recording) {
                if (action == MotionEvent.ACTION_UP && !cancelled) finish.run();
                else abort.run();
            } else if (action == MotionEvent.ACTION_UP && canStart.getAsBoolean()) {
                key.performClick();
            }
        }
        return true;
    }
}
