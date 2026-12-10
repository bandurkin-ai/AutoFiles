package ru.diag.timeprobe;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Куда пишутся журналы.
 *
 * Одна «сессия» = один запуск процесса приложения (открыли приложение или мониторинг стартовал после загрузки).
 * На каждую сессию создаётся новая пронумерованная папка, и журнал пишется ОДНОВРЕМЕННО:
 *   <корень флешки>/Logs/<N>/          (каждая вставленная флешка)
 *   /sdcard/Download/Logs/<N>/          (память магнитолы)
 * N = наибольший номер среди уже существующих папок в Logs + 1 (пустая Logs -> 1).
 *
 * В корень флешки Android 11 пускает только приложения с доступом «ко всем файлам»
 * (MANAGE_EXTERNAL_STORAGE, см. Access). Без него запись на флешку идёт в
 * <флешка>/Android/data/<пакет>/files/Logs/<N>, и это видно в статусе.
 *
 * Каждая строка журнала содержит и системное время, и время с загрузки (elapsedRealtime):
 * системному времени здесь верить нельзя, оно как раз и прыгает.
 */
public final class Store {
    private Store() {}

    private static final Charset UTF8 = Charset.forName("UTF-8");

    /** База Logs -> папка сессии в ней. */
    private static final Map<String, File> sessionDirs = new LinkedHashMap<>();
    private static final Map<String, String> notes = new LinkedHashMap<>();
    private static int sessionNo = -1;
    private static List<File> cached;
    private static long cachedAt;

    // ---------------------------------------------------------------- тома

