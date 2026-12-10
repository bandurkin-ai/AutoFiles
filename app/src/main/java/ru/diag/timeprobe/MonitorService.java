package ru.diag.timeprobe;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.OnNmeaMessageListener;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Фоновый мониторинг. Ловит каждый прыжок системного времени и сохраняет контекст:
 *  - откуда и куда прыгнуло время, через сколько секунд после загрузки;
 *  - системные broadcast'ы TIME_SET / TIMEZONE_CHANGED;
 *  - время со спутников (Location.getTime и NMEA RMC/ZDA) для сравнения;
 *  - строки logcat вокруг прыжка (если выдано READ_LOGS) — по ним видно процесс, который поставил 2021.
 *
 * Прыжок определяется по смещению (currentTimeMillis - elapsedRealtime): elapsedRealtime монотонно
 * и не меняется при установке часов, поэтому любое изменение смещения = кто-то переставил время.
 */
public class MonitorService extends Service {
    public static final String PREFS = "tp";
    public static final String KEY_ENABLED = "monitor_enabled";
    private static final String CH = "monitor";
    private static final long JUMP_THRESHOLD_MS = 2000;

    private final Handler h = new Handler(Looper.getMainLooper());
    private long lastOffset = Long.MIN_VALUE;
    private long lastGnssLog = 0;
    private int jumps = 0;

