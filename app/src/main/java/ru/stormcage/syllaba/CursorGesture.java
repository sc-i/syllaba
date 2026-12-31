package ru.stormcage.syllaba;

import android.view.*;
import android.widget.TextView;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Incremental horizontal steps. A drag cannot also type a space. */
final class CursorGesture implements View.OnTouchListener {
    private float origin, top;
    private boolean moving, cancelled, repeated, held, terminal;
    private BooleanSupplier canRecord;
    private Consumer<String> record;
    private final TextView key;
    private final Runnable repeat=this::repeatSpace;
    private final Runnable arm=this::startHold;
    void onHold(BooleanSupplier allowed,Consumer<String> record) {
        this.canRecord=allowed;
        this.record=record;
    }
    void terminal(boolean raw) {
        if (terminal==raw) return;
        reset();
        terminal=raw;
        key.setClickable(!raw);
        key.setText(label());
    }
    private CharSequence spaceLabel="пробел";
    void spaceLabel(CharSequence label) {
        spaceLabel=label;
        if(!terminal && !moving && !held) key.setText(label);
    }
    private CharSequence label() {return terminal?"‹  Курсор  ›":spaceLabel;}
    boolean held() {return held;}
    private void startHold() {
        if (held || moving || cancelled || terminal || !key.isPressed() || !key.isShown()
                || canRecord==null || !canRecord.getAsBoolean()) return;
        held=true;
        if (key.getParent()!=null) key.getParent().requestDisallowInterceptTouchEvent(true);
        key.setText("Отпустите");
        record.accept("holdStart");
    }
    private void repeatSpace() {
        if (moving || cancelled || !key.isPressed() || !key.isShown()) return;
        repeated=true;
        key.performClick();
        if (!cancelled) key.postDelayed(repeat,EraseGesture.REPEAT);
    }
    void reset() {
        key.removeCallbacks(repeat);
        key.removeCallbacks(arm);
        cancelled=true;
        key.setPressed(false);
        if (moving || held) key.setText(label());
        moving=held=false;
    }
    private final int slop, pitch;
    private int steps;
    private final IntConsumer move;
    CursorGesture(TextView key, IntConsumer move) {
        this.key=key;
        this.move = move;
        slop = ViewConfiguration.get(key.getContext()).getScaledTouchSlop();
        pitch = Design.dp(key.getContext(), 11);
        key.setOnTouchListener(this);
        key.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo node) {
                super.onInitializeAccessibilityNodeInfo(host,node);
                node.setScrollable(true);
                node.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,"Курсор влево"));
                node.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,"Курсор вправо"));
            }
            @Override public boolean performAccessibilityAction(View host, int action, android.os.Bundle args) {
                if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ||
                    action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                    move.accept(action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ? -1 : 1);
                    return true;
                }
                return super.performAccessibilityAction(host,action,args);
            }
        });
    }
    @Override public boolean onTouch(View v, MotionEvent e) {
        TextView key = (TextView)v;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                reset();
                origin = e.getRawX();
                top = e.getRawY();
                steps = 0;
                moving = cancelled = repeated = false;
                key.setPressed(true);
                int mode=Prefs.get(v.getContext()).getInt("spaceHold",0);
                if (!terminal && mode==2 && canRecord!=null && canRecord.getAsBoolean())
                    key.postDelayed(arm,PanelSettingsActivity.holdMs(v.getContext()));
                else if (!terminal && mode==1)
                    key.postDelayed(repeat,EraseGesture.DELAY);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                boolean abort=held;
                reset();
                if (abort) record.accept("holdCancel");
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                if (cancelled) return true;
                if (held) {
                    if (e.getActionMasked()==MotionEvent.ACTION_UP) {
                        reset();
                        record.accept("holdEnd");
                    }
                    return true;
                }
                float dx = e.getRawX() - origin;
                if (!moving && Math.abs(e.getRawY() - top) > slop * 2 && Math.abs(dx) <= slop) {
                    reset();
                    return true;
                }
                if (!moving && Math.abs(dx) > slop) {
                    if (repeated) {reset();return true;}
                    key.removeCallbacks(repeat);
                    key.removeCallbacks(arm);
                    moving = true;
                    key.setText("‹  Курсор  ›");
                    if (key.getParent()!=null) key.getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (moving) {
                    int target = Math.round(dx / pitch);
                    if (target != steps) {
                        move.accept(target - steps);
                        SessionFeedback.haptic(v,"drag");
                    }
                    steps = target;
                }
                if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                    boolean click=!terminal && !moving && !repeated;
                    reset();
                    if (click) key.performClick();
                }
                return true;
            default: return true;
        }
    }
}
