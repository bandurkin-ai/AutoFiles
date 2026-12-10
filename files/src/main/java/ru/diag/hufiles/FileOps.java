package ru.diag.hufiles;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * Файловые операции. Работают в фоновом потоке; конфликты имён решает вызывающий (диалог в UI).
 */
final class FileOps {

    static final int REPLACE = 1, SKIP = 2, KEEP_BOTH = 3, CANCEL = 4;

    interface Listener {
        /** Файл/папка с таким именем уже есть. Вернуть REPLACE / SKIP / KEEP_BOTH / CANCEL. */
        int onConflict(File src, File dst);
        void onProgress(String name, long done, long total);
    }

    static final class Result {
        int ok, skipped, failed;
        final StringBuilder errors = new StringBuilder();
        boolean cancelled;
        void fail(File f, String why) { failed++; if (errors.length() < 2000) errors.append(f.getName()).append(": ").append(why).append('\n'); }
    }

    private final Listener l;
    private volatile boolean cancel;
    private long total, done;
    private int remembered;   // решение «для всех», 0 = не задано

    FileOps(Listener l) { this.l = l; }

    void cancel() { cancel = true; }
    void rememberChoice(int choice) { remembered = choice; }

    static long sizeOf(File f) {
        if (f.isFile()) return f.length();
        long s = 0;
        File[] k = f.listFiles();
        if (k != null) for (File x : k) s += sizeOf(x);
        return s;
    }

    Result copy(List<File> src, File destDir, boolean move) {
        Result r = new Result();
        total = 0; done = 0;
        for (File f : src) total += sizeOf(f);
        for (File f : src) {
            if (cancel) { r.cancelled = true; break; }
            if (isInside(destDir, f)) { r.fail(f, "нельзя копировать папку саму в себя"); continue; }
            File dst = new File(destDir, f.getName());
            if (dst.getAbsolutePath().equals(f.getAbsolutePath())) {
                if (move) { r.skipped++; continue; }
                dst = freeName(destDir, f.getName());        // копия в ту же папку
            } else if (dst.exists()) {
                int ch = remembered != 0 ? remembered : l.onConflict(f, dst);
                if (ch == CANCEL) { r.cancelled = true; break; }
                if (ch == SKIP) { r.skipped++; continue; }
                if (ch == KEEP_BOTH) dst = freeName(destDir, f.getName());
                if (ch == REPLACE && !(f.isDirectory() && dst.isDirectory())) {
                    if (!deleteTree(dst)) { r.fail(f, "не удалось заменить"); continue; }
                }
            }
            try {
                if (move && !dst.exists() && f.renameTo(dst)) {   // быстрый перенос в пределах одного тома
                    done += sizeOf(dst);
                    l.onProgress(f.getName(), done, total);
                    r.ok++;
                    continue;
                }
                copyTree(f, dst, r);
                if (cancel) { r.cancelled = true; break; }
                if (move) {
                    if (!deleteTree(f)) r.fail(f, "скопировано, но не удалено из исходной папки");
                }
                r.ok++;
            } catch (IOException e) {
                r.fail(f, e.getMessage() != null ? e.getMessage() : e.toString());
            }
        }
        return r;
    }

    private void copyTree(File src, File dst, Result r) throws IOException {
        if (cancel) return;
        if (src.isDirectory()) {
            if (!dst.isDirectory() && !dst.mkdirs()) throw new IOException("не удалось создать папку " + dst.getName());
            File[] k = src.listFiles();
            if (k == null) return;
            for (File x : k) {
                File d = new File(dst, x.getName());
                if (d.exists() && x.isFile()) {
                    // конфликт внутри папки при слиянии
                    int ch = remembered != 0 ? remembered : l.onConflict(x, d);
                    if (ch == CANCEL) { cancel = true; return; }
                    if (ch == SKIP) { r.skipped++; continue; }
                    if (ch == KEEP_BOTH) d = freeName(dst, x.getName());
                }
                copyTree(x, d, r);
            }
        } else {
            File tmp = new File(dst.getParentFile(), "." + dst.getName() + ".part");
            try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel) break;
                    out.write(buf, 0, n);
                    done += n;
                    l.onProgress(src.getName(), done, total);
                }
            }
            if (cancel) { tmp.delete(); return; }
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst)) { tmp.delete(); throw new IOException("не удалось сохранить"); }
            dst.setLastModified(src.lastModified());
        }
    }

    static boolean deleteTree(File f) {
        if (f.isDirectory()) {
            File[] k = f.listFiles();
            if (k != null) for (File x : k) deleteTree(x);
        }
        return f.delete() || !f.exists();
    }

    static File freeName(File dir, String name) {
        String base = name, ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) { base = name.substring(0, dot); ext = name.substring(dot); }
        for (int i = 1; ; i++) {
            File f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
    }

    static boolean isInside(File dir, File maybeParent) {
        String d = dir.getAbsolutePath() + "/", p = maybeParent.getAbsolutePath() + "/";
        return maybeParent.isDirectory() && d.startsWith(p);
    }
}
