package ru.stormcage.syllaba;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/** Fixed-size rail. Only this view repaints while the speech engine is quiet. */
final class SpeechProgressView extends View {
    static final String QUIET_HINT="Автостоп · можно продолжать";
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ProgressTimeline timeline=new ProgressTimeline();
    private int color, quietColor;

    SpeechProgressView(Context context,int accent) {
        super(context);
        tint(accent);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void tint(int accent) {
        color=accent;
        quietColor=Appearance.current(getContext()).metal;
        invalidate();
    }
    void reset() {
        if (!timeline.visible()) return;
        timeline.clear();
        invalidate();
    }
    boolean counting() { return timeline.counting(); }
    boolean quiet(int timeout,float elapsed) {
        boolean before=timeline.counting();
        timeline.quiet(timeout,elapsed,SystemClock.uptimeMillis(),isShown() && PanelSettingsActivity.motion(getContext()));
        if (before || timeline.visible()) invalidate();
        return timeline.counting();
    }
    void beginPass() {
        if (timeline.visible() && !timeline.counting()) return;
        timeline.beginPass();
        invalidate();
    }
    void progress(float fraction) {
        if (!Float.isFinite(fraction) || fraction<0) {
            // Unknown work has no numeric position. Never animate a guessed one.
            if (!timeline.waiting()) { timeline.clear(); beginPass(); }
            return;
        }
        timeline.checked(fraction,SystemClock.uptimeMillis(),isShown() && PanelSettingsActivity.motion(getContext()));
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        if (!timeline.visible()) return;
        long now=SystemClock.uptimeMillis();
        float w=getWidth(), h=getHeight(), r=h/2f;
        int tone=timeline.counting()?quietColor:color;
        brush.setColor(tone);
        brush.setAlpha(40);
        canvas.drawRoundRect(0,0,w,h,r,r,brush);
        if (timeline.waiting()) {
            brush.setColor(tone);
            brush.setStrokeWidth(Math.max(1f, h*.44f));
            for (float x=0, step=Math.max(2f,h*2); x+h<w; x+=step)
                canvas.drawLine(x,h,x+h,0,brush);
            return;
        }
        float fill=w*timeline.at(now);
        brush.setColor(tone);
        if (fill>0) {
            float x=getLayoutDirection()==LAYOUT_DIRECTION_RTL?w-fill:0;
            canvas.drawRoundRect(x,0,x+fill,h,r,r,brush);
        }
        // ~30 Hz, no per-frame callbacks after a pause or the last update.
        if (timeline.moving(now) && isShown() && getWindowVisibility()==VISIBLE)
            postInvalidateDelayed(25);
    }
}
