package ru.diag.hufiles;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import ru.diag.timeprobe.Access;
import ru.diag.timeprobe.Store;

/**
 * Файловый менеджер для экрана магнитолы.
 *
 * Компоновка под широкий экран в автомобиле:
 *   слева — панель мест (память, загрузки, журналы, флешки, TimeProbe);
 *   справа — путь «хлебными крошками», инструменты и содержимое папки (список или плитка);
 *   снизу — плавающая панель действий над выбранным и панель «Вставить сюда».
 * Выбор: долгое нажатие, дальше короткие касания добавляют/убирают.
 */
public class FilesActivity extends Activity {

    private static final int SORT_NAME = 0, SORT_DATE = 1, SORT_SIZE = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // состояние
    private Place place;
    private File cwd;
    private final List<File> items = new ArrayList<>();
    private final Set<String> selected = new LinkedHashSet<>();
    private boolean gridMode;
    private boolean showHidden;
    private int sort = SORT_NAME;
    private final List<File> clip = new ArrayList<>();
    private boolean clipMove;

    // виды
    private LinearLayout placesBox;
    private LinearLayout accessCard;
    private LinearLayout topNormal, topSelect;
    private LinearLayout crumbs;
    private HorizontalScrollView crumbsScroll;
    private TextView selTitle;
    private GridView grid;
    private TextView empty;
    private LinearLayout actionBar, clipBar;
    private TextView clipText;
    private View btnView;
    private Adapter adapter;

    static final class Place {
        final String title, glyph, sub;
        final File root;
        final boolean usb;
        Place(String title, String glyph, File root, String sub, boolean usb) {
            this.title = title; this.glyph = glyph; this.root = root; this.sub = sub; this.usb = usb;
        }
    }

