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
    private int color;

    SpeechProgressView(Context context,int accent) {
        super(context);
        color=accent;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void tint(int accent) { color=accent; invalidate(); }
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
    void progress(float fraction) {
        timeline.checked(fraction,SystemClock.uptimeMillis(),isShown() && PanelSettingsActivity.motion(getContext()));
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        if (!timeline.visible()) return;
        long now=SystemClock.uptimeMillis();
        float w=getWidth(), h=getHeight(), r=h/2f;
        brush.setColor(color);
        brush.setAlpha(40);
        canvas.drawRoundRect(0,0,w,h,r,r,brush);
        float fill=w*timeline.at(now);
        brush.setColor(color);
        if (fill>0) {
            float x=getLayoutDirection()==LAYOUT_DIRECTION_RTL?w-fill:0;
            canvas.drawRoundRect(x,0,x+fill,h,r,r,brush);
        }
        // ~30 Hz, no per-frame callbacks after a pause or the last update.
        if (timeline.moving(now) && isShown() && getWindowVisibility()==VISIBLE)
            postInvalidateDelayed(25);
    }
}
