package ru.stormcage.syllaba;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Voice action artwork. Gestures, semantics and the selected action belong to its parent. */
public class VoiceControlView extends View {
    // All coordinates are relative to the centre of a 66 dp button.
    private final VoiceArtwork artwork = new VoiceArtwork();
    private final float[] levels = new float[10];
    private boolean orbit;
    private int rim;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path check = new Path(), copy = new Path();
    private final ValueAnimator press = ValueAnimator.ofFloat(0f, 1f);
    private final DecelerateInterpolator down = new DecelerateInterpolator();
    private int accent, onAccent, focus, soft;
    private boolean secondary, keyboard;
    private String phase = "";
    private boolean held;
    private float targetLevel, fraction = -1, scale = 1f, scaleFrom, scaleTo = 1f;
    private long busyStart, lastFrame;
    private final ProgressTimeline pass=new ProgressTimeline();

    @Override public CharSequence getAccessibilityClassName() {
        return android.widget.Button.class.getName();
    }

    private final boolean example;

    public VoiceControlView(Context context) {
        this(context,false);
    }

    VoiceControlView(Context context,boolean example) {
        super(context);
        this.example=example;
        setWillNotDraw(false);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        check.moveTo(-10, 0); check.lineTo(-3, 7); check.lineTo(11, -8);
        copy.moveTo(4, -12); copy.lineTo(-10, -12); copy.lineTo(-10, 6);
        press.addUpdateListener(a -> {
            scale = scaleFrom + (scaleTo - scaleFrom) * a.getAnimatedFraction();
            invalidate();
        });
        updatePalette();
        state("idle",false);
    }

    void keyboardSize() { keyboard = true; invalidate(); }

    void secondary(boolean value) {
        if (secondary != value) { secondary = value; invalidate(); }
    }

    void updatePalette() {
        Appearance colors = Appearance.current(getContext());
        accent = colors.accent;
        orbit = colors.orbit;
        artwork.palette(colors);
        rim = colors.metal;
        onAccent = 0xff1b2436;
        soft = colors.alternate;
        focus = colors.focus;
        invalidate();
    }

