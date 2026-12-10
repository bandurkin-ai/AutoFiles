package ru.diag.hufiles;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Установка APK с диска — полноэкранное окно под экран магнитолы.
 *
 * Слева: значок, название, версия и что произойдёт (новая установка / обновление / та же версия).
 * Справа: 1–3 крупные кнопки на всю высоту колонки, главное действие сверху и окрашено.
 * Одно касание «Установить» → системное подтверждение → результат здесь же, с кнопкой «Открыть».
 *
 * Установка идёт через PackageInstaller (сессия): файл читается с флешки этим приложением,
 * так что не нужен file:// для чужого процесса, видны прогресс и понятная причина ошибки.
 * Если сессия недоступна, остаётся прежний путь: системный установщик через ACTION_VIEW.
 *
 * Принимает "paths" (String[]): один или несколько APK, ставятся по очереди.
 */
public class ApkInstallActivity extends Activity {

    private static final String ACTION_RESULT = "ru.diag.autofiles.APK_INSTALL_RESULT";
    private static final String APK_MIME = "application/vnd.android.package-archive";

    private enum State { LOADING, READY, NEED_PERMISSION, COPYING, CONFIRM, DONE, ERROR }

    private final Handler ui = new Handler(Looper.getMainLooper());

    private final ArrayList<File> queue = new ArrayList<>();
    private int index;
    private int installedCount;

    // сведения о текущем APK
    private File apk;
    private String pkg, label, version;
    private long versionCode = -1;
    private Drawable icon;
    private String installedVersion;
    private long installedCode = -1;
    private String parseError;

    private State state = State.LOADING;
    private String errorText, errorDetail;
    private int errorStatus;
    private volatile boolean cancelCopy;
    private int sessionId = -1;

    // виды
    private LinearLayout infoBox, actions;
    private TextView counter;
    private int btnH;

    // ================================================================ жизненный цикл

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // запасной путь через системный установщик открывает file:// (как в FilesActivity)
        StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        String[] paths = getIntent().getStringArrayExtra("paths");
        if (paths != null) for (String p : paths) queue.add(new File(p));
        if (queue.isEmpty() && getIntent().getData() != null && getIntent().getData().getPath() != null) {
            queue.add(new File(getIntent().getData().getPath()));
        }
        if (queue.isEmpty()) { finish(); return; }

        Configuration cfg = getResources().getConfiguration();
        // Низкие экраны (типично 1280×480 / 1920×720 при высокой плотности) — кнопки чуть ниже, чтобы влезли три.
        btnH = cfg.screenHeightDp < 420 ? 72 : cfg.screenHeightDp < 560 ? 84 : 96;

        setContentView(buildUi(cfg.screenWidthDp >= cfg.screenHeightDp));

