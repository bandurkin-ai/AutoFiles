package ru.diag.hufiles;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Просмотр текстовых файлов и журналов. Большие файлы показываются с конца (там самое свежее). */
public class TextViewerActivity extends Activity {

    private static final int LIMIT = 2 * 1024 * 1024;
    private static final Set<String> TEXT_EXT = new HashSet<>(Arrays.asList(
            "txt", "log", "md", "csv", "json", "xml", "ini", "conf", "cfg", "prop", "properties", "sh", "rc", "html", "yaml", "yml"));

    static boolean isText(File f) {
        String e = FilesActivity.ext(f.getName());
        if (TEXT_EXT.contains(e)) return true;
        if (!e.isEmpty() || f.length() > LIMIT) return false;
        // файлы без расширения: текст, если в начале нет нулевых байт
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[4096];
            int n = in.read(b);
            for (int i = 0; i < n; i++) if (b[i] == 0) return false;
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private boolean wrap = true;
    private TextView body;
    private HorizontalScrollView hs;
    private LinearLayout holder;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        final File f = new File(getIntent().getStringExtra("path"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), 0);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        View back = Ui.iconButton(this, "back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { finish(); } });
        top.addView(back);
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(Ui.dp(this, 12), 0, 0, 0);
        t.addView(Ui.text(this, f.getName(), 20, Ui.TEXT, true));
        TextView sub = Ui.text(this, f.getParent() + "   ·   " + Ui.size(f.length()), 13, Ui.TEXT_3, false);
        sub.setPadding(0, Ui.dp(this, 4), 0, 0);
        t.addView(sub);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout wrapBtn = Ui.pill(this, "list", "Перенос строк", Ui.TEXT_2, Ui.SURFACE);
        wrapBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { wrap = !wrap; layoutBody(); } });
        top.addView(wrapBtn);
        root.addView(top, new LinearLayout.LayoutParams(-1, Ui.dp(this, 72)));

        body = new TextView(this);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextSize(14);
        body.setTextColor(0xFFCFD6E4);
        body.setTextIsSelectable(true);
        body.setLineSpacing(0, 1.15f);
        body.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 40));
        body.setText("Загрузка…");

        ScrollView sv = new ScrollView(this);
        sv.setBackground(Ui.round(Ui.SURFACE, Ui.dp(this, 16)));
        holder = new LinearLayout(this);
        sv.addView(holder);
        hs = new HorizontalScrollView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1f);
        lp.topMargin = Ui.dp(this, 8);
        lp.bottomMargin = Ui.dp(this, 16);
        root.addView(sv, lp);
        layoutBody();
        setContentView(root);

        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() { public void run() {
            final String text = read(f);
            h.post(new Runnable() { public void run() { body.setText(text); } });
        } }).start();
    }

    private void layoutBody() {
        if (body.getParent() != null) ((android.view.ViewGroup) body.getParent()).removeView(body);
        holder.removeAllViews();
        hs.removeAllViews();
        if (wrap) {
            holder.addView(body, new LinearLayout.LayoutParams(-1, -2));
        } else {
            hs.addView(body);
            holder.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private static String read(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            long start = Math.max(0, len - LIMIT);
            r.seek(start);
            byte[] b = new byte[(int) (len - start)];
            r.readFully(b);
            String s = new String(b, Charset.forName("UTF-8"));
            if (start > 0) {
                s = String.format(Locale.US, "… показаны последние %s из %s …\n\n", Ui.size(LIMIT), Ui.size(len)) + s;
            }
            return s;
        } catch (Exception e) {
            return "Не удалось открыть: " + e;
        }
    }
}
