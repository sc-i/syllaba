package ru.stormcage.syllaba;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;

/** The native slider handles touch, keyboard and accessibility. Positions are milliseconds. */
final class HistoryWave extends SeekBar {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] peaks;
    private final float dp;
    private final int played, remaining, surface;

    HistoryWave(Context c,float[] peaks,int durationMs) {
        super(c);
        this.peaks=peaks.clone();
        dp=c.getResources().getDisplayMetrics().density;
        Appearance a=Appearance.current(c);
        played=a.accent;
        remaining=Appearance.mix(a.alternate,a.muted,75);
        surface=a.alternate;
        setBackground(null);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        int edge=Design.dp(c,9);
        setPadding(edge,0,edge,0);
        setMax(Math.max(1,durationMs));
        setKeyProgressIncrement(Math.max(1,Math.min(1000,durationMs/10)));
        setFocusable(true);
        setSaveEnabled(false);
        setContentDescription("Перемотка записи");
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    String time(int ms) {
        int seconds=ms/1000;
        String s=seconds/60+(seconds%60<10 ? ":0" : ":")+seconds%60;
        return getMax()<10000 ? s+","+(ms/100)%10 : s;
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        String position=time(getProgress())+" из "+time(getMax());
        if(Build.VERSION.SDK_INT>=30) info.setStateDescription(position);
        else info.setContentDescription(getContentDescription()+", "+position);
    }

    @Override protected void onDraw(Canvas canvas) {
        float width=getWidth()-getPaddingLeft()-getPaddingRight(), mid=getHeight()/2f;
        if(width<=0 || mid<10*dp) return;
        if(isFocused()){
            paint.setColor(played);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f*dp);
            canvas.drawRoundRect(dp,dp,getWidth()-dp,getHeight()-dp,12*dp,12*dp,paint);
            paint.setStyle(Paint.Style.FILL);
        }
        float cursor=getPaddingLeft()+width*getProgress()/getMax();
        int bars=Math.min(peaks.length,Math.max(1,(int)(width/(4*dp))));
        for(int i=0;i<bars;i++){
            // Preserve narrow peaks when several time buckets share one bar.
            float peak=0;
            for(int j=i*peaks.length/bars;j<(i+1)*peaks.length/bars;j++)
                peak=Math.max(peak,peaks[j]);
            float x=getPaddingLeft()+width*(i+.5f)/bars;
            float half=Math.max(.4f*dp,(mid-11*dp)*peak);
            paint.setColor(x<cursor ? played : remaining);
            paint.setStrokeWidth(2.4f*dp);
            canvas.drawLine(x,mid-half,x,mid+half,paint);
        }
        paint.setColor(surface);
        paint.setStrokeWidth(6*dp);
        canvas.drawLine(cursor,7*dp,cursor,getHeight()-7*dp,paint);
        paint.setColor(played);
        paint.setStrokeWidth((isPressed()?3.5f:2.5f)*dp);
        canvas.drawLine(cursor,7*dp,cursor,getHeight()-7*dp,paint);
        canvas.drawCircle(cursor,7*dp,3*dp,paint);
    }
}