        IntentFilter f = new IntentFilter(ACTION_RESULT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(result, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(result, f);

        loadCurrent();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // вернулись из настроек «Неизвестные источники»
        if (state == State.NEED_PERMISSION && canInstall()) setState(State.READY);
        // вернулись после «Удалить старую версию»: старой больше нет — можно ставить заново
        if (state == State.ERROR && errorStatus == PackageInstaller.STATUS_FAILURE_CONFLICT && !isInstalled()) {
            installedVersion = null;
            installedCode = -1;
            setState(State.READY);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelCopy = true;
        try { unregisterReceiver(result); } catch (Exception ignored) { }
    }

    @Override
    public void onBackPressed() {
        if (state == State.COPYING) { cancelCopy = true; return; }
        super.onBackPressed();
    }

    // ================================================================ интерфейс

    private View buildUi(boolean landscape) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(dp(24), dp(16), dp(24), dp(20));

        // --- левая колонка: что ставим
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        View back = Ui.iconButton(this, "back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { onBackPressed(); } });
        top.addView(back);
        TextView title = Ui.text(this, "Установка приложения", 20, Ui.TEXT_2, true);
        title.setPadding(dp(8), 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        counter = Ui.text(this, "", 18, Ui.TEXT_2, true);
        counter.setPadding(dp(14), dp(8), dp(14), dp(8));
        counter.setBackground(Ui.round(Ui.SURFACE_2, dp(18)));
        top.addView(counter);
        left.addView(top, new LinearLayout.LayoutParams(-1, dp(64)));

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFillViewport(true);
        infoBox = new LinearLayout(this);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        infoBox.setGravity(Gravity.CENTER_VERTICAL);
        infoBox.setPadding(dp(8), dp(8), dp(8), dp(8));
        sv.addView(infoBox, new FrameLayout.LayoutParams(-1, -1));
        left.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // --- правая колонка: крупные кнопки
        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(dp(24), dp(20), dp(24), dp(20));
        actions.setBackground(Ui.round(Ui.RAIL, dp(28)));

        if (landscape) {
            root.addView(left, new LinearLayout.LayoutParams(0, -1, 1.15f));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -1, 1f);
            rp.leftMargin = dp(24);
            root.addView(actions, rp);
        } else {
            root.addView(left, new LinearLayout.LayoutParams(-1, 0, 1f));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.topMargin = dp(16);
            root.addView(actions, rp);
        }
        return root;
    }

    private void render() {
        counter.setVisibility(queue.size() > 1 ? View.VISIBLE : View.GONE);
        counter.setText((index + 1) + " из " + queue.size());
        renderInfo();
        renderActions();
        if (state == State.COPYING || state == State.CONFIRM) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void renderInfo() {
        infoBox.removeAllViews();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View ic = new View(this);
        if (icon != null) {
            ic.setBackground(icon);
        } else {
            ic.setBackground(new FilesActivity.FileBadge(apk, 0));
        }
        head.addView(ic, new LinearLayout.LayoutParams(dp(112), dp(112)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(24), 0, 0, 0);
        TextView n = Ui.text(this, label != null ? label : apk.getName(), 32, Ui.TEXT, true);
        n.setMaxLines(2);
        n.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(n);
        if (pkg != null) {
            TextView p = Ui.text(this, pkg, 16, Ui.TEXT_3, false);
            p.setPadding(0, dp(8), 0, 0);
            p.setSingleLine(true);
            p.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            names.addView(p);
        }
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
        infoBox.addView(head);

        if (state == State.LOADING) {
            infoBox.addView(spaced(Ui.text(this, "Читаю файл…", 20, Ui.TEXT_2, false), 24));
            return;
        }

        // что произойдёт
        String chip; int chipColor;
        if (parseError != null) { chip = "Файл не читается как APK"; chipColor = Ui.DANGER; }
        else if (installedVersion == null && installedCode < 0) { chip = "Новая установка"; chipColor = Ui.ACCENT; }
        else if (versionCode > installedCode) { chip = "Обновление"; chipColor = Ui.OK; }
        else if (versionCode == installedCode) { chip = "Эта версия уже установлена"; chipColor = Ui.TEXT_2; }
        else { chip = "Старее установленной"; chipColor = Ui.WARN; }
        TextView c = Ui.text(this, chip, 18, chipColor, true);
        c.setPadding(dp(16), dp(10), dp(16), dp(10));
        c.setBackground(Ui.round((chipColor & 0x00FFFFFF) | 0x26000000, dp(20)));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.topMargin = dp(24);
        infoBox.addView(c, clp);

        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(20), dp(12), dp(20), dp(12));
        rows.setBackground(Ui.round(Ui.SURFACE, dp(20)));
        if (version != null) row(rows, "Версия", version + (versionCode >= 0 ? "  (" + versionCode + ")" : ""));
        if (installedVersion != null || installedCode >= 0) {
            row(rows, "Сейчас стоит", (installedVersion != null ? installedVersion : "?") + "  (" + installedCode + ")");
        }
        row(rows, "Размер", Ui.size(apk.length()));
        row(rows, "Файл", apk.getAbsolutePath());
        if (parseError != null) row(rows, "Причина", parseError);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(16);
        infoBox.addView(rows, rlp);
    }

    private void row(LinearLayout box, String k, String v) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(8), 0, dp(8));
        TextView kt = Ui.text(this, k, 18, Ui.TEXT_3, false);
        r.addView(kt, new LinearLayout.LayoutParams(dp(170), -2));
        TextView vt = Ui.text(this, v, 18, Ui.TEXT, false);
        vt.setMaxLines(2);
        vt.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        r.addView(vt, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(r);
    }

    private void renderActions() {
        actions.removeAllViews();
        final boolean more = index + 1 < queue.size();
        switch (state) {
            case LOADING:
                actions.addView(progress(true, 0));
                break;

            case READY: {
                if (parseError != null) {
                    message(Ui.DANGER, "Установить этот файл нельзя.");
                    if (more) button("chev", "Следующий файл", Ui.BG, Ui.ACCENT, 0, new Runnable() { public void run() { next(); } });
                    button("close", "Закрыть", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { finish(); } });
                    break;
                }
                String main = installedCode < 0 && installedVersion == null ? "Установить"
                        : versionCode > installedCode ? "Обновить" : "Переустановить";
                button("download", main, Ui.BG, Ui.OK, 0, new Runnable() { public void run() { install(); } });
                final Intent launch = launchIntent();
                if (launch != null) {
                    button("play", "Открыть установленное", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { open(launch); } });
                }
                if (more) button("chev", "Пропустить", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { next(); } });
                else button("close", "Отмена", Ui.TEXT_2, 0x00000000, Ui.STROKE, new Runnable() { public void run() { finish(); } });
                break;
            }

            case NEED_PERMISSION:
                message(Ui.WARN, "Магнитола пока не разрешает этому приложению ставить APK. "
                        + "Нажмите «Разрешить», включите переключатель и вернитесь назад.");
                button("key", "Разрешить", Ui.BG, Ui.WARN, 0, new Runnable() { public void run() { askPermission(); } });
                button("download", "Попробовать всё равно", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { startSession(); } });
                button("close", "Отмена", Ui.TEXT_2, 0x00000000, Ui.STROKE, new Runnable() { public void run() { finish(); } });
                break;