    /** Корни подключённых флешек / SD-карт. */
    public static List<File> usbRoots(Context c) {
        LinkedHashMap<String, File> out = new LinkedHashMap<>();
        StorageManager sm = (StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
        if (sm != null && Build.VERSION.SDK_INT >= 30) {
            try {
                for (StorageVolume v : sm.getStorageVolumes()) {
                    File d = v.getDirectory();
                    if (v.isRemovable() && d != null && Environment.MEDIA_MOUNTED.equals(v.getState())) {
                        out.put(d.getAbsolutePath(), d);
                    }
                }
            } catch (Throwable ignored) { }
        }
        try {
            for (File app : c.getExternalFilesDirs(null)) {
                if (app == null || app.getAbsolutePath().startsWith("/storage/emulated")) continue;
                File root = new File(volumeRoot(app));
                out.put(root.getAbsolutePath(), root);
            }
        } catch (Throwable ignored) { }
        File[] st = new File("/storage").listFiles();
        if (st != null) for (File v : st) {
            String n = v.getName();
            if (n.equals("emulated") || n.equals("self") || !v.isDirectory()) continue;
            out.put(v.getAbsolutePath(), v);
        }
        return new ArrayList<>(out.values());
    }

    public static String volumeLabel(Context c, File root) {
        try {
            StorageManager sm = (StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
            if (sm != null && Build.VERSION.SDK_INT >= 24) {
                StorageVolume v = sm.getStorageVolume(root);
                if (v != null && v.getDescription(c) != null) return v.getDescription(c);
            }
        } catch (Throwable ignored) { }
        return "Флешка " + root.getName();
    }

    static String volumeRoot(File appDir) {
        String p = appDir.getAbsolutePath();
        int i = p.indexOf("/Android/data/");
        return i > 0 ? p.substring(0, i) : p;
    }

    public static File downloads() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    }

    /** Базовые папки Logs, куда сейчас можно писать. Первая — основная (флешка, если есть). */
    private static List<File> bases(Context c) {
        List<File> out = new ArrayList<>();
        for (File root : usbRoots(c)) {
            File logs = new File(root, "Logs");
            if (canWrite(logs)) {
                out.add(logs);
                notes.put(logs.getAbsolutePath(), "корень флешки");
            } else {
                // нет доступа к корню флешки: пишем в папку приложения на флешке
                File app = new File(root, "Android/data/" + c.getPackageName() + "/files/Logs");
                if (canWrite(app)) {
                    out.add(app);
                    notes.put(app.getAbsolutePath(), "НЕТ доступа к корню флешки, пишу в папку приложения");
                }
            }
        }
        File dl = new File(downloads(), "Logs");
        if (canWrite(dl)) {
            out.add(dl);
            notes.put(dl.getAbsolutePath(), "память магнитолы");
        }
        if (out.isEmpty()) {
            File own = c.getExternalFilesDir("Logs");
            if (own != null && canWrite(own)) out.add(own);
            else out.add(new File(c.getFilesDir(), "Logs"));
        }
        return out;
    }

    private static int maxNumber(File logs) {
        int max = 0;
        String[] l = logs.list();
        if (l != null) for (String s : l) {
            try { max = Math.max(max, Integer.parseInt(s.trim())); } catch (NumberFormatException ignored) { }
        }
        return max;
    }

    /** Все папки текущей сессии (обновляются раз в 5 с: флешку можно вставить на ходу). */
    public static synchronized List<File> dirs(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (cached != null && now - cachedAt < 5000) return cached;
        List<File> bs = bases(c);
        if (sessionNo < 0) {
            int max = 0;
            for (File b : bs) max = Math.max(max, maxNumber(b));
            sessionNo = max + 1;
        }
        List<File> out = new ArrayList<>();
        for (File b : bs) {
            String k = b.getAbsolutePath();
            File d = sessionDirs.get(k);
            if (d == null) {
                // новая база (например, вставили флешку): номер сессии, если он там свободен
                File want = new File(b, String.valueOf(sessionNo));
                String[] inside = want.list();
                if (want.exists() && inside != null && inside.length > 0) want = new File(b, String.valueOf(maxNumber(b) + 1));
                d = want;
                if (!d.isDirectory()) d.mkdirs();
                sessionDirs.put(k, d);
                appendTo(d, "journal.log", line("СЕССИЯ " + d.getName() + " начата. Папка: " + d.getAbsolutePath()
                        + " (" + notes.get(k) + ")") + "\n");
            }
            if (d.isDirectory()) out.add(d);
        }
        cached = out;
        cachedAt = now;
        return out;
    }

    /** Основная папка сессии (флешка, если доступна). */
    public static File dir(Context c) {
        List<File> d = dirs(c);
        return d.isEmpty() ? c.getFilesDir() : d.get(0);
    }

    public static String status(Context c) {
        StringBuilder sb = new StringBuilder("Сессия " + sessionNo + ", журналы пишутся в:");
        for (File d : dirs(c)) {
            File base = d.getParentFile();
            sb.append("\n  ").append(d.getAbsolutePath());
            String n = base != null ? notes.get(base.getAbsolutePath()) : null;
            if (n != null) sb.append("  (").append(n).append(")");
        }
        if (usbRoots(c).isEmpty()) sb.append("\n  флешка не найдена");
        return sb.toString();
    }

    static boolean canWrite(File d) {
        try {
            if (!d.isDirectory() && !d.mkdirs()) return false;
            File probe = new File(d, ".w");
            try (OutputStream o = new FileOutputStream(probe, false)) { o.write('1'); }
            probe.delete();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Старые места, куда писали прошлые версии TimeProbe. */
    public static List<File> legacyDirs(Context c) {
        List<File> out = new ArrayList<>();
        out.add(new File(downloads(), "TimeProbe"));
        File own = c.getExternalFilesDir(null);
        if (own != null) out.add(own);
        for (File r : usbRoots(c)) {
            out.add(new File(r, "TimeProbe"));
            out.add(new File(r, "Android/data/ru.diag.timeprobe/files"));
        }
        return out;
    }

    /** Скопировать файлы (без подпапок) из одной папки в другую. */
    public static String copyAll(File from, File to) {
        File[] fs = from.listFiles();
        if (fs == null) return "";
        int n = 0;
        StringBuilder sb = new StringBuilder();
        for (File f : fs) {
            if (!f.isFile() || f.getName().equals(".w")) continue;
            if (!to.isDirectory() && !to.mkdirs()) return "не удалось создать " + to + "\n";
            File dst = new File(to, f.getName());
            try (InputStream in = new FileInputStream(f); OutputStream out = new FileOutputStream(dst, false)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                n++;
            } catch (Exception e) {
                sb.append("ошибка ").append(f.getName()).append(": ").append(e.getMessage()).append('\n');
            }
        }
        if (n > 0) sb.append("скопировано ").append(n).append(" файлов: ").append(from).append(" -> ").append(to).append('\n');
        return sb.toString();
    }

    // ---------------------------------------------------------------- запись

    public static String stamp(long wallMs) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(new Date(wallMs));
    }

    public static String fileStamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date())
                + "_up" + (SystemClock.elapsedRealtime() / 1000);
    }

    /** Строка журнала: [wall | up=секунды с загрузки] текст */
    public static String line(String msg) {
        long up = SystemClock.elapsedRealtime();
        return "[" + stamp(System.currentTimeMillis()) + " | up=" + String.format(Locale.US, "%.3f", up / 1000.0) + "s] " + msg;
    }

    public static synchronized void log(Context c, String msg) {
        append(c, "journal.log", line(msg) + "\n");
    }

    public static synchronized void append(Context c, String name, String text) {
        for (File d : dirs(c)) appendTo(d, name, text);
    }

    private static void appendTo(File d, String name, String text) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(d, name), true), UTF8)) {
            w.write(text);
        } catch (Exception ignored) { }
    }

    /** Записать файл во все папки сессии. Возвращает основной. */
    public static File write(Context c, String name, String text) {
        File first = null;
        for (File d : dirs(c)) {
            File f = new File(d, name);
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f, false), UTF8)) {
                w.write(text);
                if (first == null) first = f;
            } catch (Exception ignored) { }
        }
        return first;
    }
}
