package ru.diag.hufiles;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Скрытые экраны системы: инженерное меню Desay SV, диагностика, настройки разработчика.
 * Только открывает экраны (startActivity), ничего не меняет сам.
 */
public class ScreensActivity extends Activity {

    /** Пакеты, где обычно прячутся инженерное меню, режим USB, отладка. */
    private static final Pattern PKG = Pattern.compile(
            "desaysv\\.dsvengmode|desaysv\\.dsvdiagnostic|desaysv\\.dsvsettings|desaysv\\.dsvcarsettings|desaysv\\.ivi\\.vds|desaysv\\.vehiclemonitor"
            + "|^com\\.android\\.settings$|^com\\.android\\.car\\.settings$|engmode|engineer|factory|diag|debug|qualcomm\\.qti\\.|qti\\.(logkit|qmmi|diag)",
            Pattern.CASE_INSENSITIVE);
    /** Экраны, которые стоит показать первыми. */
    private static final Pattern HOT = Pattern.compile(
            "eng|usb|adb|otg|debug|develop|wireless|factory|test|diag|hidden|mode|secret",
            Pattern.CASE_INSENSITIVE);

    private int dp(float v) { return Ui.dp(this, v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(dp(20), dp(16), dp(20), 0);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        View back = Ui.iconButton(this, "back", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { finish(); } });
        top.addView(back);
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(12), 0, 0, 0);
        t.addView(Ui.text(this, "Скрытые экраны", 20, Ui.TEXT, true));
        TextView sub = Ui.text(this, "Инженерное меню, режим USB, отладка. Ищите USB Mode / Device / OTG / ADB.", 13, Ui.TEXT_3, false);
        sub.setPadding(0, dp(4), 0, 0);
        t.addView(sub);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout save = Ui.pill(this, "list", "Сохранить список", Ui.TEXT_2, Ui.SURFACE);
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { saveAll(); } });
        top.addView(save);
        root.addView(top, new LinearLayout.LayoutParams(-1, dp(72)));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, dp(40));
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        fill(list);
    }

    private void fill(LinearLayout list) {
        PackageManager pm = getPackageManager();
        List<PackageInfo> pkgs = pm.getInstalledPackages(0);
        List<String> names = new ArrayList<>();
        for (PackageInfo p : pkgs) if (PKG.matcher(p.packageName).find()) names.add(p.packageName);
        Collections.sort(names);
        int shown = 0;
        for (String pkg : names) {
            ActivityInfo[] acts;
            try {
                acts = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES).activities;
            } catch (Exception e) { continue; }
            if (acts == null || acts.length == 0) continue;
            List<ActivityInfo> hot = new ArrayList<>(), rest = new ArrayList<>();
            for (ActivityInfo a : acts) (HOT.matcher(a.name).find() ? hot : rest).add(a);
            TextView h = Ui.text(this, pkg + "   (" + acts.length + ")", 15, Ui.ACCENT, true);
            h.setPadding(dp(4), dp(20), 0, dp(8));
            list.addView(h);
            for (ActivityInfo a : hot) { list.addView(row(a, true)); shown++; }
            for (ActivityInfo a : rest) { list.addView(row(a, false)); shown++; }
        }
        if (shown == 0) list.addView(Ui.text(this, "Подходящих экранов не найдено.", 15, Ui.TEXT_2, false));
    }

    /** Все компоненты пакетов производителя в файл: Logs/N/components_*.txt (флешка + Download). */
    private void saveAll() {
        final PackageManager pm = getPackageManager();
        new Thread(new Runnable() { public void run() {
            StringBuilder sb = new StringBuilder("==== Компоненты системных пакетов ====\n");
            Pattern p = Pattern.compile("desay|toyota|gtmc|qti|qualcomm|android\\.car|android\\.settings|vehicle|mcu|time", Pattern.CASE_INSENSITIVE);
            int flags = PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS
                    | PackageManager.GET_PROVIDERS | PackageManager.GET_PERMISSIONS | PackageManager.MATCH_DISABLED_COMPONENTS;
            List<PackageInfo> all = pm.getInstalledPackages(0);
            List<String> names = new ArrayList<>();
            for (PackageInfo pi : all) if (p.matcher(pi.packageName).find()) names.add(pi.packageName);
            Collections.sort(names);
            for (String n : names) {
                PackageInfo pi;
                try { pi = pm.getPackageInfo(n, flags); } catch (Exception e) { sb.append("\n# ").append(n).append(": ").append(e).append('\n'); continue; }
                sb.append("\n# ").append(n).append("  uid=").append(pi.applicationInfo.uid)
                        .append("  ").append(pi.applicationInfo.sourceDir).append('\n');
                if (pi.requestedPermissions != null) for (String s : pi.requestedPermissions)
                    if (s.contains("TIME") || s.contains("LOG") || s.contains("USB")) sb.append("  perm ").append(s).append('\n');
                dump(sb, "activity", pi.activities);
                dump(sb, "service ", pi.services);
                dump(sb, "receiver", pi.receivers);
                if (pi.providers != null) for (android.content.pm.ProviderInfo x : pi.providers)
                    sb.append("  provider ").append(x.name).append("  auth=").append(x.authority).append(x.exported ? "  [exported]" : "").append('\n');
            }
            final java.io.File f = ru.diag.timeprobe.Store.write(ScreensActivity.this, "components_" + ru.diag.timeprobe.Store.fileStamp() + ".txt", sb.toString());
            runOnUiThread(new Runnable() { public void run() {
                Toast.makeText(ScreensActivity.this, "Сохранено: " + (f != null ? f.getAbsolutePath() : "ошибка"), Toast.LENGTH_LONG).show();
            } });
        } }).start();
    }

    private static void dump(StringBuilder sb, String kind, android.content.pm.ComponentInfo[] arr) {
        if (arr == null) return;
        for (android.content.pm.ComponentInfo x : arr)
            sb.append("  ").append(kind).append(' ').append(x.name).append(x.exported ? "  [exported]" : "")
                    .append(x.enabled ? "" : "  [disabled]").append('\n');
    }

    private View row(final ActivityInfo a, boolean hot) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        r.setMinimumHeight(dp(56));
        r.setBackground(Ui.press(Ui.round(Ui.SURFACE, dp(12)), dp(12)));
        r.setClickable(true);
        String shortName = a.name.startsWith(a.packageName) ? a.name.substring(a.packageName.length()) : a.name;
        CharSequence label = a.loadLabel(getPackageManager());
        r.addView(Ui.text(this, (hot ? "★ " : "") + shortName, 15, a.exported ? Ui.TEXT : Ui.TEXT_3, hot));
        TextView s = Ui.text(this, label + (a.exported ? "" : "   · закрыт для других приложений, может не открыться"), 12, Ui.TEXT_3, false);
        s.setPadding(0, dp(3), 0, 0);
        r.addView(s);
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            try {
                startActivity(new Intent().setComponent(new ComponentName(a.packageName, a.name))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Toast.makeText(ScreensActivity.this, "Не открывается: " + e.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
            }
        } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        r.setLayoutParams(lp);
        return r;
    }
}