            case COPYING:
                actions.addView(progress(false, 0));
                button("close", "Остановить", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { cancelCopy = true; } });
                break;

            case CONFIRM:
                message(Ui.TEXT, "Подтвердите установку в окне системы.");
                actions.addView(progress(true, 0));
                button("download", "Показать окно ещё раз", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { startSession(); } });
                break;

            case DONE: {
                message(Ui.OK, (label != null ? label : "Приложение") + " установлено.");
                final Intent launch = launchIntent();
                if (more) {
                    button("chev", "Следующее: " + queue.get(index + 1).getName(), Ui.BG, Ui.ACCENT, 0,
                            new Runnable() { public void run() { next(); } });
                }
                if (launch != null) {
                    button("play", "Открыть", more ? Ui.TEXT : Ui.BG, more ? Ui.SURFACE_2 : Ui.OK, 0,
                            new Runnable() { public void run() { open(launch); } });
                }
                if (!more) button("check", "Готово", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { finish(); } });
                break;
            }

            case ERROR: {
                message(Ui.DANGER, errorText);
                if (errorDetail != null && !errorDetail.isEmpty()) {
                    TextView d = Ui.text(this, errorDetail, 14, Ui.TEXT_3, false);
                    d.setMaxLines(3);
                    d.setEllipsize(TextUtils.TruncateAt.END);
                    d.setPadding(0, 0, 0, dp(12));
                    actions.addView(d);
                }
                button("refresh", "Повторить", Ui.BG, Ui.ACCENT, 0, new Runnable() { public void run() { install(); } });
                if (errorStatus == PackageInstaller.STATUS_FAILURE_CONFLICT && isInstalled()) {
                    button("delete", "Удалить старую версию", Ui.DANGER, Ui.SURFACE_2, 0, new Runnable() { public void run() { uninstallOld(); } });
                } else {
                    button("list", "Системный установщик", Ui.TEXT, Ui.SURFACE_2, 0, new Runnable() { public void run() { legacyInstall(); } });
                }
                if (more) button("chev", "Пропустить", Ui.TEXT_2, 0x00000000, Ui.STROKE, new Runnable() { public void run() { next(); } });
                else button("close", "Закрыть", Ui.TEXT_2, 0x00000000, Ui.STROKE, new Runnable() { public void run() { finish(); } });
                break;
            }
        }
    }

    private ProgressBar bar;
    private TextView barText;

    private View progress(boolean indeterminate, int value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, dp(16));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(indeterminate);
        bar.setMax(1000);
        bar.setProgress(value);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        box.addView(bar, new LinearLayout.LayoutParams(-1, dp(28)));
        barText = Ui.text(this, indeterminate ? "" : "Подготовка…", 20, Ui.TEXT_2, false);
        barText.setPadding(0, dp(8), 0, 0);
        if (!indeterminate) box.addView(barText);
        return box;
    }

    private void message(int color, String s) {
        TextView t = Ui.text(this, s, 20, color, true);
        t.setLineSpacing(dp(4), 1f);
        t.setPadding(0, 0, 0, dp(16));
        actions.addView(t);
    }

    private void button(String glyph, String label, int fg, int bg, int stroke, final Runnable r) {
        LinearLayout b = Ui.big(this, glyph, label, fg, bg, stroke, btnH);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(btnH));
        if (actions.getChildCount() > 0) lp.topMargin = dp(14);
        actions.addView(b, lp);
    }

    private View spaced(View v, int top) {
        v.setPadding(0, dp(top), 0, 0);
        return v;
    }

    private void setState(State s) {
        state = s;
        render();
    }

    // ================================================================ чтение APK

    private void loadCurrent() {
        apk = queue.get(index);
        pkg = label = version = installedVersion = parseError = null;
        versionCode = installedCode = -1;
        icon = null;
        sessionId = -1;
        setState(State.LOADING);
        final File f = apk;
        new Thread(new Runnable() { public void run() {
            PackageManager pm = getPackageManager();
            String p = null, l = null, v = null, iv = null, err = null;
            long vc = -1, ic = -1;
            Drawable d = null;
            try {
                if (!f.canRead()) throw new Exception("нет доступа к файлу");
                PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
                if (pi == null || pi.applicationInfo == null) throw new Exception("файл повреждён или это не APK");
                ApplicationInfo ai = pi.applicationInfo;
                ai.sourceDir = ai.publicSourceDir = f.getAbsolutePath();
                p = pi.packageName;
                v = pi.versionName;
                vc = code(pi);
                try { l = String.valueOf(ai.loadLabel(pm)); } catch (Exception ignored) { }
                try { d = ai.loadIcon(pm); } catch (Exception ignored) { }
                try {
                    PackageInfo cur = pm.getPackageInfo(p, 0);
                    iv = cur.versionName;
                    ic = code(cur);
                } catch (PackageManager.NameNotFoundException ignored) { }
            } catch (Throwable e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final String fp = p, fl = l, fv = v, fiv = iv, ferr = err;
            final long fvc = vc, fic = ic;
            final Drawable fd = d;
            ui.post(new Runnable() { public void run() {
                if (isFinishing() || apk != f) return;
                pkg = fp; label = fl; version = fv; versionCode = fvc;
                installedVersion = fiv; installedCode = fic; icon = fd; parseError = ferr;
                setState(State.READY);
            } });
        } }).start();
    }

    @SuppressWarnings("deprecation")
    private static long code(PackageInfo pi) {
        return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
    }

    private boolean isInstalled() {
        if (pkg == null) return false;
        try { getPackageManager().getPackageInfo(pkg, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    private Intent launchIntent() {
        if (pkg == null || !isInstalled()) return null;
        try { return getPackageManager().getLaunchIntentForPackage(pkg); } catch (Exception e) { return null; }
    }

    // ================================================================ установка

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
    }

    private void install() {
        if (parseError != null) return;
        if (!canInstall()) { setState(State.NEED_PERMISSION); return; }
        startSession();
    }

    private void askPermission() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
            } catch (Exception e2) {
                toast("На этой магнитоле нет экрана разрешения. Нажмите «Попробовать всё равно».");
            }
        }
    }

    /** Пишет APK в сессию PackageInstaller и отдаёт системе на подтверждение. */
    private void startSession() {
        if (state == State.CONFIRM && sessionId >= 0) {
            // окно системы закрыли не ответив: начинаем заново
            try { getPackageManager().getPackageInstaller().abandonSession(sessionId); } catch (Exception ignored) { }
        }
        cancelCopy = false;
        setState(State.COPYING);
        final File f = apk;
        final String p = pkg;
        new Thread(new Runnable() { public void run() {
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            int id = -1;
            PackageInstaller.Session s = null;
            try {
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                if (p != null) sp.setAppPackageName(p);
                final long total = f.length();
                sp.setSize(total);
                id = pi.createSession(sp);
                s = pi.openSession(id);
                long done = 0, lastUi = 0;
                try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("base.apk", 0, total)) {
                    byte[] buf = new byte[256 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelCopy) throw new InterruptedException();
                        out.write(buf, 0, n);
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 120) {
                            lastUi = now;
                            final long d = done;
                            ui.post(new Runnable() { public void run() { progressTo(d, total); } });
                        }
                    }
                    s.fsync(out);
                }
                final int sid = id;
                Intent cb = new Intent(ACTION_RESULT).setPackage(getPackageName()).putExtra("sid", id);
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pend = PendingIntent.getBroadcast(ApkInstallActivity.this, id, cb, fl);
                s.commit(pend.getIntentSender());
                s.close();
                ui.post(new Runnable() { public void run() { sessionId = sid; setState(State.CONFIRM); } });
            } catch (InterruptedException e) {
                abandon(pi, s, id);
                ui.post(new Runnable() { public void run() { if (!isFinishing()) setState(State.READY); } });
            } catch (final Throwable e) {
                abandon(pi, s, id);
                ui.post(new Runnable() { public void run() {
                    if (isFinishing()) return;
                    if (e instanceof SecurityException) {
                        // сессии запрещены прошивкой — прежний путь через системный установщик
                        legacyInstall();
                        return;
                    }
                    fail(0, "Не удалось подготовить установку.", e.getMessage());
                } });
            }
        } }).start();
    }

    private static void abandon(PackageInstaller pi, PackageInstaller.Session s, int id) {
        try { if (s != null) s.close(); } catch (Exception ignored) { }
        try { if (id >= 0) pi.abandonSession(id); } catch (Exception ignored) { }
    }

    private void progressTo(long done, long total) {
        if (state != State.COPYING || bar == null) return;
        int p = total > 0 ? (int) (done * 1000 / total) : 0;
        bar.setProgress(p);
        if (barText != null) {
            barText.setText(String.format(Locale.US, "Подготовка %d%%  ·  %s из %s", p / 10, Ui.size(done), Ui.size(total)));
        }
    }

    private final BroadcastReceiver result = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int sid = i.getIntExtra("sid", -2);
            if (sid != sessionId) return;
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            switch (st) {
                case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        try { startActivity(confirm); } catch (Exception e) { fail(st, "Окно подтверждения не открылось.", e.getMessage()); }
                    }
                    break;
                }
                case PackageInstaller.STATUS_SUCCESS:
                    installedCount++;
                    installedVersion = version;
                    installedCode = versionCode;
                    setState(State.DONE);
                    break;
                case PackageInstaller.STATUS_FAILURE_ABORTED:
                    // нажали «Отмена» в окне системы — вернуться к выбору без тревожного экрана
                    setState(State.READY);
                    toast("Установка отменена");
                    break;
                default:
                    fail(st, reason(st), msg);
            }
        }
    };

    private void fail(int status, String text, String detail) {
        errorStatus = status;
        errorText = text;
        errorDetail = detail;
        setState(State.ERROR);
    }

    private static String reason(int st) {
        switch (st) {
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return "Установка заблокирована системой магнитолы.";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return "Конфликт с уже установленной версией (другая подпись или версия новее). Удалите старую и повторите.";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "Приложение не подходит для этой магнитолы (версия Android или процессор).";
            case PackageInstaller.STATUS_FAILURE_INVALID:
                return "Файл APK повреждён или неполный.";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "Не хватает места в памяти магнитолы.";
            default:
                return "Установка не удалась.";
        }
    }

    /** Прежний путь: отдать файл системному установщику (как раньше по касанию на APK). */
    private void legacyInstall() {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(apk), APK_MIME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
            setState(State.READY);
        } catch (Exception e) {
            fail(0, "Системный установщик не открылся.", e.getMessage());
        }
    }

    private void uninstallOld() {
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)));
        } catch (Exception e) {
            toast("Не удалось открыть удаление: " + e.getMessage());
        }
    }

    private void open(Intent launch) {
        try { startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { toast("Не удалось открыть: " + e.getMessage()); }
    }

    private void next() {
        if (index + 1 >= queue.size()) { finish(); return; }
        index++;
        loadCurrent();
    }

    // ================================================================ мелочи

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private int dp(float v) { return Ui.dp(this, v); }
}
