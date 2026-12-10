package ru.diag.hufiles;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Линейные иконки, нарисованные кодом в сетке 24×24 (без ресурсов и библиотек).
 */
final class Glyph extends Drawable {
    private final String name;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

    Glyph(String name, int color, float strokePx) {
        this.name = name;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
        p.setStrokeWidth(strokePx);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) / 24f;
        c.save();
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
        c.scale(s, s);
        float sw = p.getStrokeWidth();
        p.setStrokeWidth(sw / s);
        Path q = new Path();
        switch (name) {
            case "back":   q.moveTo(15, 5); q.lineTo(8, 12); q.lineTo(15, 19); break;
            case "up":     q.moveTo(5, 15); q.lineTo(12, 8); q.lineTo(19, 15); break;
            case "chev":   q.moveTo(9, 5); q.lineTo(16, 12); q.lineTo(9, 19); break;
            case "close":  q.moveTo(6, 6); q.lineTo(18, 18); q.moveTo(18, 6); q.lineTo(6, 18); break;
            case "check":  q.moveTo(5, 12.5f); q.lineTo(10, 17); q.lineTo(19, 7); break;
            case "plus":   q.moveTo(12, 5); q.lineTo(12, 19); q.moveTo(5, 12); q.lineTo(19, 12); break;
            case "folder":
                q.moveTo(3, 7); q.lineTo(3, 18); q.quadTo(3, 19, 4, 19); q.lineTo(20, 19); q.quadTo(21, 19, 21, 18);
                q.lineTo(21, 9); q.quadTo(21, 8, 20, 8); q.lineTo(12, 8); q.lineTo(10, 5); q.lineTo(4, 5);
                q.quadTo(3, 5, 3, 6); q.close(); break;
            case "newfolder":
                q.moveTo(3, 7); q.lineTo(3, 18); q.quadTo(3, 19, 4, 19); q.lineTo(20, 19); q.quadTo(21, 19, 21, 18);
                q.lineTo(21, 9); q.quadTo(21, 8, 20, 8); q.lineTo(12, 8); q.lineTo(10, 5); q.lineTo(4, 5);
                q.quadTo(3, 5, 3, 6); q.close();
                q.moveTo(12, 11); q.lineTo(12, 17); q.moveTo(9, 14); q.lineTo(15, 14); break;
            case "file":
                q.moveTo(6, 3); q.lineTo(14, 3); q.lineTo(19, 8); q.lineTo(19, 21); q.lineTo(6, 21); q.close();
                q.moveTo(14, 3); q.lineTo(14, 8); q.lineTo(19, 8); break;
            case "copy":
                q.addRoundRect(new RectF(8, 8, 20, 20), 2, 2, Path.Direction.CW);
                q.moveTo(16, 8); q.lineTo(16, 5); q.quadTo(16, 4, 15, 4); q.lineTo(5, 4); q.quadTo(4, 4, 4, 5);
                q.lineTo(4, 15); q.quadTo(4, 16, 5, 16); q.lineTo(8, 16); break;
            case "move":   // стрелка в папку
                q.moveTo(3, 7); q.lineTo(3, 18); q.quadTo(3, 19, 4, 19); q.lineTo(20, 19); q.quadTo(21, 19, 21, 18);
                q.lineTo(21, 9); q.quadTo(21, 8, 20, 8); q.lineTo(12, 8); q.lineTo(10, 5); q.lineTo(4, 5);
                q.quadTo(3, 5, 3, 6); q.close();
                q.moveTo(8, 13.5f); q.lineTo(16, 13.5f); q.moveTo(13, 10.5f); q.lineTo(16, 13.5f); q.lineTo(13, 16.5f); break;
            case "rename":
                q.moveTo(4, 20); q.lineTo(8, 19); q.lineTo(19, 8); q.lineTo(16, 5); q.lineTo(5, 16); q.close();
                q.moveTo(14, 7); q.lineTo(17, 10); break;
            case "delete":
                q.moveTo(4, 7); q.lineTo(20, 7); q.moveTo(9, 7); q.lineTo(9, 4); q.lineTo(15, 4); q.lineTo(15, 7);
                q.moveTo(6, 7); q.lineTo(7, 20); q.lineTo(17, 20); q.lineTo(18, 7);
                q.moveTo(10, 11); q.lineTo(10, 16); q.moveTo(14, 11); q.lineTo(14, 16); break;
            case "paste":
                q.addRoundRect(new RectF(5, 5, 19, 21), 2, 2, Path.Direction.CW);
                q.addRoundRect(new RectF(9, 3, 15, 7), 1.5f, 1.5f, Path.Direction.CW);
                q.moveTo(9, 12); q.lineTo(15, 12); q.moveTo(9, 16); q.lineTo(13, 16); break;
            case "grid":
                q.addRoundRect(new RectF(4, 4, 11, 11), 1.5f, 1.5f, Path.Direction.CW);
                q.addRoundRect(new RectF(13, 4, 20, 11), 1.5f, 1.5f, Path.Direction.CW);
                q.addRoundRect(new RectF(4, 13, 11, 20), 1.5f, 1.5f, Path.Direction.CW);
                q.addRoundRect(new RectF(13, 13, 20, 20), 1.5f, 1.5f, Path.Direction.CW); break;
            case "list":
                q.moveTo(9, 6); q.lineTo(20, 6); q.moveTo(9, 12); q.lineTo(20, 12); q.moveTo(9, 18); q.lineTo(20, 18);
                c.drawCircle(5, 6, 1.3f, fill); c.drawCircle(5, 12, 1.3f, fill); c.drawCircle(5, 18, 1.3f, fill); break;
            case "sort":
                q.moveTo(7, 4); q.lineTo(7, 20); q.moveTo(4, 17); q.lineTo(7, 20); q.lineTo(10, 17);
                q.moveTo(13, 6); q.lineTo(20, 6); q.moveTo(13, 11); q.lineTo(18, 11); q.moveTo(13, 16); q.lineTo(16, 16); break;
            case "selectall":
                q.addRoundRect(new RectF(4, 4, 20, 20), 3, 3, Path.Direction.CW);
                q.moveTo(8, 12); q.lineTo(11, 15); q.lineTo(16, 9); break;
            case "refresh":
                q.addArc(new RectF(5, 5, 19, 19), -60, 300);
                q.moveTo(19, 4); q.lineTo(19, 9); q.lineTo(14, 9); break;
            case "usb":
                q.moveTo(12, 3); q.lineTo(12, 18); q.moveTo(9, 6); q.lineTo(12, 3); q.lineTo(15, 6);
                q.moveTo(12, 14); q.lineTo(7, 11); q.lineTo(7, 8); q.moveTo(12, 12); q.lineTo(17, 9); q.lineTo(17, 7);
                c.drawCircle(12, 19.5f, 2f, fill); break;
            case "phone":  // память устройства
                q.addRoundRect(new RectF(4, 6, 20, 18), 2, 2, Path.Direction.CW);
                q.moveTo(8, 6); q.lineTo(8, 3); q.moveTo(12, 6); q.lineTo(12, 3); q.moveTo(16, 6); q.lineTo(16, 3);
                q.moveTo(8, 18); q.lineTo(8, 21); q.moveTo(12, 18); q.lineTo(12, 21); q.moveTo(16, 18); q.lineTo(16, 21); break;
            case "download":
                q.moveTo(12, 4); q.lineTo(12, 15); q.moveTo(7, 10); q.lineTo(12, 15); q.lineTo(17, 10);
                q.moveTo(5, 19); q.lineTo(19, 19); break;
            case "logs":
                q.moveTo(6, 3); q.lineTo(18, 3); q.lineTo(18, 21); q.lineTo(6, 21); q.close();
                q.moveTo(9, 8); q.lineTo(15, 8); q.moveTo(9, 12); q.lineTo(15, 12); q.moveTo(9, 16); q.lineTo(13, 16); break;
            case "root":   // корень системы
                q.addCircle(12, 12, 8.5f, Path.Direction.CW);
                q.moveTo(3.5f, 12); q.lineTo(20.5f, 12); q.moveTo(12, 3.5f); q.quadTo(17, 12, 12, 20.5f);
                q.moveTo(12, 3.5f); q.quadTo(7, 12, 12, 20.5f); break;
            case "pulse":  // TimeProbe
                q.addCircle(12, 12, 8.5f, Path.Direction.CW);
                q.moveTo(12, 7); q.lineTo(12, 12); q.lineTo(15.5f, 14); break;
            case "key":
                q.addCircle(8, 12, 4, Path.Direction.CW);
                q.moveTo(12, 12); q.lineTo(21, 12); q.moveTo(18, 12); q.lineTo(18, 15); q.moveTo(15, 12); q.lineTo(15, 14); break;
            case "info":
                q.addCircle(12, 12, 8.5f, Path.Direction.CW);
                q.moveTo(12, 11); q.lineTo(12, 16); c.drawCircle(12, 8, 1.2f, fill); break;
            case "play":   // открыть приложение
                q.moveTo(8, 5); q.lineTo(19, 12); q.lineTo(8, 19); q.close(); break;
            default:
                q.addRoundRect(new RectF(5, 5, 19, 19), 3, 3, Path.Direction.CW);
        }
        c.drawPath(q, p);
        p.setStrokeWidth(sw);
        c.restore();
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); fill.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); fill.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