    // ================================================================ жизненный цикл

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Открытие файлов во внешних приложениях по file:// (без FileProvider)
        StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
        Window w = getWindow();
        w.setStatusBarColor(Ui.BG);
        w.setNavigationBarColor(Ui.BG);
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);

        gridMode = getPreferences(MODE_PRIVATE).getBoolean("grid", false);
        sort = getPreferences(MODE_PRIVATE).getInt("sort", SORT_NAME);
        showHidden = getPreferences(MODE_PRIVATE).getBoolean("hidden", false);

        setContentView(buildUi());

        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
        if (!Access.hasAllFiles() && !getPreferences(MODE_PRIVATE).getBoolean("asked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            Access.request(this, new Runnable() { public void run() { refreshPlaces(); } });
        }

        List<Place> ps = places();
        Place start = ps.get(0);
        for (Place p : ps) if (p.usb) { start = p; break; }
        open(start, start.root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPlaces();
        if (cwd != null) load();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_MEDIA_MOUNTED);
        f.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        f.addAction(Intent.ACTION_MEDIA_REMOVED);
        f.addAction(Intent.ACTION_MEDIA_EJECT);
        f.addDataScheme("file");
        registerReceiver(media, f);
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(media); } catch (Exception ignored) { }
    }

    private final BroadcastReceiver media = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            ui.postDelayed(new Runnable() { public void run() {
                refreshPlaces();
                if (cwd != null && !cwd.exists()) { Place p = places().get(0); open(p, p.root); }
            } }, 800);
        }
    };

    @Override
    public void onBackPressed() {
        if (!selected.isEmpty()) { clearSelection(); return; }
        if (cwd != null && place != null && !cwd.equals(place.root) && cwd.getParentFile() != null) {
            open(place, cwd.getParentFile());
            return;
        }
        super.onBackPressed();
    }

    // ================================================================ построение интерфейса

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Ui.BG);
        root.addView(buildRail(), new LinearLayout.LayoutParams(dp(300), -1));
        root.addView(buildMain(), new LinearLayout.LayoutParams(0, -1, 1f));
        return root;
    }

    private View buildRail() {
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setBackgroundColor(Ui.RAIL);
        rail.setPadding(dp(16), dp(24), dp(16), dp(16));

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(dp(8), 0, 0, dp(20));
        View logo = new View(this);
        logo.setBackground(Ui.inset(new Glyph("folder", Ui.BG, dp(2.4f)), dp(9)));
        logo.getBackground();
        FrameLayout logoBox = new FrameLayout(this);
        logoBox.setBackground(Ui.round(Ui.FOLDER, dp(14)));
        logoBox.addView(logo, new FrameLayout.LayoutParams(-1, -1));
        brand.addView(logoBox, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout bt = new LinearLayout(this);
        bt.setOrientation(LinearLayout.VERTICAL);
        bt.setPadding(dp(14), 0, 0, 0);
        bt.addView(Ui.text(this, "AutoFiles", 24, Ui.TEXT, true));
        TextView sub = Ui.text(this, "Highlander · Desay SV", 13, Ui.TEXT_3, false);
        sub.setPadding(0, dp(4), 0, 0);
        bt.addView(sub);
        brand.addView(bt);
        rail.addView(brand);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        placesBox = new LinearLayout(this);
        placesBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(placesBox);
        rail.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // предупреждение о доступе к флешке
        accessCard = card("key", "Нет доступа к флешке", "Нажмите, чтобы разрешить", Ui.WARN);
        accessCard.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            Access.request(FilesActivity.this, new Runnable() { public void run() { refreshPlaces(); load(); } });
        } });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = dp(12);
        rail.addView(accessCard, alp);

        // TimeProbe
        LinearLayout tp = card("pulse", "TimeProbe", "Диагностика времени", Ui.ACCENT);
        tp.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            startActivity(new Intent(FilesActivity.this, ru.diag.timeprobe.MainActivity.class));
        } });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(12);
        rail.addView(tp, tlp);

        // Скрытые экраны: инженерное меню, режим USB
        LinearLayout eng = card("list", "Скрытые экраны", "Инженерное меню, USB", Ui.WARN);
        eng.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            startActivity(new Intent(FilesActivity.this, ScreensActivity.class));
        } });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
        elp.topMargin = dp(12);
        rail.addView(eng, elp);
        return rail;
    }

    private LinearLayout card(String glyph, String title, String subtitle, int color) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        c.setBackground(Ui.press(Ui.roundStroke(Ui.SURFACE, (color & 0x00FFFFFF) | 0x55000000, dp(16), dp(1)), dp(16)));
        c.setClickable(true);
        View ic = new View(this);
        ic.setBackground(new Glyph(glyph, color, dp(2.2f)));
        c.addView(ic, new LinearLayout.LayoutParams(dp(28), dp(28)));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(14), 0, 0, 0);
        t.addView(Ui.text(this, title, 16, Ui.TEXT, true));
        TextView s = Ui.text(this, subtitle, 13, Ui.TEXT_2, false);
        s.setPadding(0, dp(4), 0, 0);
        t.addView(s);
        c.addView(t);
        return c;
    }

    private View buildMain() {
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(20), dp(16), dp(20), 0);

        FrameLayout top = new FrameLayout(this);
        main.addView(top, new LinearLayout.LayoutParams(-1, dp(72)));

        // --- обычная верхняя панель
        topNormal = new LinearLayout(this);
        topNormal.setOrientation(LinearLayout.HORIZONTAL);
        topNormal.setGravity(Gravity.CENTER_VERTICAL);
        View up = Ui.iconButton(this, "back", Ui.TEXT);
        up.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { onBackPressed(); } });
        topNormal.addView(up);

        crumbsScroll = new HorizontalScrollView(this);
        crumbsScroll.setHorizontalScrollBarEnabled(false);
        crumbs = new LinearLayout(this);
        crumbs.setOrientation(LinearLayout.HORIZONTAL);
        crumbs.setGravity(Gravity.CENTER_VERTICAL);
        crumbsScroll.addView(crumbs);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 1f);
        clp.leftMargin = dp(8);
        topNormal.addView(crumbsScroll, clp);

        addTool(topNormal, "newfolder", new Runnable() { public void run() { newFolder(); } });
        addTool(topNormal, "sort", new Runnable() { public void run() { sortMenu(); } });
        btnView = addTool(topNormal, gridMode ? "list" : "grid", new Runnable() { public void run() { toggleView(); } });
        addTool(topNormal, "selectall", new Runnable() { public void run() { selectAll(); } });
        addTool(topNormal, "refresh", new Runnable() { public void run() { refreshPlaces(); load(); } });
        top.addView(topNormal, new FrameLayout.LayoutParams(-1, -1));

        // --- панель режима выбора
        topSelect = new LinearLayout(this);
        topSelect.setOrientation(LinearLayout.HORIZONTAL);
        topSelect.setGravity(Gravity.CENTER_VERTICAL);
        topSelect.setBackground(Ui.round(Ui.ACCENT_BG, dp(28)));
        topSelect.setPadding(dp(4), 0, dp(4), 0);
        View close = Ui.iconButton(this, "close", Ui.TEXT);
        close.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { clearSelection(); } });
        topSelect.addView(close);
        selTitle = Ui.text(this, "", 20, Ui.TEXT, true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1f);
        slp.leftMargin = dp(8);
        topSelect.addView(selTitle, slp);
        addTool(topSelect, "selectall", new Runnable() { public void run() { selectAll(); } });
        topSelect.setVisibility(View.GONE);
        top.addView(topSelect, new FrameLayout.LayoutParams(-1, dp(60), Gravity.CENTER_VERTICAL));

        // --- содержимое
        FrameLayout content = new FrameLayout(this);
        main.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));

        grid = new GridView(this);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setClipToPadding(false);
        grid.setPadding(0, dp(8), 0, dp(120));
        grid.setVerticalSpacing(dp(6));
        grid.setHorizontalSpacing(dp(12));
        grid.setFastScrollEnabled(true);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) { onTap(items.get(pos)); }
        });
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                toggle(items.get(pos));
                return true;
            }
        });
        content.addView(grid, new FrameLayout.LayoutParams(-1, -1));

        empty = Ui.text(this, "", 18, Ui.TEXT_3, false);
        empty.setGravity(Gravity.CENTER);
        content.addView(empty, new FrameLayout.LayoutParams(-1, -1));

        // --- плавающая панель действий над выбранным
        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setGravity(Gravity.CENTER_VERTICAL);
        actionBar.setPadding(dp(8), dp(8), dp(8), dp(8));
        actionBar.setBackground(Ui.roundStroke(Ui.SURFACE_2, Ui.STROKE, dp(36), dp(1)));
        actionBar.setElevation(dp(12));
        addAction(actionBar, "copy", "Копировать", Ui.TEXT, new Runnable() { public void run() { toClip(false); } });
        addAction(actionBar, "move", "Переместить", Ui.TEXT, new Runnable() { public void run() { toClip(true); } });
        addAction(actionBar, "rename", "Переименовать", Ui.TEXT, new Runnable() { public void run() { rename(); } });
        addAction(actionBar, "delete", "Удалить", Ui.DANGER, new Runnable() { public void run() { delete(); } });
        addAction(actionBar, "download", "Установить", Ui.OK, new Runnable() { public void run() { installApks(selectedFiles()); } });
        FrameLayout.LayoutParams ab = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        ab.bottomMargin = dp(24);
        actionBar.setVisibility(View.GONE);
        content.addView(actionBar, ab);

        // --- панель буфера: «Вставить сюда»
        clipBar = new LinearLayout(this);
        clipBar.setOrientation(LinearLayout.HORIZONTAL);
        clipBar.setGravity(Gravity.CENTER_VERTICAL);
        clipBar.setPadding(dp(24), dp(8), dp(8), dp(8));
        clipBar.setBackground(Ui.roundStroke(Ui.SURFACE_2, Ui.ACCENT, dp(36), dp(1)));
        clipBar.setElevation(dp(12));
        clipText = Ui.text(this, "", 16, Ui.TEXT, false);
        clipBar.addView(clipText);
        View sp = new View(this);
        clipBar.addView(sp, new LinearLayout.LayoutParams(dp(20), 1));
        LinearLayout paste = Ui.pill(this, "paste", "Вставить сюда", 0xFFFFFFFF, Ui.ACCENT);
        paste.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { paste(); } });
        clipBar.addView(paste);
        View cc = Ui.iconButton(this, "close", Ui.TEXT_2);
        cc.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { clip.clear(); updateBars(); } });
        clipBar.addView(cc);
        FrameLayout.LayoutParams cb = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        cb.bottomMargin = dp(24);
        clipBar.setVisibility(View.GONE);
        content.addView(clipBar, cb);

        applyViewMode();
        return main;
    }

    private View addTool(LinearLayout bar, String glyph, final Runnable r) {
        View v = Ui.iconButton(this, glyph, Ui.TEXT_2);
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(56));
        lp.leftMargin = dp(4);
        bar.addView(v, lp);
        return v;
    }

    private void addAction(LinearLayout bar, String glyph, String label, int color, final Runnable r) {
        LinearLayout p = Ui.pill(this, glyph, label, color, 0x00000000);
        p.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
        p.setTag(glyph);
        bar.addView(p);
    }

    // ================================================================ места

    private List<Place> places() {
        List<Place> out = new ArrayList<>();
        for (File r : Store.usbRoots(this)) {
            out.add(new Place(Store.volumeLabel(this, r), "usb", r, freeSpace(r), true));
        }
        File ext = Environment.getExternalStorageDirectory();
        out.add(new Place("Память магнитолы", "phone", ext, freeSpace(ext), false));
        File dl = Store.downloads();
        out.add(new Place("Загрузки", "download", dl, null, false));
        out.add(new Place("Журналы", "logs", new File(dl, "Logs"), "Download/Logs", false));
        out.add(new Place("Корень системы", "root", new File("/"), "только чтение", false));
        return out;
    }

    private String freeSpace(File f) {
        long free = f.getFreeSpace(), total = f.getTotalSpace();
        if (total <= 0) return null;
        return Ui.size(free) + " свободно из " + Ui.size(total);
    }

    private void refreshPlaces() {
        if (placesBox == null) return;
        placesBox.removeAllViews();
        boolean usbHeader = false, devHeader = false;
        for (final Place p : places()) {
            if (p.usb && !usbHeader) { placesBox.addView(section("ФЛЕШКИ")); usbHeader = true; }
            if (!p.usb && !devHeader) { placesBox.addView(section("МАГНИТОЛА")); devHeader = true; }
            placesBox.addView(placeRow(p));
        }
        if (!usbHeader) {
            TextView t = Ui.text(this, "Флешка не вставлена", 14, Ui.TEXT_3, false);
            t.setPadding(dp(12), dp(4), 0, dp(8));
            placesBox.addView(t, 0);
            placesBox.addView(section("ФЛЕШКИ"), 0);
        }
        accessCard.setVisibility(Access.hasAllFiles() ? View.GONE : View.VISIBLE);
    }

    private TextView section(String s) {
        TextView t = Ui.text(this, s, 12, Ui.TEXT_3, true);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(12), dp(16), 0, dp(8));
        return t;
    }

    private View placeRow(final Place p) {
        boolean active = place != null && place.root.equals(p.root);
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(12), dp(12), dp(12), dp(12));
        r.setMinimumHeight(dp(64));
        r.setBackground(Ui.press(Ui.round(active ? Ui.ACCENT_BG : 0x00000000, dp(16)), dp(16)));
        r.setClickable(true);
        View ic = new View(this);
        ic.setBackground(new Glyph(p.glyph, active ? Ui.ACCENT : (p.usb ? Ui.OK : Ui.TEXT_2), dp(2.2f)));
        r.addView(ic, new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(14), 0, 0, 0);
        TextView title = Ui.text(this, p.title, 17, active ? Ui.TEXT : 0xFFD5DAE3, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(title);
        if (p.sub != null) {
            TextView s = Ui.text(this, p.sub, 12, Ui.TEXT_3, false);
            s.setPadding(0, dp(4), 0, 0);
            s.setSingleLine(true);
            t.addView(s);
        }
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            clearSelection();
            if (!p.root.exists()) p.root.mkdirs();
            open(p, p.root);
        } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(4);
        r.setLayoutParams(lp);
        return r;
    }

    // ================================================================ навигация

    private void open(Place p, File dir) {
        boolean placeChanged = place == null || !place.root.equals(p.root);
        place = p;
        cwd = dir;
        if (placeChanged) refreshPlaces();
        buildCrumbs();
        load();
    }

    private void buildCrumbs() {
        crumbs.removeAllViews();
        List<File> chain = new ArrayList<>();
        for (File f = cwd; f != null; f = f.getParentFile()) {
            chain.add(0, f);
            if (f.equals(place.root)) break;
        }
        for (int i = 0; i < chain.size(); i++) {
            final File f = chain.get(i);
            boolean last = i == chain.size() - 1;
            String name = f.equals(place.root) ? place.title : f.getName();
            TextView t = Ui.text(this, name, 17, last ? Ui.TEXT : Ui.TEXT_2, last);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(14), 0, dp(14), 0);
            t.setMinHeight(dp(48));
            t.setBackground(Ui.press(Ui.round(last ? Ui.SURFACE_2 : 0x00000000, dp(24)), dp(24)));
            t.setClickable(true);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { clearSelection(); open(place, f); } });
            crumbs.addView(t, new LinearLayout.LayoutParams(-2, dp(48)));
            if (!last) {
                View ch = new View(this);
                ch.setBackground(new Glyph("chev", Ui.TEXT_3, dp(2)));
                crumbs.addView(ch, new LinearLayout.LayoutParams(dp(18), dp(18)));
            }
        }
        crumbsScroll.post(new Runnable() { public void run() { crumbsScroll.fullScroll(View.FOCUS_RIGHT); } });
    }

    private void load() {
        if (cwd == null) return;
        final File dir = cwd;
        new Thread(new Runnable() { public void run() {
            File[] fs = dir.listFiles();
            final List<File> list = new ArrayList<>();
            if (fs != null) for (File f : fs) if (showHidden || !f.getName().startsWith(".")) list.add(f);
            Collections.sort(list, comparator());
            final boolean denied = fs == null;
            ui.post(new Runnable() { public void run() {
                if (!dir.equals(cwd)) return;
                items.clear();
                items.addAll(list);
                selected.retainAll(paths(items));
                adapter.notifyDataSetChanged();
                if (denied) {
                    empty.setText(dir.exists() ? "Нет доступа к этой папке\n\n" + (Access.hasAllFiles() ? "" : "Разрешите доступ ко всем файлам слева внизу")
                            : "Папка не найдена");
                } else {
                    empty.setText("Папка пуста");
                }
                empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                updateBars();
            } });
        } }).start();
    }

    private static Set<String> paths(List<File> fs) {
        Set<String> s = new LinkedHashSet<>();
        for (File f : fs) s.add(f.getAbsolutePath());
        return s;
    }

    private Comparator<File> comparator() {
        final int s = sort;
        return new Comparator<File>() {
            @Override public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                if (s == SORT_DATE) return Long.compare(b.lastModified(), a.lastModified());
                if (s == SORT_SIZE && a.isFile()) return Long.compare(b.length(), a.length());
                return natural(a.getName(), b.getName());
            }
        };
    }

    /** Сравнение «по-человечески»: Logs/2 раньше Logs/10. */
    static int natural(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String na = a.substring(si, i).replaceFirst("^0+(?=.)", ""), nb = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                if (na.length() != nb.length()) return na.length() - nb.length();
                int c = na.compareTo(nb);
                if (c != 0) return c;
            } else {
                int c = Character.toLowerCase(x) - Character.toLowerCase(y);
                if (c != 0) return c;
                i++; j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }

    private void onTap(File f) {
        if (!selected.isEmpty()) { toggle(f); return; }
        if (f.isDirectory()) { open(place, f); return; }
        openFile(f);
    }

    private void openFile(final File f) {
        if (TextViewerActivity.isText(f)) {
            startActivity(new Intent(this, TextViewerActivity.class).putExtra("path", f.getAbsolutePath()));
            return;
        }
        String ext = ext(f.getName());
        if ("apk".equals(ext)) {
            installApks(Collections.singletonList(f));
            return;
        }
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(f), mime != null ? mime : "*/*")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (Exception e) {
            dialog().setTitle(f.getName())
                    .setMessage("Нет приложения для открытия файла этого типа.")
                    .setPositiveButton("Открыть как текст", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            startActivity(new Intent(FilesActivity.this, TextViewerActivity.class).putExtra("path", f.getAbsolutePath()));
                        } })
                    .setNegativeButton("Отмена", null).show();
        }
    }

    // ================================================================ выбор

    private void toggle(File f) {
        String k = f.getAbsolutePath();
        if (!selected.remove(k)) selected.add(k);
        adapter.notifyDataSetChanged();
        updateBars();
    }

    private void selectAll() {
        if (selected.size() == items.size()) selected.clear();
        else selected.addAll(paths(items));
        adapter.notifyDataSetChanged();
        updateBars();
    }

    private void clearSelection() {
        if (selected.isEmpty()) return;
        selected.clear();
        adapter.notifyDataSetChanged();
        updateBars();
    }

    private List<File> selectedFiles() {
        List<File> out = new ArrayList<>();
        for (String s : selected) out.add(new File(s));
        return out;
    }

    private void updateBars() {
        boolean sel = !selected.isEmpty();
        topSelect.setVisibility(sel ? View.VISIBLE : View.GONE);
        topNormal.setVisibility(sel ? View.INVISIBLE : View.VISIBLE);
        selTitle.setText(sel ? "Выбрано: " + selected.size() : "");
        actionBar.setVisibility(sel ? View.VISIBLE : View.GONE);
        for (int i = 0; i < actionBar.getChildCount(); i++) {
            View v = actionBar.getChildAt(i);
            if ("rename".equals(v.getTag())) {
                v.setEnabled(selected.size() == 1);
                v.setAlpha(selected.size() == 1 ? 1f : 0.35f);
            }
            if ("download".equals(v.getTag())) v.setVisibility(sel && allApk() ? View.VISIBLE : View.GONE);
        }
        clipBar.setVisibility(!sel && !clip.isEmpty() ? View.VISIBLE : View.GONE);
        if (!clip.isEmpty()) {
            clipText.setText((clipMove ? "Перемещение: " : "Копирование: ") + clip.size() + " "
                    + plural(clip.size(), "объект", "объекта", "объектов")
                    + "\nОткройте нужную папку и нажмите «Вставить»");
        }
    }

    // ================================================================ действия

    private boolean allApk() {
        for (String s : selected) {
            File f = new File(s);
            if (f.isDirectory() || !"apk".equals(ext(f.getName()))) return false;
        }
        return !selected.isEmpty();
    }

    /** Окно установки APK под экран магнитолы; несколько файлов ставятся по очереди. */
    private void installApks(List<File> files) {
        String[] paths = new String[files.size()];
        for (int i = 0; i < paths.length; i++) paths[i] = files.get(i).getAbsolutePath();
        clearSelection();
        startActivity(new Intent(this, ApkInstallActivity.class).putExtra("paths", paths));
    }

    private void toClip(boolean move) {
        clip.clear();
        clip.addAll(selectedFiles());
        clipMove = move;
        selected.clear();
        adapter.notifyDataSetChanged();
        updateBars();
    }

    private void paste() {
        if (clip.isEmpty()) return;
        final List<File> src = new ArrayList<>(clip);
        final boolean move = clipMove;
        final File dest = cwd;
        runOp(move ? "Перемещение" : "Копирование", new OpBody() {
            public FileOps.Result run(FileOps ops) { return ops.copy(src, dest, move); }
        }, new Runnable() { public void run() { if (move) clip.clear(); else clip.clear(); updateBars(); } });
    }

    private void delete() {
        final List<File> fs = selectedFiles();
        String what = fs.size() == 1 ? "«" + fs.get(0).getName() + "»"
                : fs.size() + " " + plural(fs.size(), "объект", "объекта", "объектов");
        dialog().setTitle("Удалить " + what + "?")
                .setMessage("Файлы удаляются сразу, без корзины. Отменить будет нельзя.")
                .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        runOp("Удаление", new OpBody() {
                            public FileOps.Result run(FileOps ops) {
                                FileOps.Result r = new FileOps.Result();
                                for (File f : fs) {
                                    if (FileOps.deleteTree(f)) r.ok++; else r.fail(f, "не удалось удалить");
                                }
                                return r;
                            }
                        }, new Runnable() { public void run() { selected.clear(); } });
                    } })
                .setNegativeButton("Отмена", null).show();
    }

    private void rename() {
        if (selected.size() != 1) return;
        final File f = selectedFiles().get(0);
        final EditText e = input(f.getName());
        int dot = f.getName().lastIndexOf('.');
        e.setSelection(0, f.isFile() && dot > 0 ? dot : f.getName().length());
        AlertDialog d = dialog().setTitle("Переименовать").setView(wrap(e))
                .setPositiveButton("Готово", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface di, int w) {
                        String n = e.getText().toString().trim();
                        if (n.isEmpty() || n.contains("/")) { toast("Недопустимое имя"); return; }
                        if (n.equals(f.getName())) return;
                        final File dst = new File(f.getParentFile(), n);
                        if (dst.exists()) {
                            dialog().setTitle("«" + n + "» уже существует")
                                    .setMessage("Заменить существующий объект?")
                                    .setPositiveButton("Заменить", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface x, int y) {
                                            FileOps.deleteTree(dst);
                                            doRename(f, dst);
                                        } })
                                    .setNegativeButton("Отмена", null).show();
                        } else {
                            doRename(f, dst);
                        }
                    } })
                .setNegativeButton("Отмена", null).create();
        showWithKeyboard(d);
    }

    private void doRename(File f, File dst) {
        if (f.renameTo(dst)) { selected.clear(); toast("Переименовано"); }
        else toast("Не удалось переименовать");
        load();
    }

    private void newFolder() {
        final EditText e = input("Новая папка");
        e.selectAll();
        AlertDialog d = dialog().setTitle("Создать папку").setView(wrap(e))
                .setPositiveButton("Создать", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface di, int w) {
                        String n = e.getText().toString().trim();
                        if (n.isEmpty() || n.contains("/")) { toast("Недопустимое имя"); return; }
                        File nf = new File(cwd, n);
                        if (nf.exists()) toast("Уже существует");
                        else if (!nf.mkdirs()) toast("Не удалось создать папку");
                        load();
                    } })
                .setNegativeButton("Отмена", null).create();
        showWithKeyboard(d);
    }

    private void sortMenu() {
        final String[] opts = {
                (sort == SORT_NAME ? "●  " : "○  ") + "По имени",
                (sort == SORT_DATE ? "●  " : "○  ") + "Сначала новые",
                (sort == SORT_SIZE ? "●  " : "○  ") + "Сначала большие",
                (showHidden ? "☑  " : "☐  ") + "Показывать скрытые файлы"};
        dialog().setTitle("Сортировка").setItems(opts, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                if (w == 3) showHidden = !showHidden; else sort = w;
                getPreferences(MODE_PRIVATE).edit().putInt("sort", sort).putBoolean("hidden", showHidden).apply();
                load();
            } }).show();
    }

    private void toggleView() {
        gridMode = !gridMode;
        getPreferences(MODE_PRIVATE).edit().putBoolean("grid", gridMode).apply();
        btnView.setBackground(Ui.press(Ui.inset(new Glyph(gridMode ? "list" : "grid", Ui.TEXT_2, dp(2.2f)), dp(15)), dp(28)));
        applyViewMode();
        adapter.notifyDataSetChanged();
    }

    private void applyViewMode() {
        if (gridMode) {
            grid.setNumColumns(GridView.AUTO_FIT);
            grid.setColumnWidth(dp(168));
            grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            grid.setVerticalSpacing(dp(12));
        } else {
            grid.setNumColumns(1);
            grid.setVerticalSpacing(dp(4));
        }
    }

    // ================================================================ фоновые операции с прогрессом

    interface OpBody { FileOps.Result run(FileOps ops); }

    private void runOp(final String title, final OpBody body, final Runnable after) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), dp(8));
        final TextView name = Ui.text(this, "Подготовка…", 15, Ui.TEXT_2, false);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        box.addView(name);
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(24));
        blp.topMargin = dp(12);
        box.addView(bar, blp);
        final TextView pct = Ui.text(this, "", 14, Ui.TEXT_3, false);
        pct.setPadding(0, dp(6), 0, 0);
        box.addView(pct);

        final FileOps[] holder = new FileOps[1];
        final AlertDialog prog = dialog().setTitle(title).setView(box).setCancelable(false)
                .setNegativeButton("Остановить", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { if (holder[0] != null) holder[0].cancel(); } })
                .create();
        prog.show();

        final long[] lastUi = {0};
        holder[0] = new FileOps(new FileOps.Listener() {
            @Override public int onConflict(final File src, final File dst) { return askConflict(src, dst, holder[0]); }
            @Override public void onProgress(final String n, final long done, final long total) {
                long now = System.currentTimeMillis();
                if (now - lastUi[0] < 100) return;
                lastUi[0] = now;
                ui.post(new Runnable() { public void run() {
                    name.setText(n);
                    int p = total > 0 ? (int) (done * 1000 / total) : 0;
                    bar.setProgress(p);
                    pct.setText(Ui.size(done) + " из " + Ui.size(total));
                } });
            }
        });

        new Thread(new Runnable() { public void run() {
            final FileOps.Result r = body.run(holder[0]);
            ui.post(new Runnable() { public void run() {
                try { prog.dismiss(); } catch (Exception ignored) { }
                if (after != null) after.run();
                load();
                refreshPlaces();
                StringBuilder sb = new StringBuilder();
                sb.append("Готово: ").append(r.ok);
                if (r.skipped > 0) sb.append(", пропущено: ").append(r.skipped);
                if (r.failed > 0) sb.append(", ошибок: ").append(r.failed);
                if (r.cancelled) sb.append(" (остановлено)");
                if (r.failed > 0) {
                    dialog().setTitle(title + ": есть ошибки").setMessage(sb + "\n\n" + r.errors)
                            .setPositiveButton("OK", null).show();
                } else {
                    toast(sb.toString());
                }
            } });
        } }).start();
    }

    /** Вызывается из фонового потока: показывает диалог и ждёт ответа. */
    private int askConflict(final File src, final File dst, final FileOps ops) {
        final AtomicInteger res = new AtomicInteger(FileOps.CANCEL);
        final CountDownLatch latch = new CountDownLatch(1);
        ui.post(new Runnable() { public void run() {
            LinearLayout box = new LinearLayout(FilesActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(24), dp(4), dp(24), 0);
            String info = "В папке назначения уже есть " + (dst.isDirectory() ? "папка" : "файл")
                    + " «" + dst.getName() + "».\n\n"
                    + "Новый: " + describe(src) + "\nСтарый: " + describe(dst);
            box.addView(Ui.text(FilesActivity.this, info, 16, Ui.TEXT_2, false));
            final CheckBox all = new CheckBox(FilesActivity.this);
            all.setText("Применить ко всем совпадениям");
            all.setTextColor(Ui.TEXT);
            all.setTextSize(16);
            all.setMinHeight(dp(56));
            box.addView(all);
            DialogInterface.OnClickListener cl = new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    int ch = w == DialogInterface.BUTTON_POSITIVE ? FileOps.REPLACE
                            : w == DialogInterface.BUTTON_NEUTRAL ? FileOps.KEEP_BOTH : FileOps.SKIP;
                    res.set(ch);
                    if (all.isChecked()) ops.rememberChoice(ch);
                    latch.countDown();
                } };
            AlertDialog d = dialog().setTitle("Имя уже занято").setView(box)
                    .setPositiveButton(dst.isDirectory() && src.isDirectory() ? "Объединить" : "Заменить", cl)
                    .setNeutralButton("Оставить оба", cl)
                    .setNegativeButton("Пропустить", cl)
                    .setOnCancelListener(new DialogInterface.OnCancelListener() {
                        public void onCancel(DialogInterface d) { res.set(FileOps.CANCEL); latch.countDown(); } })
                    .create();
            d.show();
        } });
        try { latch.await(); } catch (InterruptedException ignored) { }
        return res.get();
    }

    private String describe(File f) {
        String date = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(new Date(f.lastModified()));
        return (f.isDirectory() ? "папка" : Ui.size(f.length())) + ", изменён " + date;
    }

    // ================================================================ мелочи

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private EditText input(String value) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setTextSize(20);
        e.setTextColor(Ui.TEXT);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setPadding(dp(16), dp(14), dp(16), dp(14));
        e.setBackground(Ui.roundStroke(Ui.SURFACE_2, Ui.ACCENT, dp(12), dp(1)));
        return e;
    }

    private View wrap(View v) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(24), dp(12), dp(24), dp(4));
        f.addView(v, new FrameLayout.LayoutParams(-1, -2));
        return f;
    }

    private void showWithKeyboard(AlertDialog d) {
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int dp(float v) { return Ui.dp(this, v); }

    static String ext(String name) {
        int d = name.lastIndexOf('.');
        return d > 0 ? name.substring(d + 1).toLowerCase(Locale.US) : "";
    }

    static String plural(int n, String one, String few, String many) {
        int m10 = n % 10, m100 = n % 100;
        if (m10 == 1 && m100 != 11) return one;
        if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
        return many;
    }

    // ================================================================ список

    private final class Adapter extends BaseAdapter {
        private final SimpleDateFormat df = new SimpleDateFormat("dd.MM.yyyy  HH:mm", Locale.getDefault());

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return gridMode ? 1 : 0; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            Holder h;
            if (v == null || ((Holder) v.getTag()).grid != gridMode) {
                h = new Holder(gridMode);
                v = h.root;
                v.setTag(h);
            } else {
                h = (Holder) v.getTag();
            }
            File f = items.get(pos);
            boolean sel = selected.contains(f.getAbsolutePath());
            h.name.setText(f.getName());
            h.icon.setBackground(new FileBadge(f, dp(gridMode ? 3 : 2)));
            if (f.isDirectory()) {
                String[] k = f.list();
                h.meta.setText(k == null ? "папка" : k.length + " " + plural(k.length, "объект", "объекта", "объектов"));
            } else {
                h.meta.setText(Ui.size(f.length()) + "   ·   " + df.format(new Date(f.lastModified())));
            }
            h.root.setBackground(Ui.press(sel ? Ui.roundStroke(Ui.ACCENT_BG, Ui.ACCENT, dp(16), dp(1))
                    : Ui.round(gridMode ? Ui.SURFACE : 0x00000000, dp(16)), dp(16)));
            h.check.setVisibility(selected.isEmpty() ? View.GONE : View.VISIBLE);
            h.check.setBackground(sel
                    ? new android.graphics.drawable.LayerDrawable(new Drawable[]{Ui.round(Ui.ACCENT, dp(14)),
                        Ui.inset(new Glyph("check", 0xFFFFFFFF, dp(2.5f)), dp(5))})
                    : Ui.roundStroke(0x00000000, Ui.TEXT_3, dp(14), dp(2)));
            if (h.chev != null) h.chev.setVisibility(f.isDirectory() && selected.isEmpty() ? View.VISIBLE : View.INVISIBLE);
            return v;
        }
    }

    private final class Holder {
        final boolean grid;
        final ViewGroup root;
        final View icon, check;
        View chev;
        final TextView name, meta;

        Holder(boolean grid) {
            this.grid = grid;
            Context c = FilesActivity.this;
            name = Ui.text(c, "", grid ? 15 : 18, Ui.TEXT, false);
            meta = Ui.text(c, "", grid ? 12 : 14, Ui.TEXT_3, false);
            icon = new View(c);
            check = new View(c);
            if (grid) {
                FrameLayout fr = new FrameLayout(c);
                LinearLayout col = new LinearLayout(c);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                col.setPadding(dp(12), dp(20), dp(12), dp(16));
                col.addView(icon, new LinearLayout.LayoutParams(dp(72), dp(72)));
                name.setGravity(Gravity.CENTER);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
                nl.topMargin = dp(12);
                col.addView(name, nl);
                meta.setGravity(Gravity.CENTER);
                meta.setSingleLine(true);
                LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
                ml.topMargin = dp(6);
                col.addView(meta, ml);
                fr.addView(col, new FrameLayout.LayoutParams(-1, -2));
                FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP | Gravity.RIGHT);
                cl.setMargins(0, dp(10), dp(10), 0);
                fr.addView(check, cl);
                fr.setLayoutParams(new AbsListView.LayoutParams(-1, dp(196)));
                root = fr;
            } else {
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), 0, dp(12), 0);
                LinearLayout.LayoutParams ck = new LinearLayout.LayoutParams(dp(28), dp(28));
                ck.rightMargin = dp(14);
                row.addView(check, ck);
                row.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(48)));
                LinearLayout t = new LinearLayout(c);
                t.setOrientation(LinearLayout.VERTICAL);
                t.setPadding(dp(16), 0, dp(8), 0);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                t.addView(name);
                meta.setPadding(0, dp(6), 0, 0);
                meta.setSingleLine(true);
                t.addView(meta);
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                chev = new View(c);
                chev.setBackground(new Glyph("chev", Ui.TEXT_3, dp(2)));
                row.addView(chev, new LinearLayout.LayoutParams(dp(20), dp(20)));
                row.setLayoutParams(new AbsListView.LayoutParams(-1, dp(76)));
                root = row;
            }
        }
    }

    /** Значок файла: папка — жёлтая, файл — цветной лист с расширением. */
    static final class FileBadge extends Drawable {
        private final File f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String ext;
        private final int color;

        FileBadge(File f, int unused) {
            this.f = f;
            ext = f.isDirectory() ? "" : ext(f.getName());
            color = f.isDirectory() ? Ui.FOLDER : colorFor(ext);
        }

        static int colorFor(String e) {
            switch (e) {
                case "txt": case "log": case "md": case "csv": case "json": case "xml": case "ini": case "conf": case "prop":
                    return 0xFF5B8CFF;
                case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic":
                    return 0xFF3DD68C;
                case "mp3": case "flac": case "wav": case "aac": case "m4a": case "ogg":
                    return 0xFFB57BFF;
                case "mp4": case "mkv": case "avi": case "mov": case "ts": case "webm":
                    return 0xFFFF7A59;
                case "apk":
                    return 0xFF34D1BF;
                case "zip": case "rar": case "7z": case "gz": case "tar": case "img": case "bin":
                    return 0xFFFFB547;
                case "pdf":
                    return 0xFFFF5C7A;
                default:
                    return 0xFF8B95A7;
            }
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            c.save();
            c.translate(b.left, b.top);
            if (f.isDirectory()) {
                p.setColor(0xFFCC9A2E);
                RectF back = new RectF(w * 0.06f, h * 0.16f, w * 0.94f, h * 0.84f);
                Path tab = new Path();
                tab.addRoundRect(new RectF(w * 0.06f, h * 0.12f, w * 0.46f, h * 0.36f), w * 0.06f, w * 0.06f, Path.Direction.CW);
                c.drawPath(tab, p);
                c.drawRoundRect(back, w * 0.08f, w * 0.08f, p);
                p.setColor(color);
                c.drawRoundRect(new RectF(w * 0.06f, h * 0.28f, w * 0.94f, h * 0.86f), w * 0.08f, w * 0.08f, p);
            } else {
                float l = w * 0.16f, r = w * 0.84f, t = h * 0.06f, bt = h * 0.94f, fold = w * 0.2f;
                Path s = new Path();
                s.moveTo(l + w * 0.06f, t);
                s.lineTo(r - fold, t);
                s.lineTo(r, t + fold);
                s.lineTo(r, bt - w * 0.06f);
                s.quadTo(r, bt, r - w * 0.06f, bt);
                s.lineTo(l + w * 0.06f, bt);
                s.quadTo(l, bt, l, bt - w * 0.06f);
                s.lineTo(l, t + w * 0.06f);
                s.quadTo(l, t, l + w * 0.06f, t);
                s.close();
                p.setColor((color & 0x00FFFFFF) | 0x2E000000);
                c.drawPath(s, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2, w * 0.035f));
                p.setColor(color);
                c.drawPath(s, p);
                Path f2 = new Path();
                f2.moveTo(r - fold, t);
                f2.lineTo(r - fold, t + fold);
                f2.lineTo(r, t + fold);
                c.drawPath(f2, p);
                p.setStyle(Paint.Style.FILL);
                if (!ext.isEmpty()) {
                    String label = ext.length() > 4 ? ext.substring(0, 4) : ext;
                    p.setTextSize(h * (label.length() > 3 ? 0.17f : 0.2f));
                    p.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setColor(color);
                    c.drawText(label.toUpperCase(Locale.US), w / 2f, h * 0.72f, p);
                }
            }
            c.restore();
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