    private final ArrayDeque<String> nmeaRing = new ArrayDeque<>();
    private final ArrayDeque<String> logRing = new ArrayDeque<>();
    private volatile boolean running;
    private Process logcatProc;
    private LocationManager lm;

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
    }

    /** При LOCKED_BOOT_COMPLETED обычные SharedPreferences ещё зашифрованы. */
    public static boolean isEnabledSafe(Context c) {
        try { return isEnabled(c); } catch (Throwable e) { return false; }
    }

    public static void start(Context c) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply();
        Intent i = new Intent(c, MonitorService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void stop(Context c) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply();
        c.stopService(new Intent(c, MonitorService.class));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotification("Мониторинг времени запущен"));
        if (running) return START_STICKY;
        running = true;

        Store.log(this, "МОНИТОРИНГ СТАРТ. Системное время: " + Store.stamp(System.currentTimeMillis())
                + (Probe.yearOf(System.currentTimeMillis()) == 2021 ? "  (2021!)" : "")
                + "; READ_LOGS=" + Probe.hasReadLogs(this));

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_DATE_CHANGED);
        registerReceiver(timeReceiver, f);

        h.post(tick);
        startGnss();
        startLogcatStream();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        h.removeCallbacksAndMessages(null);
        try { unregisterReceiver(timeReceiver); } catch (Exception ignored) { }
        stopGnss();
        if (logcatProc != null) logcatProc.destroy();
        Store.log(this, "МОНИТОРИНГ СТОП");
        super.onDestroy();
    }

    // ---------------------------------------------------------------- прыжки времени

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long offset = System.currentTimeMillis() - SystemClock.elapsedRealtime();
            if (lastOffset != Long.MIN_VALUE && Math.abs(offset - lastOffset) > JUMP_THRESHOLD_MS) {
                onJump(lastOffset, offset);
            }
            lastOffset = offset;
            if (running) h.postDelayed(this, 1000);
        }
    };

    private void onJump(long oldOffset, long newOffset) {
        jumps++;
        long up = SystemClock.elapsedRealtime();
        long from = oldOffset + up, to = newOffset + up;
        long deltaS = (newOffset - oldOffset) / 1000;
        String msg = String.format(Locale.US, "ПРЫЖОК ВРЕМЕНИ #%d: %s  ->  %s  (Δ %+d с = %+.1f сут)%s",
                jumps, Store.stamp(from), Store.stamp(to), deltaS, deltaS / 86400.0,
                Probe.yearOf(to) == 2021 ? "  <== ОТКАТ НА 2021" : "");
        Store.log(this, msg);
        updateNotification("Прыжков времени: " + jumps + ". Последний -> " + Store.stamp(to));

        // Контекст прыжка — в отдельный файл. Берём через 3 с, чтобы в logcat успели попасть строки.
        final String header = msg;
        h.postDelayed(new Runnable() {
            @Override public void run() { saveJumpContext(header); }
        }, 3000);
    }

    private void saveJumpContext(final String header) {
        new Thread(new Runnable() {
            @Override public void run() {
                StringBuilder sb = new StringBuilder();
                sb.append(header).append("\n\n");
                sb.append(Probe.verdictHints(MonitorService.this)).append('\n');
                sb.append(Probe.rtc()).append('\n');
                sb.append("## Последние NMEA (время спутников)\n");
                synchronized (nmeaRing) { for (String s : nmeaRing) sb.append(s).append('\n'); }
                sb.append("\n## Поток logcat перед прыжком (последние строки, все теги)\n");
                synchronized (logRing) { for (String s : logRing) sb.append(s).append('\n'); }
                if (Probe.hasReadLogs(MonitorService.this)) {
                    sb.append("\n## logcat -d, отфильтровано по времени\n").append(Logcat.snapshotFiltered(500));
                } else {
                    sb.append("\n(READ_LOGS не выдано — logcat недоступен. adb shell pm grant ru.diag.timeprobe android.permission.READ_LOGS)\n");
                }
                java.io.File file = Store.write(MonitorService.this, "jump_" + Store.fileStamp() + ".txt", sb.toString());
                Store.log(MonitorService.this, "  контекст прыжка сохранён: " + (file != null ? file.getName() : "ошибка записи"));
            }
        }).start();
    }

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String extra = "";
            if (i.getExtras() != null) {
                StringBuilder sb = new StringBuilder();
                for (String k : i.getExtras().keySet()) sb.append(k).append('=').append(i.getExtras().get(k)).append(' ');
                extra = sb.toString().trim();
            }
            Store.log(c, "broadcast " + i.getAction() + "  -> системное время " + Store.stamp(System.currentTimeMillis())
                    + "  tz=" + java.util.TimeZone.getDefault().getID() + (extra.isEmpty() ? "" : "  extras: " + extra));
        }
    };

    // ---------------------------------------------------------------- GNSS

    @SuppressLint("MissingPermission")
    private void startGnss() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Store.log(this, "GNSS: нет разрешения на геолокацию, сравнение со спутниками отключено");
            return;
        }
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (lm == null) return;
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5000, 0, locListener, Looper.getMainLooper());
            if (Build.VERSION.SDK_INT >= 24) lm.addNmeaListener(nmeaListener, h);
            Store.log(this, "GNSS: подписка оформлена");
        } catch (Throwable e) {
            Store.log(this, "GNSS: ошибка подписки " + e);
        }
    }

    private void stopGnss() {
        if (lm == null) return;
        try { lm.removeUpdates(locListener); } catch (Throwable ignored) { }
        try { if (Build.VERSION.SDK_INT >= 24) lm.removeNmeaListener(nmeaListener); } catch (Throwable ignored) { }
    }

    private final LocationListener locListener = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            long now = System.currentTimeMillis();
            long diff = (now - l.getTime()) / 1000;
            long upNow = SystemClock.elapsedRealtime();
            if (upNow - lastGnssLog > 60_000 || Math.abs(diff) > 5) {
                lastGnssLog = upNow;
                Store.log(MonitorService.this, "GNSS fix: время спутников " + Store.stamp(l.getTime())
                        + "; системное минус спутники = " + diff + " с" + (Math.abs(diff) > 86400 ? "  <== системное время неверно" : ""));
            }
        }
        @Override public void onStatusChanged(String p, int s, Bundle b) { }
        @Override public void onProviderEnabled(String p) { Store.log(MonitorService.this, "GNSS провайдер включён: " + p); }
        @Override public void onProviderDisabled(String p) { Store.log(MonitorService.this, "GNSS провайдер выключен: " + p); }
    };

    private final OnNmeaMessageListener nmeaListener = new OnNmeaMessageListener() {
        @Override public void onNmeaMessage(String msg, long ts) {
            if (msg == null) return;
            if (msg.length() > 6 && (msg.startsWith("RMC", 3) || msg.startsWith("ZDA", 3))) {
                synchronized (nmeaRing) {
                    nmeaRing.addLast("up=" + SystemClock.elapsedRealtime() / 1000 + "s " + msg.trim());
                    while (nmeaRing.size() > 30) nmeaRing.removeFirst();
                }
            }
        }
    };

    // ---------------------------------------------------------------- поток logcat

    private void startLogcatStream() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    boolean viaSu = false;
                    if (!Probe.hasReadLogs(MonitorService.this)) {
                        String g = MainActivity.tryRootGrant(MonitorService.this);
                        Store.log(MonitorService.this, "logcat: READ_LOGS не было, попытка через su: " + g);
                        if (!Probe.hasReadLogs(MonitorService.this)) {
                            if (Sh.hasSu() && Sh.hasRootNow()) {
                                viaSu = true;
                            } else {
                                Store.log(MonitorService.this, "logcat: нет READ_LOGS и root, видим только прыжки без источника");
                                return;
                            }
                        }
                    }
                    // -T 1: только новые строки, начиная с текущего момента
                    String lc = "logcat -v threadtime -b main -b system -b events -T 1";
                    logcatProc = (viaSu
                            ? new ProcessBuilder("su", "-c", lc)
                            : new ProcessBuilder("logcat", "-v", "threadtime", "-b", "main", "-b", "system", "-b", "events", "-T", "1"))
                            .redirectErrorStream(true).start();
                    BufferedReader r = new BufferedReader(new InputStreamReader(logcatProc.getInputStream()));
                    String l;
                    Store.log(MonitorService.this, "logcat: поток запущен");
                    while (running && (l = r.readLine()) != null) {
                        synchronized (logRing) {
                            logRing.addLast(l);
                            while (logRing.size() > 400) logRing.removeFirst();
                        }
                        if (Logcat.INTERESTING.matcher(l).find()) {
                            Store.append(MonitorService.this, "logcat_time.log",
                                    "up=" + SystemClock.elapsedRealtime() / 1000 + "s | " + l + "\n");
                        }
                    }
                } catch (Exception e) {
                    Store.log(MonitorService.this, "logcat: поток прерван " + e);
                }
            }
        }, "logcat-stream").start();
    }

    // ---------------------------------------------------------------- уведомление

    private Notification buildNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm != null && nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(new NotificationChannel(CH, "Мониторинг времени", NotificationManager.IMPORTANCE_LOW));
            }
            b = new Notification.Builder(this, CH);
        } else {
            b = new Notification.Builder(this);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return b.setContentTitle("TimeProbe").setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentIntent(pi).setOngoing(true).build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(1, buildNotification(text));
    }
}
