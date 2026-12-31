package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.shape;

import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;

/** Restore focus by action across rebuilds, independent of optional settings. */
abstract class SettingsPage extends Page {
    private String restoreFocus;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state!=null) restoreFocus=state.getString("settingsFocus");
    }
    private String focusKey() {
        View target=body.findFocus();
        return target!=null && target.getTag() instanceof String key && key.startsWith("settings/")
            ? key : null;
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        String key=focusKey();
        if (key!=null) out.putString("settingsFocus",key);
    }
    final void rebuild(Runnable populate) {
        // Summaries, installed keyboards and the permission row can change on
        // return. Restore the actual action, never an old child index.
        String key=restoreFocus!=null ? restoreFocus : focusKey();
        restoreFocus=null;
        body.removeAllViews();
        populate.run();
        if (key==null || body.isInTouchMode()) return;
        View target=body.findViewWithTag(key);
        if (target!=null && target.isEnabled()) target.requestFocus();
    }
    final void switchRow(LinearLayout row, Switch sw, String key) {
        styleSwitch(sw,appearance);
        sw.setMinWidth(d(48));
        sw.setMinHeight(d(48));
        // Keep the entire row touchable but expose just one keyboard stop and
        // one native switch with its checked state to accessibility services.
        row.setFocusable(false);
        row.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sw.setFocusable(true);
        focusRow(row,sw,"switch/"+key);
    }
    // Keep platform touch, drag, keyboard and accessibility handling. Draw
    // opaque states so an OEM's translucent tint cannot erase the outline.
    static void styleSwitch(Switch sw, LinePalette palette) {
        float dp=sw.getResources().getDisplayMetrics().density;
        int h=Math.round(28*dp), w=Math.round(48*dp), inset=Math.round(5*dp);
        sw.setShowText(false);
        sw.setSplitTrack(false);
        sw.setSwitchMinWidth(w);
        sw.setTrackTintList(null);
        sw.setThumbTintList(null);
        android.graphics.drawable.StateListDrawable tracks=new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.StateListDrawable thumbs=new android.graphics.drawable.StateListDrawable();
        for(boolean on:new boolean[]{true,false}) {
            int[] state=on?new int[]{android.R.attr.state_checked}:new int[0];
            android.graphics.drawable.GradientDrawable track=shape(on?palette.accent:palette.surface,14,sw.getContext());
            track.setStroke(Math.max(1,Math.round(2*dp)),on?palette.accent:palette.muted);
            track.setSize(w,h);
            tracks.addState(state,track);
            // Switch subtracts drawable padding when computing the travel
            // distance. Keep the visual margin inside a padding-free square.
            android.graphics.drawable.ShapeDrawable dot=new android.graphics.drawable.ShapeDrawable(
                new android.graphics.drawable.shapes.OvalShape()) {
                @Override public void draw(android.graphics.Canvas canvas) {
                    android.graphics.Rect r=getBounds();
                    float radius=Math.min(r.width(),r.height())*.5f-inset;
                    if(radius>0) canvas.drawCircle(r.exactCenterX(),r.exactCenterY(),radius,getPaint());
                }
            };
            dot.getPaint().setColor(on?palette.onAccent:palette.muted);
            dot.getPaint().setAntiAlias(true);
            dot.setIntrinsicWidth(h);
            dot.setIntrinsicHeight(h);
            thumbs.addState(state,dot);
        }
        sw.setTrackDrawable(tracks);
        sw.setThumbDrawable(thumbs);
    }
    final void focusRow(View row, View target, String key) {
        target.setTag("settings/"+key);
        // Keep the native switch as the sole keyboard stop, with a frame
        // around its complete label even on a narrow, multi-line row.
        target.setOnFocusChangeListener((view,focused)->{
            if (!focused) { row.setForeground(null); return; }
            android.graphics.drawable.GradientDrawable frame=shape(android.graphics.Color.TRANSPARENT,14,this);
            frame.setStroke(d(3),appearance.focus);
            row.setForeground(frame);
        });
    }
}
