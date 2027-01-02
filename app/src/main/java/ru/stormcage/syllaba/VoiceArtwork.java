package ru.stormcage.syllaba;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Small, fixed-cost drawing primitives in dp. They never generate a signal. */
final class VoiceArtwork {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path stroke = new Path();
    private final Path halo = new Path();
    private final int[] threads = new int[4];
    private LinearGradient ribbon;
    private RadialGradient glow;
    private float oldWidth, oldRadius;
    private LinePalette colors;

    VoiceArtwork() {
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        // Near-circle with a softer top and a pointed return stroke.
        halo.moveTo(0,-1.06f);
        halo.cubicTo(.63f,-1.1f,1.2f,-.35f,1.04f,.25f);
        halo.cubicTo(.88f,.94f,.42f,1.15f,-.19f,1.03f);
        halo.cubicTo(-.87f,.9f,-1.18f,.43f,-1.03f,-.24f);
        halo.cubicTo(-.9f,-.81f,-.49f,-1.03f,0,-1.06f);
        halo.close();
    }

    void palette(LinePalette p) {
        colors=p;
        threads[0]=p.star;
        threads[1]=p.mauve;
        threads[2]=p.hot;
        threads[3]=p.mint;
        ribbon=null;
        glow=null;
    }

    void surround(Canvas c, float radius, float width, float height, float[] levels,
                  boolean active, boolean orbit) {
        float limit = Math.min(height,width)-1;
        float reach = Math.min(limit, radius+Math.min(11, radius*.31f));
        if (reach > radius+1) {
            if (orbit) {
                pen.setShader(null);
                pen.setColor(colors.metal);
                pen.setStrokeWidth(1);
                c.drawCircle(0,0,Math.min(radius+4,reach),pen);
            } else {
                if (glow==null || reach!=oldRadius) {
                    oldRadius=reach;
                    glow=new RadialGradient(0,0,reach,new int[]{transparent(colors.star,0),
                            transparent(colors.star,colors.night?90:48),transparent(colors.star,0)},
                            new float[]{0,.78f,1}, Shader.TileMode.CLAMP);
                }
                pen.setShader(glow);
                pen.setStyle(Paint.Style.FILL);
                pen.setAlpha(255);
                c.drawCircle(0,0,reach,pen);
                pen.setShader(null);
                pen.setStyle(Paint.Style.STROKE);
                for (int i=0;i<8;i++) {
                    float energy=active?levels[i]:0;
                    float r=Math.min(reach/1.12f, radius+(reach-radius)*(.26f+.22f*(i%3)+.21f*energy));
                    c.save();
                    c.rotate(i*41f+energy*14);
                    c.scale(r,r);
                    pen.setColor(transparent(threads[i%4],i<4?138:88));
                    pen.setStrokeWidth((i<4?.9f:1.55f)/r);
                    c.drawPath(halo,pen);
                    c.restore();
                }
            }
        }
        // The narrowest keyboard only has room for the action itself.
        float inner = reach+3, outer = width-5, span=outer-inner;
        if (span < 12) return;
        if (ribbon==null || width!=oldWidth) {
            oldWidth=width;
            ribbon=new LinearGradient(-outer,0,outer,0,
                new int[]{colors.mint,colors.star,colors.mauve,colors.metal,colors.hot},
                null, Shader.TileMode.CLAMP);
        }
        if (!orbit) pen.setShader(ribbon);
        float max=Math.min(height*.49f,span*.31f);
        for (int side : SIDES) {
            // Keep the gradient in screen space, from mint on the left to amber on the right.
            float from=side*inner, dx=side*span;
            // A single, still connecting stroke at rest. Loudness comes only from the engine.
            if (!active) {
                pen.setColor(orbit?colors.star:colors.metal);
                pen.setAlpha(150);
                pen.setStrokeWidth(1.15f);
                c.drawLine(from,0,side*outer,0,pen);
            } else {
                int count=orbit?1:9;
                for(int i=0;i<count;i++) {
                    float offset=orbit?0:(i-4)*.025f;
                    float depth=max*(.32f+.68f*levels[i]);
                    float end=max*(.24f+.76f*levels[i+1]);
                    stroke.rewind();
                    stroke.moveTo(from,0);
                    stroke.cubicTo(from+dx*.23f,0,from+dx*(.38f+offset),-depth,
                            from+dx*(.29f+offset),-depth*.83f);
                    stroke.cubicTo(from+dx*(.16f+offset),-depth*.6f,from+dx*(.43f-offset),end,
                            from+dx*(.52f-offset),end*.9f);
                    stroke.cubicTo(from+dx*(.63f-offset),end*.76f,from+dx*(.52f+offset),-depth*.8f,
                            from+dx*(.66f+offset),-depth*.57f);
                    stroke.cubicTo(from+dx*(.77f+offset),-depth*.36f,from+dx*.7f,0,side*outer,0);
                    pen.setColor(colors.star);
                    pen.setAlpha(orbit?255:i==4?225:82);
                    pen.setStrokeWidth(orbit?1.7f:.95f);
                    c.drawPath(stroke,pen);
                }
            }
        }
        pen.setShader(null);
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(colors.hot);
        c.drawCircle(outer,0,2.4f,pen);
        pen.setStyle(Paint.Style.STROKE);
    }

    private static int transparent(int color,int alpha) { return (color & 0x00ffffff) | (alpha<<24); }
    private static final int[] SIDES={-1,1};

    /** Separator in the app toolbar. The four-point glint is not an interactive control. */
    static final class Rule extends View implements AppearanceUpdate.Icon {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path star=new Path();
        Rule(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            star.moveTo(0,-5);
            star.quadTo(.8f,-.8f,5,0);
            star.quadTo(.8f,.8f,0,5);
            star.quadTo(-.8f,.8f,-5,0);
            star.quadTo(-.8f,-.8f,0,-5);
        }
        @Override public void recolor(AppearanceUpdate update) { invalidate(); }
        @Override protected void onDraw(Canvas c) {
            Appearance p=Appearance.current(getContext());
            float d=getResources().getDisplayMetrics().density, w=getWidth()/(2*d);
            c.translate(getWidth()/2f,getHeight()/2f);
            c.scale(d,d);
            paint.setColor(p.line);
            paint.setStrokeWidth(.8f);
            if (p.orbit) {
                c.drawLine(-w,0,w,0,paint);
                paint.setColor(p.metal);
                paint.setStrokeWidth(1.8f);
                for (int i=0;i<4;i++) c.drawLine(-w+i*10,0,-w+6+i*10,0,paint);
            } else {
                c.drawLine(-w,0,-12,0,paint);
                c.drawLine(12,0,w,0,paint);
                paint.setColor(p.metal);
                c.drawPath(star,paint);
            }
        }
    }
}
