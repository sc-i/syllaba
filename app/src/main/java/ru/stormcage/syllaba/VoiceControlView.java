package ru.stormcage.syllaba;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/** Voice action artwork. Gestures, semantics and the selected action belong to its parent. */
public class VoiceControlView extends View {
    // All coordinates are relative to the centre of a 66 dp button.
    private static final float[] WAVE = { .55f, .85f, 1f, .65f, .84f, .58f, .36f, .52f, .32f, .16f };
    private final float[] levels = new float[WAVE.length];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path check = new Path(), copy = new Path();
    private final ValueAnimator press = ValueAnimator.ofFloat(0f, 1f);
    private final DecelerateInterpolator down = new DecelerateInterpolator();
    private final OvershootInterpolator up = new OvershootInterpolator(1.3f);
    private Shader face, shadow;
    private int accent, blue;
    private String phase = "";
    private boolean held;
    private float targetLevel, fraction = -1, scale = 1f, scaleFrom, scaleTo = 1f;
    private long busyStart, lastFrame;

    @Override public CharSequence getAccessibilityClassName() {
        return android.widget.Button.class.getName();
    }

    public VoiceControlView(Context context) {
        super(context);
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

    void updatePalette() {
        accent = Design.accent(getContext());
        boolean dark = Design.dark(getContext());
        // Keep the white action glyph legible even with a pastel wallpaper accent.
        blue = accent;
        while (Appearance.contrast(blue, Color.WHITE) < 5.3)
            blue = blend(blue, Color.BLACK, .06f);
        face = new LinearGradient(-16, -29, 16, 29,
            new int[] { blend(blue, Color.WHITE, .06f), blue, blend(blue, Color.BLACK, .22f) },
            new float[] { 0f, .56f, 1f }, Shader.TileMode.CLAMP);
        shadow = new RadialGradient(0, 3, 40, new int[] {
            alpha(blue, dark ? 94 : 64), alpha(blue, 0)
        }, new float[] { .73f, 1f }, Shader.TileMode.CLAMP);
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
                case "listening": state="Идёт запись"; break;
                case "paused": state="Запись на паузе"; break;
                case "refining": case "processing": state="Идёт проверка"; break;
                case "review": state="Ожидает подтверждения"; break;
                case "copy": state="Текст не вставлен"; break;
                case "blocked": state="Ввод запрещён"; break;
                case "permission": state="Нет доступа к микрофону"; break;
                case "error": state="Ошибка записи"; break;
                default: state="Микрофон выключен";
            }
            setStateDescription(state);
        }
        if (changed && busy()) busyStart = SystemClock.uptimeMillis();
        if (!"listening".equals(next)) clearLevels();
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
        if (targetLevel == next) return;
        targetLevel = next;
        invalidate();
    }

    /** Pass a negative value for indeterminate processing. */
    public void progress(float fraction) {
        float next = Float.isNaN(fraction) || fraction < 0 ? -1 : Math.min(1, fraction);
        if (this.fraction == next) return;
        this.fraction = next;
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
        float end = held || isPressed() ? .94f : 1f;
        if (end == scaleTo) return;
        press.cancel();
        scaleTo = end;
        if (!PanelSettingsActivity.motion(getContext()) || !isAttachedToWindow()) {
            scale = end;
            invalidate();
            return;
        }
        scaleFrom = scale;
        press.setDuration(end < 1 ? 100 : 250);
        press.setInterpolator(end < 1 ? down : up);
        press.start();
    }

    @Override protected void onDetachedFromWindow() {
        press.cancel();
        scale = scaleTo;
        clearLevels();
        super.onDetachedFromWindow();
    }

    private static int alpha(int color, int alpha) { return (color & 0x00ffffff) | (alpha << 24); }
    private static int blend(int a, int b, float t) {
        return Color.rgb((int)(Color.red(a)*(1-t)+Color.red(b)*t),
            (int)(Color.green(a)*(1-t)+Color.green(b)*t), (int)(Color.blue(a)*(1-t)+Color.blue(b)*t));
    }

    // Each bar follows its inner neighbour. No fabricated movement in silence.
    private boolean advanceWave(long now, boolean motion) {
        long dt = lastFrame == 0 ? 16 : Math.max(1, Math.min(50, now - lastFrame));
        lastFrame = now;
        float gain = motion ? 1f - (float) Math.exp(-dt / 32f) : 1f;
        float sample = targetLevel;
        boolean changing = false;
        for (int i = 0; i < levels.length; i++) {
            float prior = levels[i];
            float next = prior + (sample - prior) * gain;
            levels[i] = Math.abs(next - sample) < .003f ? sample : next;
            changing |= levels[i] != targetLevel;
            if (motion) sample = prior;
        }
        return changing;
    }

    private void drawWave(Canvas canvas, float halfWidth, boolean listening) {
        int count = Math.min(WAVE.length, (int) ((halfWidth - 44f) / 5.6f));
        if (count < 1) return;
        float step = Math.min(7f, (halfWidth - 44f) / count);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f);
        for (int i = 0; i < count; i++) {
            float x = 46f + i * step;
            float strength = WAVE[i] * levels[i];
            float h = listening ? .3f + 18f * strength : .3f;
            // The changing height conveys level. Keep active strokes at full contrast.
            paint.setColor(listening ? accent : alpha(accent, (int)(108 * (1f - .62f * i / count))));
            canvas.drawLine(-x, -h, -x, h, paint);
            canvas.drawLine(x, -h, x, h, paint);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float unit = Math.min(dp(1), Math.min(cx, cy) / 44f);
        if (unit <= 0) return;
        boolean listening = "listening".equals(phase);
        boolean motion = PanelSettingsActivity.motion(getContext());
        long now = SystemClock.uptimeMillis();
        boolean changing = listening && advanceWave(now, motion);
        float level = listening ? levels[0] : 0;
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(unit, unit);
        drawWave(canvas, cx / unit, listening);
        canvas.scale(scale, scale);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        paint.setShader(shadow);
        canvas.drawCircle(0, 3, 40, paint);
        paint.setShader(null);
        paint.setColor(alpha(accent, (listening ? 40 : 28) + (int)(24 * level)));
        canvas.drawCircle(0, 0, 38 + 2 * level, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.8f);
        paint.setColor(alpha(accent, (listening ? 72 : 40) + (int)(36 * level)));
        canvas.drawCircle(0, 0, 41 + 2 * level, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        paint.setShader(face);
        canvas.drawCircle(0, 0, 33, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.8f);
        paint.setColor(0x42ffffff);
        canvas.drawCircle(0, 0, 32.6f, paint);
        drawAction(canvas, listening, motion, now);
        canvas.restore();
        if (isAttachedToWindow() && motion && (changing || (busy() && fraction < 0))) postInvalidateOnAnimation();
    }

    private void drawAction(Canvas canvas, boolean listening, boolean motion, long now) {
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.6f);
        if ("paused".equals(phase)) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(-9, -9, 9, 9, 3, 3, paint);
        } else if ("review".equals(phase)) {
            canvas.drawPath(check, paint);
        } else if (busy()) {
            float start = motion && fraction < 0 ? ((now - busyStart) % 1200) * .3f : -90;
            paint.setColor(0x50ffffff);
            canvas.drawCircle(0, 0, 12, paint);
            paint.setColor(Color.WHITE);
            canvas.drawArc(-12, -12, 12, 12, start, fraction < 0 ? 245 : 360*fraction, false, paint);
        } else if ("copy".equals(phase)) {
            canvas.drawRoundRect(-6, -8, 10, 11, 2.5f, 2.5f, paint);
            canvas.drawPath(copy, paint);
        } else if ("blocked".equals(phase)) {
            canvas.drawRoundRect(-12, -8, 12, 8, 3, 3, paint);
            canvas.drawLine(-7, -2, 7, -2, paint);
            canvas.drawLine(-5, 3, 5, 3, paint);
        } else {
            canvas.drawRoundRect(-5.4f, -14, 5.4f, 3.6f, 5.4f, 5.4f, paint);
            canvas.drawArc(-10, -11, 10, 9, 0, 180, false, paint);
            canvas.drawLine(0, 9, 0, 14, paint);
            canvas.drawLine(-4.5f, 14, 4.5f, 14, paint);
            paint.setStyle(Paint.Style.FILL);
            if ("error".equals(phase)) {
                canvas.drawLine(13,-14,13,-8,paint);
                canvas.drawCircle(13,-3,1.5f,paint);
            } else if ("permission".equals(phase)) {
                canvas.drawCircle(12, -12, 2.5f, paint);
            } else if (listening) {
                paint.setColor(blue);
                canvas.drawCircle(18, 18, 11, paint);
                paint.setColor(Color.WHITE);
                canvas.drawCircle(18, 18, 9.5f, paint);
                paint.setColor(blue);
                canvas.drawRoundRect(13.5f, 13.5f, 22.5f, 22.5f, 1.5f, 1.5f, paint);
            }
        }
    }
}