    @Override protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        updatePalette();
    }

    public void state(String phase, boolean held) {
        String next = phase == null ? "idle" : phase;
        if (this.phase.equals(next) && this.held == held) return;
        boolean changed = !this.phase.equals(next);
        this.phase = next;
        this.held = held;
        if (changed && android.os.Build.VERSION.SDK_INT >= 30) {
            String state;
            switch (next) {
                case "loading": state="Подготовка"; break;
                case "listening": state=example ? "Пример без микрофона" : "Идёт запись"; break;
                case "paused": state=example ? "Пример на паузе" : "Запись на паузе"; break;
                case "refining": state="Идёт проверка"; break;
                case "processing": state="Распознаю"; break;
                case "review": state="Ожидает подтверждения"; break;
                case "copy": state="Текст не вставлен"; break;
                case "blocked": state="Ввод запрещён"; break;
                case "permission": state="Нет доступа к микрофону"; break;
                case "error": state="Ошибка записи"; break;
                default: state="Микрофон выключен";
            }
            setStateDescription(state);
        }
        if (changed) {
            if (busy()) busyStart = SystemClock.uptimeMillis();
            fraction=-1;
            pass.clear();
        }
        if (!"listening".equals(next) && !"paused".equals(next)) clearLevels();
        updatePress();
        invalidate();
    }

    private void clearLevels() {
        targetLevel = 0;
        lastFrame = 0;
        java.util.Arrays.fill(levels, 0f);
    }

    public void level(float normalized) {
        if (!"listening".equals(phase)) return;
        float next = Float.isNaN(normalized) ? 0 : Math.max(0, Math.min(1, normalized));
        if (targetLevel == next || !PanelSettingsActivity.motion(getContext())) return;
        targetLevel = next;
        invalidate();
    }

    /** Pass a negative value for indeterminate processing. */
    public void progress(float fraction) {
        float next = Float.isNaN(fraction) || fraction < 0 ? -1 : Math.min(1, fraction);
        if (this.fraction == next) return;
        this.fraction = next;
        pass.checked(next,SystemClock.uptimeMillis(),isShown() && PanelSettingsActivity.motion(getContext()));
        invalidate();
    }

    private boolean busy() { return "loading".equals(phase) || "refining".equals(phase) || "processing".equals(phase); }
    private float dp(float n) { return n * getResources().getDisplayMetrics().density; }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(resolveSize((int) dp(230), widthSpec), resolveSize((int) dp(90), heightSpec));
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        updatePress();
    }

    private void updatePress() {
        boolean motion = PanelSettingsActivity.motion(getContext());
        float end = motion && (held || isPressed()) ? .96f : 1f;
        if (end == scaleTo) return;
        press.cancel();
        scaleTo = end;
        if (!motion || !isAttachedToWindow()) {
            scale = end;
            invalidate();
            return;
        }
        scaleFrom = scale;
        press.setDuration(160);
        press.setInterpolator(down);
        press.start();
    }

    @Override protected void onDetachedFromWindow() {
        press.cancel();
        scale = scaleTo;
        clearLevels();
        super.onDetachedFromWindow();
    }

    private static int alpha(int color, int alpha) { return (color & 0x00ffffff) | (alpha << 24); }
    // Each bar follows its inner neighbour. No fabricated movement in silence.
    private boolean advanceWave(long now) {
        long dt = lastFrame == 0 ? 16 : Math.max(1, Math.min(50, now - lastFrame));
        lastFrame = now;
        float gain = 1f - (float) Math.exp(-dt / 32f);
        float sample = targetLevel;
        boolean changing = false;
        for (int i = 0; i < levels.length; i++) {
            float prior = levels[i];
            float next = prior + (sample - prior) * gain;
            levels[i] = Math.abs(next - sample) < .003f ? sample : next;
            changing |= levels[i] != targetLevel;
            sample = prior;
        }
        return changing;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f, cy = getHeight() / 2f, density = dp(1);
        int diameter = DictationPresentation.diameter(Math.round(getHeight()/density),
            Math.round(getWidth()/density), keyboard);
        if (diameter <= 0) return;
        boolean listening = "listening".equals(phase);
        boolean motion = PanelSettingsActivity.motion(getContext());
        long now = SystemClock.uptimeMillis();
        boolean changing = motion && listening && advanceWave(now);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(density, density);
        float radius = diameter / 2f;
        // The stop icon and the parent's status describe capture without movement.
        if (!secondary) artwork.surround(canvas, radius, cx / density, cy / density, levels,
                motion && (listening || "paused".equals(phase)), orbit);
        if (isFocused()) {
            paint.setColor(focus);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            canvas.drawCircle(0, 0, radius + 3.5f, paint);
        }
        canvas.scale(scale, scale);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(secondary ? soft : LinePalette.BRASS);
        canvas.drawCircle(0, 0, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(secondary ? accent : rim);
        paint.setStrokeWidth(secondary ? 1.8f : 1.35f);
        canvas.drawCircle(0, 0, radius - .65f, paint);
        float unit = Math.max(.80f, Math.min(1f, diameter / 66f));
        canvas.scale(unit, unit);
        drawAction(canvas, listening, motion, now);
        canvas.restore();
        if (isShown() && motion && getWindowVisibility()==VISIBLE) {
            if (changing || busy() && fraction<0) postInvalidateDelayed(25);
            else if (busy() && pass.moving(now)) postInvalidateDelayed(25);
        }
    }

    private void drawAction(Canvas canvas, boolean listening, boolean motion, long now) {
        int glyph = secondary ? accent : onAccent;
        paint.setColor(glyph);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.6f);
        if (listening || "paused".equals(phase)) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(-11, -11, 11, 11, 3, 3, paint);
        } else if ("review".equals(phase)) {
            canvas.drawPath(check, paint);
        } else if (busy()) {
            float start = motion && fraction < 0 ? ((now - busyStart) % 1200) * .3f : -90;
            paint.setColor(alpha(glyph,80));
            canvas.drawCircle(0, 0, 12, paint);
            paint.setColor(glyph);
            canvas.drawArc(-12,-12,12,12,start,fraction<0 ? 245 : 360*(motion?pass.at(now):fraction),false,paint);
        } else if ("copy".equals(phase)) {
            canvas.drawRoundRect(-6, -8, 10, 11, 2.5f, 2.5f, paint);
            canvas.drawPath(copy, paint);
        } else if ("blocked".equals(phase)) {
            canvas.drawRoundRect(-12, -8, 12, 8, 3, 3, paint);
            canvas.drawLine(-7, -2, 7, -2, paint);
            canvas.drawLine(-5, 3, 5, 3, paint);
        } else {
            StudioMic.draw(canvas, paint, 0, 0, 1);
            paint.setStyle(Paint.Style.FILL);
            if ("error".equals(phase)) {
                canvas.drawLine(15,-14,15,-9,paint);
                canvas.drawCircle(15,-4,1.5f,paint);
            } else if ("permission".equals(phase)) {
                canvas.drawCircle(14, -12, 2.5f, paint);
            }
        }
    }
}
