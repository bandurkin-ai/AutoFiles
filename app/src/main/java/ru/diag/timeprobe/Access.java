package ru.diag.timeprobe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

/**
 * Доступ «ко всем файлам» (MANAGE_EXTERNAL_STORAGE). Без него Android 11 не даёт писать в корень флешки.
 * Пробуем по очереди: экран настроек Android -> su -> подсказка с командой adb.
 */
public final class Access {
    private Access() {}

    public static boolean hasAllFiles() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return true;
    }

    public static String adbCommand(Context c) {
        return "adb shell appops set --uid " + c.getPackageName() + " MANAGE_EXTERNAL_STORAGE allow";
    }

    /** Попытка выдать доступ через su. Возвращает true, если получилось. */
    public static boolean trySu(Context c) {
        if (!Sh.hasSu()) return false;
        String out = Sh.su("appops set --uid " + c.getPackageName() + " MANAGE_EXTERNAL_STORAGE allow; "
                + "appops set " + c.getPackageName() + " MANAGE_EXTERNAL_STORAGE allow; echo DONE", 20_000);
        return out.contains("DONE") && hasAllFiles();
    }

    /** Запросить доступ. Вызывать из UI-потока. */
    public static void request(final Activity a, final Runnable after) {
        if (hasAllFiles()) { if (after != null) after.run(); return; }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + a.getPackageName())));
                return;
            } catch (Throwable ignored) { }
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                return;
            } catch (Throwable ignored) { }
        }
        // Экрана настроек нет (часто на магнитолах) — пробуем su в фоне
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = trySu(a);
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (ok) { if (after != null) after.run(); return; }
                        new AlertDialog.Builder(a)
                                .setTitle("Нужен доступ к флешке")
                                .setMessage("На магнитоле нет экрана выдачи доступа «ко всем файлам», а su не сработал.\n\n"
                                        + "Подключите ПК по adb и выполните один раз:\n\n" + adbCommand(a)
                                        + "\n\nПосле этого перезапустите приложение. До этого журналы на флешке пишутся в "
                                        + "Android/data/" + a.getPackageName() + "/files/Logs, а в памяти — в Download/Logs.")
                                .setPositiveButton("Понятно", null)
                                .show();
                    }
                });
            }
        }).start();
    }
}
