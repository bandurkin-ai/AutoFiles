package ru.diag.timeprobe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import android.text.TextUtils;

public class MainActivity extends Activity {
    private TextView out;
    private TextView status;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String lastReport = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = dp(8);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, 0, 0, pad);
        root.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(row);
        root.addView(hs);

        addBtn(row, "Доступ к флешке", new Runnable() { public void run() { requestAccess(); } });
        addBtn(row, "Старые журналы", new Runnable() { public void run() { copyLegacy(); } });
        addBtn(row, "adb по Wi-Fi", new Runnable() { public void run() { adbWifi(); } });
        addBtn(row, "1. Снимок",new Runnable() { public void run() { snapshot(); } });
        addBtn(row, "2. Мониторинг: старт", new Runnable() { public void run() { startMonitor(); } });
        addBtn(row, "Стоп", new Runnable() { public void run() { MonitorService.stop(MainActivity.this); refreshStatus(); } });
        addBtn(row, "3. Журнал", new Runnable() { public void run() { showJournal(); } });
        addBtn(row, "4. Logcat (время)", new Runnable() { public void run() { logcat(); } });
        addBtn(row, "5. Полный отчёт", new Runnable() { public void run() { fullReport(); } });
        addBtn(row, "Root: инфо", new Runnable() { public void run() { rootInfo(); } });
        addBtn(row, "Root: снять разделы", new Runnable() { public void run() { rootDump(); } });
        addBtn(row, "Копировать", new Runnable() { public void run() { copy(); } });

        out = new TextView(this);
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextSize(12);
        out.setTextIsSelectable(true);
        HorizontalScrollView hs2 = new HorizontalScrollView(this);
        hs2.addView(out);
        ScrollView sv = new ScrollView(this);
        sv.addView(hs2);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    android.Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        }
        Store.log(this, "приложение открыто, системное время " + Store.stamp(System.currentTimeMillis()));
        refreshStatus();
        out.setText(help());
    }

    @Override protected void onResume() { super.onResume(); refreshStatus(); }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        refreshStatus();
    }

    private void refreshStatus() {
        boolean loc = Build.VERSION.SDK_INT < 23
                || checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        status.setText("Время: " + Store.stamp(System.currentTimeMillis())
                + "\nМониторинг: " + (MonitorService.isEnabled(this) ? "ВКЛ" : "выкл")
                + "   READ_LOGS: " + (Probe.hasReadLogs(this) ? "да" : "нет")
                + "   GPS-доступ: " + (loc ? "да" : "нет")
                + "   Доступ ко всем файлам: " + (Access.hasAllFiles() ? "да" : "НЕТ")
                + "\n" + Store.status(this));
    }

    // ---------------------------------------------------------------- действия

    private void snapshot() {
        bg("Снимаю состояние…", new Job() {
            public String run() {
                String s = Probe.all(MainActivity.this);
                File f = Store.write(MainActivity.this, "snapshot_" + Store.fileStamp() + ".txt", s);
                return "Сохранено: " + (f != null ? f.getAbsolutePath() : "ошибка записи") + "\n\n" + s;
            }
        });
    }

    private void startMonitor() {
        MonitorService.start(this);
        Toast.makeText(this, "Мониторинг запущен. Теперь установите время вручную / включите GPS-синхронизацию.", Toast.LENGTH_LONG).show();
        refreshStatus();
    }

    private void showJournal() {
        bg("Читаю журнал…", new Job() {
            public String run() {
                File dir = Store.dir(MainActivity.this);
                StringBuilder sb = new StringBuilder();
                String[] files = dir.list();
                sb.append("Файлы в ").append(dir).append(":\n");
                if (files != null) { java.util.Arrays.sort(files); for (String f : files) sb.append("  ").append(f).append('\n'); }
                sb.append("\n==== journal.log (последние 300 строк) ====\n");
                sb.append(Sh.run(5000, "tail", "-n", "300", new File(dir, "journal.log").getAbsolutePath()));
                File lt = new File(dir, "logcat_time.log");
                if (lt.exists()) {
                    sb.append("\n==== logcat_time.log (последние 150 строк) ====\n");
                    sb.append(Sh.run(5000, "tail", "-n", "150", lt.getAbsolutePath()));
                }
                return sb.toString();
            }
        });
    }

    /**
     * Попробовать выдать себе READ_LOGS через su. На userdebug-сборке su часто пускает только adb shell,
     * тогда вернётся отказ. Выдача вступает в силу после перезапуска процесса приложения.
     */
    static String tryRootGrant(Context c) {
        if (Probe.hasReadLogs(c)) return "уже выдано";
        if (!Sh.hasSu()) return "su не найден";
        String out = Sh.su("pm grant " + c.getPackageName() + " android.permission.READ_LOGS && echo GRANT_OK; id", 20_000);
        return out.contains("GRANT_OK") ? "выдано (перезапустите приложение)" : "отказ: " + out.trim();
    }

    private void logcat() {
        if (!Probe.hasReadLogs(this) && Sh.hasSu()) {
            bg("Пробую выдать READ_LOGS через su…", new Job() {
                public String run() {
                    String r = tryRootGrant(MainActivity.this);
                    Store.log(MainActivity.this, "выдача READ_LOGS через su: " + r);
                    return "Выдача READ_LOGS через su: " + r + "\n\n"
                            + "Если выдано: закройте приложение (смахните из недавних или «Стоп» + выход) и откройте снова.\n"
                            + "Если отказ: нужен adb с ПК:\n  adb shell pm grant ru.diag.timeprobe android.permission.READ_LOGS";
                }
            });
            return;
        }
        if (!Probe.hasReadLogs(this)) {
            out.setText("READ_LOGS не выдано.\nПодключите магнитолу по adb и выполните на ПК:\n\n"
                    + "  adb shell pm grant ru.diag.timeprobe android.permission.READ_LOGS\n\n"
                    + "Затем закройте и снова откройте приложение.\n"
                    + "Без этого Android отдаёт приложению только его собственные строки журнала.");
            return;
        }
        bg("Читаю logcat…", new Job() {
            public String run() {
                String s = Logcat.snapshotFiltered(800);
                Store.write(MainActivity.this, "logcat_filtered_" + Store.fileStamp() + ".txt", s);
                return s;
            }
        });
    }

    private void fullReport() {
        bg("Собираю полный отчёт (до минуты)…", new Job() {
            public String run() {
                String stamp = Store.fileStamp();
                String snap = Probe.all(MainActivity.this);
                Store.write(MainActivity.this, "report_" + stamp + "_snapshot.txt", snap);
                Store.write(MainActivity.this, "report_" + stamp + "_getprop.txt", Probe.propsFull());
                if (Probe.hasReadLogs(MainActivity.this)) {
                    Store.write(MainActivity.this, "report_" + stamp + "_logcat_all.txt", Logcat.full());
                }
                return "Полный отчёт сохранён в " + Store.dir(MainActivity.this) + " (report_" + stamp + "_*)\n"
                        + "Папки: см. статус вверху (флешка /Logs и Download/Logs)\n\n" + snap;
            }
        });
    }

    private void rootInfo() {
        bg("Проверяю root…", new Job() {
            public String run() {
                if (!Sh.hasSu()) return "su не найден: root-функции недоступны.\nОстальные кнопки работают без root.";
                if (!Sh.hasRootNow()) return "su есть, но root не выдан (откажите/разрешите в менеджере root и повторите).";
                String s = RootProbe.info();
                Store.write(MainActivity.this, "root_info_" + Store.fileStamp() + ".txt", s);
                return s;
            }
        });
    }

    private void rootDump() {
        new AlertDialog.Builder(this)
                .setTitle("Снять служебные разделы")
                .setMessage("Нужен root. Разделы только ЧИТАЮТСЯ (dd if=раздел of=файл) и сохраняются в папку приложения. "
                        + "В чип ничего не пишется. Берутся только небольшие служебные разделы (persist, misc, devinfo и т.п., до 128 МБ). "
                        + "Займёт несколько минут. Продолжить?")
                .setPositiveButton("Снять", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        bg("Снимаю разделы…", new Job() {
                            public String run() {
                                if (!Sh.hasSu() || !Sh.hasRootNow()) return "Root недоступен.";
                                String s = RootProbe.dumpPartitions(MainActivity.this);
                                Store.append(MainActivity.this, "journal.log", Store.line("снятие разделов:\n" + s) + "\n");
                                return s;
                            }
                        });
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    /** Включить adb по сети (порт 5555) через su и показать IP магнитолы. */
    private void adbWifi() {
        bg("Включаю adb по Wi-Fi…", new Job() {
            public String run() {
                StringBuilder sb = new StringBuilder();
                if (!Sh.hasSu()) return "su не найден: включить adb по сети из приложения нельзя.";
                String out = Sh.su("setprop service.adb.tcp.port 5555; stop adbd; start adbd; sleep 2; "
                        + "echo PORT=$(getprop service.adb.tcp.port); echo ADBD=$(getprop init.svc.adbd); "
                        + "grep -i ':15B3' /proc/net/tcp /proc/net/tcp6 2>/dev/null | head -2; id", 30_000);
                boolean ok = out.contains("PORT=5555") && out.contains("uid=0");
                List<String> ips = ipAddresses();
                if (ok) {
                    sb.append("adb по Wi-Fi включён (порт 5555).\n\n");
                    if (ips.isEmpty()) {
                        sb.append("IP-адрес не найден: магнитола не подключена к сети. Подключите Wi-Fi и нажмите кнопку ещё раз.\n");
                    } else {
                        sb.append("На ПК (в той же сети Wi-Fi) выполните:\n\n");
                        for (String ip : ips) sb.append("  adb connect ").append(ip).append(":5555\n");
                        sb.append("  adb devices\n");
                    }
                    sb.append("\nДействует до перезагрузки магнитолы. Выключить сейчас:\n  adb shell setprop service.adb.tcp.port -1\n");
                } else {
                    sb.append("Не получилось: su не пустил приложение (на userdebug-сборке su часто разрешён только из adb).\n");
                    sb.append("IP магнитолы: ").append(ips.isEmpty() ? "нет сети" : TextUtils.join(", ", ips)).append('\n');
                }
                sb.append("\n--- ответ su ---\n").append(out.trim());
                Store.log(MainActivity.this, "adb по Wi-Fi: " + (ok ? "включён " + ips : "не удалось"));
                return sb.toString();
            }
        });
    }

    /** IPv4-адреса активных сетевых интерфейсов (кроме loopback). */
    private static List<String> ipAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        // Wi-Fi первым: его адрес и нужен для adb connect
                        if (ni.getName().startsWith("wlan")) out.add(0, a.getHostAddress()); else out.add(a.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private void requestAccess() {
        Access.request(this, new Runnable() { public void run() { refreshStatus(); } });
    }

    /** Скопировать журналы прошлых версий (старые места) в текущую сессию, в подпапку old. */
    private void copyLegacy() {
        bg("Ищу старые журналы…", new Job() {
            public String run() {
                StringBuilder sb = new StringBuilder();
                for (File dst : Store.dirs(MainActivity.this)) {
                    for (File s : Store.legacyDirs(MainActivity.this)) {
                        if (!s.isDirectory()) continue;
                        sb.append(Store.copyAll(s, new File(dst, "old_" + s.getAbsolutePath().replaceAll("[^A-Za-z0-9]+", "_"))));
                    }
                }
                return sb.length() == 0 ? "Старых журналов не найдено." : sb.toString();
            }
        });
    }

    private void copy() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("TimeProbe", out.getText()));
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- служебное

    interface Job { String run(); }

    private void bg(String wait, final Job job) {
        out.setText(wait);
        new Thread(new Runnable() {
            @Override public void run() {
                String r;
                try { r = job.run(); } catch (Throwable e) { r = "Ошибка: " + e; }
                lastReport = r;
                final String fr = r;
                ui.post(new Runnable() { @Override public void run() { out.setText(fr); refreshStatus(); } });
            }
        }).start();
    }

    private void addBtn(LinearLayout row, String text, final Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        row.addView(b);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private static String help() {
        return "TimeProbe — поиск источника отката времени на 2021\n\n"
             + "Журналы пишутся сразу в два места, новая папка на каждый запуск:\n"
             + "  <флешка>/Logs/<номер>  и  Download/Logs/<номер> в памяти магнитолы.\n"
             + "Для корня флешки нужен «Доступ к флешке». Журналы прошлых версий: «Старые журналы».\n\n"
             + "Порядок работы:\n"
             + " 1. «Снимок» — время, RTC, дата сборки образа, данные чипа памяти,\n"
             + "    список приложений с правом менять время.\n"
             + " 2. «Мониторинг: старт», затем в настройках магнитолы:\n"
             + "    а) выключить GPS-синхронизацию и поставить время вручную;\n"
             + "    б) включить GPS-синхронизацию;\n"
             + "    в) выключить и включить зажигание.\n"
             + "    Каждый прыжок времени попадает в журнал и в файл jump_*.txt.\n"
             + " 3. «Журнал» — посмотреть, что поймано.\n"
             + " 4. Для имени процесса, который ставит 2021, нужен logcat:\n"
             + "    adb shell pm grant ru.diag.timeprobe android.permission.READ_LOGS\n"
             + " 5. «Полный отчёт» — всё в файлы, забрать папку на ПК.\n\n"
             + "Приложение ничего не меняет в системе и не пишет в чип памяти.\n";
    }
}
