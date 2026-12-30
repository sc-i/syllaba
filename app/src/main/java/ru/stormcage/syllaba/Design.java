package ru.stormcage.syllaba;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.TextView;

/** Small, dependency-free visual vocabulary shared by the app and IME. */
public final class Design {
    private Design() {}

    public static int dp(Context c, float value) {
        return (int) (value * c.getResources().getDisplayMetrics().density + .5f);
    }
    public static boolean dark(Context c) { return Appearance.current(c).night; }
    static Context panelContext(Context service) { return new Appearance.PanelContext(service); }
    public static int background(Context c) { return Appearance.current(c).background; }
    public static int surface(Context c) { return Appearance.current(c).surface; }
    public static int surfaceAlt(Context c) { return Appearance.current(c).alternate; }
    public static int text(Context c) { return Appearance.current(c).ink; }
    public static int muted(Context c) { return Appearance.current(c).muted; }
    public static int accent(Context c) { return Appearance.current(c).accent; }
    public static int onAccent(Context c) { return Appearance.current(c).onAccent; }
    public static GradientDrawable shape(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }
    public static RippleDrawable ripple(Context c, int color, float radiusDp) {
        return new RippleDrawable(
            ColorStateList.valueOf(dark(c) ? 0x29ffffff : 0x1a000000), shape(color, radiusDp, c), null);
    }
    public static TextView label(Context c, String text, float size, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setIncludeFontPadding(false);
        if (bold) v.setTypeface(v.getTypeface(), Typeface.BOLD);
        return v;
    }
}
