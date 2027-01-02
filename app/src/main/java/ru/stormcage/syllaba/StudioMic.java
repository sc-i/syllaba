package ru.stormcage.syllaba;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/** Tilted capsule with an open grille, shared by voice actions at 20–34 dp. */
final class StudioMic {
    private static final Path CAPSULE = capsule();
    private static final Path STAND = stand();

    private StudioMic() {}

    private static Path capsule() {
        Path path = new Path();
        path.setFillType(Path.FillType.EVEN_ODD);
        path.addRoundRect(-7.3f,-15,7.3f,5,7.3f,7.3f,Path.Direction.CW);
        for (int y = -10; y <= -2; y += 4) {
            path.addRoundRect(-5.3f,y,-1,y+2,1,1,Path.Direction.CW);
            path.addRoundRect(1,y,5.3f,y+2,1,1,Path.Direction.CW);
        }
        return path;
    }

    private static Path stand() {
        Path path = new Path();
        path.moveTo(-11,-1);
        path.cubicTo(-11,13,11,13,11,-1);
        path.moveTo(0,9.5f);
        path.cubicTo(0,13,-2,15,-6,15);
        path.moveTo(0,9.5f);
        path.cubicTo(0,13,2,15,6,15);
        return path;
    }

    static void draw(Canvas canvas, Paint paint, float x, float y, float scale) {
        Paint.Style style = paint.getStyle();
        float width = paint.getStrokeWidth();
        canvas.save();
        canvas.translate(x,y);
        canvas.scale(scale,scale);
        canvas.rotate(10);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(CAPSULE,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.55f);
        canvas.drawPath(STAND,paint);
        canvas.restore();
        paint.setStyle(style);
        paint.setStrokeWidth(width);
    }
}
