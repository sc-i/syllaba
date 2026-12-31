package ru.stormcage.syllaba;

import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Repaint the existing editor and IME. Rebuilding either hierarchy would break
 * the input connection, discard gestures and lose unsaved or private text.
 * Only change colours from Design, leaving arbitrary user styling alone.
 */
final class AppearanceUpdate {
    interface Icon {
        void recolor(AppearanceUpdate update);
    }

    private final Appearance before, after;
    AppearanceUpdate(Appearance before, Appearance after) {
        this.before = before;
        this.after = after;
    }
    int foreground(int color) {
        if (color == before.ink) return after.ink;
        if (color == before.muted) return after.muted;
        if (color == before.accent) return after.accent;
        if (color == before.onAccent) return after.onAccent;
        if (color == before.danger) return after.danger;
        if (color == before.warning) return after.warning;
        if (color == before.focus) return after.focus;
        return color;
    }
    private int fill(int color) {
        if (color == before.line) return after.line;
        if (color == before.background) return after.background;
        if (color == before.surface) return after.surface;
        if (color == before.alternate) return after.alternate;
        if (color == before.accent) return after.accent;
        return color;
    }
    private void background(Drawable value) {
        if (value instanceof InsetDrawable inset) {
            background(inset.getDrawable());
        } else if (value instanceof RippleDrawable ripple && ripple.getNumberOfLayers() == 1) {
            ripple.setColor(ColorStateList.valueOf(after.night ? 0x29ffffff : 0x1a000000));
            background(ripple.getDrawable(0));
        } else if (value instanceof GradientDrawable shape && shape.getColor() != null) {
            int color = shape.getColor().getDefaultColor();
            if (fill(color) != color) shape.setColor(fill(color));
        } else if (value instanceof ColorDrawable solid) {
            int color = solid.getColor();
            if (fill(color) != color) solid.setColor(fill(color));
        }
    }

    void repaint(View view) {
        if (view instanceof android.widget.Switch sw && sw.getTag() instanceof String key
                && key.startsWith("settings/switch/")) SettingsPage.styleSwitch(sw,after);
        if (view instanceof Button button) {
            ColorStateList tint = button.getBackgroundTintList();
            if (tint != null && !tint.isStateful())
                button.setBackgroundTintList(ColorStateList.valueOf(fill(tint.getDefaultColor())));
        } else {
            background(view.getBackground());
        }
        if (view instanceof Icon icon) icon.recolor(this);
        if (view instanceof ImageView image) {
            if (image.getDrawable() instanceof Icon icon) icon.recolor(this);
            ColorStateList tint=image.getImageTintList();
            if(tint!=null && !tint.isStateful() && foreground(tint.getDefaultColor())!=tint.getDefaultColor())
                image.setImageTintList(ColorStateList.valueOf(foreground(tint.getDefaultColor())));
        }
        if (view instanceof SeekBar bar) {
            ColorStateList tint=bar.getThumbTintList();
            if(tint!=null && !tint.isStateful() && tint.getDefaultColor()==before.accent)
                bar.setThumbTintList(ColorStateList.valueOf(after.accent));
        }
        if (view instanceof VoiceControlView mic) mic.updatePalette();
        if (view instanceof SpeechProgressView rail) rail.tint(after.accent);
        if (view instanceof ProgressBar progress) progress.setProgressTintList(ColorStateList.valueOf(after.accent));
        if (view instanceof LiveTranscriptView live) {
            live.updatePalette();
        } else if (view instanceof TextView text) {
            int color = text.getCurrentTextColor();
            if (foreground(color) != color) text.setTextColor(foreground(color));
            if (text instanceof EditText edit) {
                edit.setHintTextColor(after.muted);
                Editable value = edit.getText();
                for (ForegroundColorSpan span : value.getSpans(0, value.length(), ForegroundColorSpan.class)) {
                    if (span.getForegroundColor() == before.accent) {
                        int start = value.getSpanStart(span), end = value.getSpanEnd(span), flags = value.getSpanFlags(span);
                        value.removeSpan(span);
                        value.setSpan(new ForegroundColorSpan(after.accent), start, end, flags);
                    }
                }
            }
            for (Drawable d : text.getCompoundDrawablesRelative()) if (d instanceof Icon icon) icon.recolor(this);
        }
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) repaint(group.getChildAt(i));
        view.invalidate();
    }
}
