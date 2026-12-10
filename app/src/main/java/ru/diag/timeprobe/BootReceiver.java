package ru.diag.timeprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * Фиксирует, какое время стоит сразу после загрузки (главный вопрос: 2021 уже при старте или
 * появляется позже), и перезапускает мониторинг. Также ловит TIME_SET, даже если мониторинг не запущен.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = String.valueOf(i.getAction());
        try {
            long now = System.currentTimeMillis();
            if (a.endsWith("TIME_SET") || a.endsWith("TIMEZONE_CHANGED")) {
                Store.log(c, "[receiver] " + a + " -> " + Store.stamp(now)
                        + (Probe.yearOf(now) == 2021 ? "  <== 2021" : ""));
                return;
            }
            String rtc = Sh.cat("/sys/class/rtc/rtc0/since_epoch");
            String rtcStr = rtc;
            try { if (rtc != null) rtcStr = Store.stamp(Long.parseLong(rtc.trim()) * 1000L); } catch (Exception ignored) { }
            Store.log(c, "ЗАГРУЗКА (" + a + "): системное время " + Store.stamp(now)
                    + (Probe.yearOf(now) == 2021 ? " <== 2021 уже при старте" : "")
                    + "; up=" + SystemClock.elapsedRealtime() / 1000 + "s; RTC0=" + rtcStr
                    + "; сборка образа=" + Store.stamp(android.os.Build.TIME));
        } catch (Throwable ignored) {
            // В режиме Direct Boot внешнее хранилище может быть ещё недоступно
        }
        if (a.endsWith("BOOT_COMPLETED") || a.endsWith("QUICKBOOT_POWERON")) {
            if (MonitorService.isEnabledSafe(c)) {
                try { MonitorService.start(c); } catch (Throwable ignored) { }
            }
        }
    }
}
