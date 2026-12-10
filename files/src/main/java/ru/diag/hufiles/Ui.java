package ru.diag.hufiles;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Дизайн-токены и общие элементы интерфейса.
 * Тёмная тема под экран автомобиля: высокий контраст, крупные цели касания (не меньше 56 dp),
 * один акцентный цвет, без мелких деталей, которые трудно попасть пальцем на ходу.
 */
final class Ui {
    private Ui() {}

    // Палитра
    static final int BG        = 0xFF0E1015;   // фон приложения
    static final int RAIL      = 0xFF14171E;   // левая панель
    static final int SURFACE   = 0xFF1A1E27;   // карточки, строки
    static final int SURFACE_2 = 0xFF232835;   // наведение, поля ввода
    static final int STROKE    = 0xFF2C3242;
    static final int TEXT      = 0xFFEEF1F6;
    static final int TEXT_2    = 0xFF9AA3B5;
    static final int TEXT_3    = 0xFF667085;
    static final int ACCENT    = 0xFF5B8CFF;
    static final int ACCENT_BG = 0x335B8CFF;
    static final int DANGER    = 0xFFFF6B6B;
    static final int WARN      = 0xFFFFB547;
    static final int OK        = 0xFF3DD68C;

    static final int FOLDER    = 0xFFFFC857;

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static GradientDrawable roundStroke(int color, int stroke, float radiusPx, int strokeW) {
        GradientDrawable g = round(color, radiusPx);
        g.setStroke(strokeW, stroke);
        return g;
    }

    /** Фон с эффектом нажатия. */
    static Drawable press(Drawable content, float radiusPx) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, round(0xFFFFFFFF, radiusPx));
    }

    static Drawable pressClear(Context c, float radiusPx) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, round(0xFFFFFFFF, radiusPx));
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif" + (bold ? "-medium" : ""), Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Кнопка-«таблетка» с иконкой и подписью. */
    static LinearLayout pill(Context c, String glyph, String label, int fg, int bg) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        int h = dp(c, 16);
        l.setPadding(h, 0, label == null ? h : dp(c, 20), 0);
        l.setMinimumHeight(dp(c, 56));
        l.setBackground(press(round(bg, dp(c, 28)), dp(c, 28)));
        l.setClickable(true);
        l.setFocusable(true);
        if (glyph != null) {
            View ic = new View(c);
            ic.setBackground(new Glyph(glyph, fg, dp(c, 2.2f)));
            l.addView(ic, new LinearLayout.LayoutParams(dp(c, 26), dp(c, 26)));
        }
        if (label != null) {
            TextView t = text(c, label, 17, fg, true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (glyph != null) lp.leftMargin = dp(c, 10);
            l.addView(t, lp);
        }
        return l;
    }

    /**
     * Крупная кнопка на всю ширину колонки для экранов-«мастеров» (установка APK):
     * высота heightDp (72–96 dp), подпись 22 sp, иконка 32 dp. Попасть пальцем можно не глядя.
     */
    static LinearLayout big(Context c, String glyph, String label, int fg, int bg, int stroke, int heightDp) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        l.setMinimumHeight(dp(c, heightDp));
        GradientDrawable g = stroke != 0 ? roundStroke(bg, stroke, dp(c, 20), dp(c, 2)) : round(bg, dp(c, 20));
        l.setBackground(press(g, dp(c, 20)));
        l.setClickable(true);
        l.setFocusable(true);
        if (glyph != null) {
            View ic = new View(c);
            ic.setBackground(new Glyph(glyph, fg, dp(c, 2.6f)));
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(c, 32), dp(c, 32));
            ip.rightMargin = dp(c, 14);
            l.addView(ic, ip);
        }
        TextView t = text(c, label, 22, fg, true);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.addView(t);
        return l;
    }

    /** Квадратная кнопка-иконка 56×56. */
    static View iconButton(Context c, String glyph, int fg) {
        View v = new View(c);
        v.setBackground(press(new android.graphics.drawable.LayerDrawable(new Drawable[]{
                new ColorDrawable(0x00000000), inset(new Glyph(glyph, fg, dp(c, 2.2f)), dp(c, 15))}), dp(c, 28)));
        v.setClickable(true);
        v.setFocusable(true);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 56), dp(c, 56)));
        return v;
    }

    static Drawable inset(Drawable d, int px) {
        return new android.graphics.drawable.InsetDrawable(d, px);
    }

    static String size(long b) {
        if (b < 1024) return b + " Б";
        double k = b / 1024.0;
        if (k < 1024) return String.format(java.util.Locale.US, "%.0f КБ", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format(java.util.Locale.US, "%.1f МБ", m);
        return String.format(java.util.Locale.US, "%.2f ГБ", m / 1024.0);
    }
}
