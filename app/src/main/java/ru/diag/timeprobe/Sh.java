package ru.diag.timeprobe;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/** Запуск команд оболочки. Только чтение, ничего не пишем в систему. */
public final class Sh {
    private Sh() {}

    public static String run(long timeoutMs, String... cmd) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            p = pb.start();
            final StringBuilder sb = new StringBuilder();
            final Process fp = p;
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(fp.getInputStream()))) {
                        String s;
                        while ((s = r.readLine()) != null) {
                            synchronized (sb) {
                                if (sb.length() < 8_000_000) sb.append(s).append('\n');
                            }
                        }
                    } catch (Exception ignored) { }
                }
            });
            t.start();
            boolean done = waitFor(p, timeoutMs);
            if (!done) p.destroy();
            t.join(1000);
            synchronized (sb) {
                if (!done) sb.append("[таймаут ").append(timeoutMs).append(" мс]\n");
                return sb.toString();
            }
        } catch (Exception e) {
            return "[ошибка запуска " + android.text.TextUtils.join(" ", cmd) + ": " + e + "]\n";
        } finally {
            if (p != null) try { p.destroy(); } catch (Exception ignored) { }
        }
    }

    private static boolean waitFor(Process p, long ms) throws InterruptedException {
        if (android.os.Build.VERSION.SDK_INT >= 26) return p.waitFor(ms, TimeUnit.MILLISECONDS);
        long end = System.nanoTime() + ms * 1_000_000L;
        while (System.nanoTime() < end) {
            try { p.exitValue(); return true; } catch (IllegalThreadStateException e) { Thread.sleep(50); }
        }
        return false;
    }

    public static String sh(String script) {
        return run(20_000, "sh", "-c", script);
    }

    /** Выполнить от root, если есть su. */
    public static String su(String script, long timeoutMs) {
        return run(timeoutMs, "su", "-c", script);
    }

    public static boolean hasSu() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/debug_ramdisk/su", "/data/adb/magisk/su"};
        for (String s : paths) if (new File(s).exists()) return true;
        String out = run(3000, "sh", "-c", "command -v su");
        return out.trim().startsWith("/");
    }

    public static boolean hasRootNow() {
        String out = su("id", 15_000);
        return out.contains("uid=0");
    }

    public static String cat(String path) {
        try {
            File f = new File(path);
            if (!f.exists()) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(f)))) {
                String s;
                int n = 0;
                while ((s = r.readLine()) != null && n++ < 200) sb.append(s).append('\n');
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "[нет доступа: " + e.getClass().getSimpleName() + "]";
        }
    }
}
