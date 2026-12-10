package ru.diag.timeprobe;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Снимок всего, что приложение может узнать о времени и о чипе памяти без root.
 * Ничего не изменяет в системе.
 */
public final class Probe {
    private Probe() {}

    /** Ключевые слова для фильтра свойств, настроек и пакетов. */
    static final Pattern TIME_WORDS = Pattern.compile(
            "(?i)(time|date|clock|rtc|zone|tz|ntp|nitz|gnss|gps|epoch|chrono|clk)");
    static final Pattern VENDOR_WORDS = Pattern.compile(
            "(?i)(desay|dsv|sv\\.|toyota|tmc|denso|vehicle|car\\.|\\.car|can|mcu|vhal|ipc|gateway|dcm|telematic|tbox|avn|hu\\.)");

    /** Права, дающие возможность менять время или предлагать его системе. */
    static final String[] TIME_PERMS = {
            "android.permission.SET_TIME",
            "android.permission.SET_TIME_ZONE",
            "android.permission.SUGGEST_MANUAL_TIME_AND_ZONE",
            "android.permission.SUGGEST_TELEPHONY_TIME_AND_ZONE",
            "android.permission.SUGGEST_EXTERNAL_TIME",
            "android.car.permission.CAR_EPOCH_TIME",
            "android.permission.WRITE_SETTINGS",
            "android.permission.WRITE_SECURE_SETTINGS",
    };

    public static String all(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("==== TimeProbe: снимок состояния ====\n");
        sb.append(Store.line("снимок сделан")).append("\n\n");
        sb.append(verdictHints(c)).append('\n');
        sb.append(time(c)).append('\n');
        sb.append(rtc()).append('\n');
        sb.append(build()).append('\n');
        sb.append(props()).append('\n');
        sb.append(settings(c)).append('\n');
        sb.append(timePermissionHolders(c)).append('\n');
        sb.append(storageChip()).append('\n');
        sb.append(partitions()).append('\n');
        sb.append(misc(c)).append('\n');
        return sb.toString();
    }

    // ---------------------------------------------------------------- время

    static String time(Context c) {
        StringBuilder sb = new StringBuilder("## Время\n");
        long now = System.currentTimeMillis();
        long up = SystemClock.elapsedRealtime();
        sb.append("System.currentTimeMillis : ").append(now).append("  = ").append(Store.stamp(now)).append('\n');
        sb.append("Часовой пояс             : ").append(TimeZone.getDefault().getID())
                .append(" (смещение ").append(TimeZone.getDefault().getOffset(now) / 60000).append(" мин)\n");
        sb.append("elapsedRealtime          : ").append(up).append(" мс (").append(up / 1000 / 60).append(" мин с загрузки)\n");
        sb.append("uptimeMillis (без сна)   : ").append(SystemClock.uptimeMillis()).append(" мс\n");
        sb.append("Загрузка по системным ч. : ").append(Store.stamp(now - up)).append('\n');

        if (Build.VERSION.SDK_INT >= 29) {
            try {
                long g = SystemClock.currentGnssTimeClock().millis();
                sb.append("GNSS-время (system)      : ").append(Store.stamp(g)).append("  разница с системным ")
                        .append((now - g) / 1000).append(" с\n");
            } catch (Throwable e) {
                sb.append("GNSS-время (system)      : нет (").append(e.getClass().getSimpleName()).append(")\n");
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                long n = SystemClock.currentNetworkTimeClock().millis();
                sb.append("Сетевое время (NTP)      : ").append(Store.stamp(n)).append("  разница ")
                        .append((now - n) / 1000).append(" с\n");
            } catch (Throwable e) {
                sb.append("Сетевое время (NTP)      : нет (").append(e.getClass().getSimpleName()).append(")\n");
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- RTC

    static String rtc() {
        StringBuilder sb = new StringBuilder("## RTC (аппаратные часы, sysfs)\n");
        File base = new File("/sys/class/rtc");
        String[] list = base.list();
        if (list == null || list.length == 0) {
            sb.append("/sys/class/rtc недоступен или пуст\n");
        } else {
            Arrays.sort(list);
            for (String r : list) {
                String p = "/sys/class/rtc/" + r + "/";
                sb.append("[").append(r).append("]\n");
                for (String f : new String[]{"name", "date", "time", "since_epoch", "hctosys", "wakealarm", "max_user_freq", "offset"}) {
                    String v = Sh.cat(p + f);
                    if (v != null) sb.append("  ").append(f).append(" = ").append(v).append('\n');
                }
                String se = Sh.cat(p + "since_epoch");
                if (se != null) {
                    try {
                        long sec = Long.parseLong(se.trim());
                        long diff = System.currentTimeMillis() / 1000 - sec;
                        sb.append("  -> RTC = ").append(Store.stamp(sec * 1000L))
                                .append(" (RTC обычно в UTC); системное минус RTC = ").append(diff).append(" с\n");
                        if (yearOf(sec * 1000L) == 2021) sb.append("  !!! RTC показывает 2021 год\n");
                    } catch (NumberFormatException ignored) { }
                }
            }
        }
        String proc = Sh.cat("/proc/driver/rtc");
        if (proc != null) sb.append("/proc/driver/rtc:\n").append(proc).append('\n');
        return sb.toString();
    }

    // ---------------------------------------------------------------- сборка

    static String build() {
        StringBuilder sb = new StringBuilder("## Прошивка (Build)\n");
        sb.append("FINGERPRINT : ").append(Build.FINGERPRINT).append('\n');
        sb.append("DISPLAY     : ").append(Build.DISPLAY).append('\n');
        sb.append("ID          : ").append(Build.ID).append('\n');
        sb.append("INCREMENTAL : ").append(Build.VERSION.INCREMENTAL).append('\n');
        sb.append("RELEASE/SDK : ").append(Build.VERSION.RELEASE).append(" / ").append(Build.VERSION.SDK_INT).append('\n');
        if (Build.VERSION.SDK_INT >= 23) sb.append("SECURITY_PATCH: ").append(Build.VERSION.SECURITY_PATCH).append('\n');
        sb.append("BOARD/HW    : ").append(Build.BOARD).append(" / ").append(Build.HARDWARE).append('\n');
        sb.append("MANUF/MODEL : ").append(Build.MANUFACTURER).append(" / ").append(Build.MODEL).append(" / ").append(Build.PRODUCT).append('\n');
        sb.append("TYPE/TAGS   : ").append(Build.TYPE).append(" / ").append(Build.TAGS).append('\n');
        sb.append("Build.TIME  : ").append(Build.TIME).append(" = ").append(Store.stamp(Build.TIME)).append('\n');
        if (yearOf(Build.TIME) == 2021) {
            sb.append("!!! Образ системы собран в 2021 году. Android при старте не даёт времени быть раньше даты сборки\n")
              .append("    (ro.build.date.utc), поэтому при «пустых» часах время встаёт ровно на дату сборки.\n");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- getprop

    static String props() {
        String all = Sh.run(15_000, "getprop");
        StringBuilder sb = new StringBuilder("## Системные свойства (getprop), отфильтровано\n");
        List<String> with2021 = new ArrayList<>();
        for (String l : all.split("\n")) {
            if (TIME_WORDS.matcher(l).find() || l.contains("ro.build.date") || l.contains("persist.sys.timezone")
                    || l.contains("ro.boot.") || l.contains("vendor.version") || l.contains(".version.") ) {
                sb.append(l).append('\n');
            }
            if (l.contains("2021")) with2021.add(l);
        }
        sb.append("\n-- свойства, где встречается «2021» --\n");
        if (with2021.isEmpty()) sb.append("(нет)\n");
        for (String l : with2021) sb.append(l).append('\n');
        sb.append("\n(полный getprop сохраняется в отчёт отдельным файлом)\n");
        return sb.toString();
    }

    static String propsFull() {
        return Sh.run(15_000, "getprop");
    }

    // ---------------------------------------------------------------- Settings

    static String settings(Context c) {
        StringBuilder sb = new StringBuilder("## Настройки, связанные со временем\n");
        ContentResolver cr = c.getContentResolver();
        try {
            sb.append("Global.AUTO_TIME      = ").append(Settings.Global.getString(cr, Settings.Global.AUTO_TIME)).append('\n');
            sb.append("Global.AUTO_TIME_ZONE = ").append(Settings.Global.getString(cr, Settings.Global.AUTO_TIME_ZONE)).append('\n');
            sb.append("System.TIME_12_24     = ").append(Settings.System.getString(cr, Settings.System.TIME_12_24)).append('\n');
        } catch (Throwable e) {
            sb.append("ошибка чтения: ").append(e).append('\n');
        }
        for (String table : new String[]{"global", "system", "secure"}) {
            sb.append("-- ").append(table).append(" (ключи со словами time/date/gps/zone/...) --\n");
            sb.append(dumpTable(cr, table));
        }
        return sb.toString();
    }

    private static String dumpTable(ContentResolver cr, String table) {
        StringBuilder sb = new StringBuilder();
        try (Cursor cur = cr.query(Uri.parse("content://settings/" + table), new String[]{"name", "value"}, null, null, null)) {
            if (cur == null) return "  (нет доступа)\n";
            int n = 0;
            while (cur.moveToNext()) {
                String k = cur.getString(0), v = cur.getString(1);
                if (k == null) continue;
                if (TIME_WORDS.matcher(k).find() || VENDOR_WORDS.matcher(k).find() || (v != null && v.contains("2021"))) {
                    sb.append("  ").append(k).append(" = ").append(v).append('\n');
                    n++;
                }
            }
            if (n == 0) sb.append("  (подходящих ключей нет)\n");
        } catch (Throwable e) {
            sb.append("  (нет доступа: ").append(e.getClass().getSimpleName()).append(")\n");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- кто может менять время

    static String timePermissionHolders(Context c) {
        StringBuilder sb = new StringBuilder("## Приложения с правом менять время / часовой пояс\n");
        sb.append("(один из них и перезаписывает время на 2021; ищите сервисы производителя магнитолы, CAN/MCU/vehicle)\n");
        PackageManager pm = c.getPackageManager();
        List<PackageInfo> pkgs;
        try {
            pkgs = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS);
        } catch (Throwable e) {
            return sb.append("ошибка: ").append(e).append('\n').toString();
        }
        List<String> vendorPkgs = new ArrayList<>();
        for (PackageInfo pi : pkgs) {
            String name = pi.packageName;
            if (VENDOR_WORDS.matcher(name).find() || TIME_WORDS.matcher(name).find()) vendorPkgs.add(name);
            if (pi.requestedPermissions == null) continue;
            StringBuilder hit = new StringBuilder();
            for (int i = 0; i < pi.requestedPermissions.length; i++) {
                String perm = pi.requestedPermissions[i];
                for (String tp : TIME_PERMS) {
                    if (tp.equals(perm)) {
                        boolean granted = pi.requestedPermissionsFlags != null
                                && (pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                        hit.append("    ").append(perm.replace("android.permission.", "")).append(granted ? "  [ВЫДАНО]" : "  [не выдано]").append('\n');
                    }
                }
            }
            if (hit.length() > 0 && (hit.indexOf("SET_TIME") >= 0 || hit.indexOf("SUGGEST") >= 0 || hit.indexOf("EPOCH") >= 0)) {
                ApplicationInfo ai = pi.applicationInfo;
                boolean sys = ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                sb.append("* ").append(name).append("  uid=").append(ai != null ? ai.uid : -1)
                        .append(sys ? "  system" : "  user")
                        .append("  ver=").append(pi.versionName)
                        .append("  path=").append(ai != null ? ai.sourceDir : "?").append('\n')
                        .append(hit);
            }
        }
        sb.append("\n-- пакеты, похожие на сервисы производителя / времени / автомобиля --\n");
        java.util.Collections.sort(vendorPkgs);
        for (String p : vendorPkgs) sb.append("  ").append(p).append('\n');
        return sb.toString();
    }

    // ---------------------------------------------------------------- чип памяти

    /** Идентификаторы eMMC / UFS, которые ядро выкладывает в sysfs. Обычно читаются без root. */
    static String storageChip() {
        StringBuilder sb = new StringBuilder("## Чип памяти (eMMC / UFS) по данным ядра\n");
        String[] blocks = new File("/sys/block").list();
        if (blocks != null) {
            Arrays.sort(blocks);
            for (String b : blocks) {
                if (b.startsWith("loop") || b.startsWith("ram") || b.startsWith("dm-") || b.startsWith("zram")) continue;
                String d = "/sys/block/" + b + "/";
                sb.append("[").append(b).append("] size(сект.512)=").append(Sh.cat(d + "size")).append('\n');
                for (String f : new String[]{"device/type", "device/name", "device/manfid", "device/oemid", "device/date",
                        "device/cid", "device/csd", "device/fwrev", "device/hwrev", "device/rev", "device/serial",
                        "device/prv", "device/life_time", "device/pre_eol_info", "device/vendor", "device/model"}) {
                    String v = Sh.cat(d + f);
                    if (v != null && !v.isEmpty()) sb.append("  ").append(f).append(" = ").append(v).append('\n');
                }
                String manf = Sh.cat(d + "device/manfid");
                if (manf != null) sb.append("  -> производитель eMMC: ").append(emmcVendor(manf)).append('\n');
            }
        } else {
            sb.append("/sys/block недоступен\n");
        }
        // UFS: дескрипторы контроллера
        List<String> ufs = new ArrayList<>();
        for (String root : new String[]{"/sys/bus/platform/devices", "/sys/devices/platform/soc"}) {
            String[] l = new File(root).list();
            if (l != null) for (String s : l) if (s.toLowerCase(Locale.US).contains("ufs")) ufs.add(root + "/" + s);
        }
        for (String u : ufs) {
            sb.append("[UFS ").append(u).append("]\n");
            for (String f : new String[]{"string_descriptors/manufacturer_name", "string_descriptors/product_name",
                    "string_descriptors/product_revision", "string_descriptors/serial_number",
                    "device_descriptor/manufacturer_id", "device_descriptor/manufacturing_date",
                    "device_descriptor/specification_version", "health_descriptor/life_time_estimation_a",
                    "health_descriptor/life_time_estimation_b", "health_descriptor/eol_info"}) {
                String v = Sh.cat(u + "/" + f);
                if (v != null) sb.append("  ").append(f).append(" = ").append(v).append('\n');
            }
        }
        String mmcHosts = Sh.sh("ls -l /sys/class/mmc_host/ 2>&1; for h in /sys/class/mmc_host/*/mmc*; do echo \"$h: $(cat $h/name $h/type $h/date 2>/dev/null | tr '\\n' ' ')\"; done 2>/dev/null");
        sb.append("mmc_host:\n").append(mmcHosts);
        return sb.toString();
    }

    static String emmcVendor(String manfid) {
        String m = manfid.trim().toLowerCase(Locale.US).replace("0x", "");
        while (m.length() > 2 && m.startsWith("0")) m = m.substring(1);
        switch (m) {
            case "11": return "Toshiba/Kioxia";
            case "13": case "fe": return "Micron";
            case "15": return "Samsung";
            case "45": return "SanDisk/WD";
            case "90": return "SK hynix";
            case "70": return "Kingston";
            case "88": return "Foresee/Longsys";
            case "9b": return "YMTC";
            case "d6": return "Foresee";
            case "f4": return "Biwin";
            default: return "неизвестно (" + manfid.trim() + ")";
        }
    }

    // ---------------------------------------------------------------- разделы

    static String partitions() {
        StringBuilder sb = new StringBuilder("## Разделы памяти\n");
        String pp = Sh.cat("/proc/partitions");
        sb.append("/proc/partitions:\n").append(pp == null ? "(нет доступа)" : pp).append('\n');
        for (String d : new String[]{"/dev/block/by-name", "/dev/block/bootdevice/by-name",
                "/dev/block/platform/soc/1d84000.ufshc/by-name"}) {
            String[] l = new File(d).list();
            if (l != null) {
                Arrays.sort(l);
                sb.append(d).append(" (").append(l.length).append("):\n  ");
                for (String s : l) sb.append(s).append(' ');
                sb.append('\n');
            }
        }
        sb.append("Разделы, где обычно хранятся время/калибровки/привязка: persist, misc, devinfo, modemst1/2, fsg, fsc, "
                + "ssd, nvdata, vendor-специфичные (bsp/cfg/param/factory). Снять их можно только с root (кнопка «Root»).\n");
        return sb.toString();
    }

    // ---------------------------------------------------------------- прочее

    static String misc(Context c) {
        StringBuilder sb = new StringBuilder("## Прочее\n");
        PackageManager pm = c.getPackageManager();
        sb.append("Android Automotive (feature automotive): ").append(pm.hasSystemFeature("android.hardware.type.automotive")).append('\n');
        sb.append("Есть GPS                                : ").append(pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)).append('\n');
        sb.append("READ_LOGS выдано                        : ").append(hasReadLogs(c)).append('\n');
        sb.append("su найден                               : ").append(Sh.hasSu()).append('\n');
        sb.append("Ядро: ").append(Sh.cat("/proc/version")).append('\n');
        sb.append("Время загрузки ядра (btime из /proc/stat): ");
        String stat = Sh.sh("grep btime /proc/stat");
        sb.append(stat.trim());
        try {
            long bt = Long.parseLong(stat.trim().split("\\s+")[1]);
            sb.append(" = ").append(Store.stamp(bt * 1000L));
        } catch (Exception ignored) { }
        sb.append('\n');
        sb.append("Сервисы времени/авто (service list):\n");
        String svc = Sh.run(10_000, "service", "list");
        int n = 0;
        for (String l : svc.split("\n")) {
            if (TIME_WORDS.matcher(l).find() || VENDOR_WORDS.matcher(l).find() || l.contains("[ошибка")) {
                sb.append("  ").append(l).append('\n');
                n++;
            }
        }
        if (n == 0) sb.append("  (нет доступа или ничего не найдено)\n");
        return sb.toString();
    }

    static String verdictHints(Context c) {
        StringBuilder sb = new StringBuilder("## Быстрые признаки\n");
        long now = System.currentTimeMillis();
        sb.append("- Системное время сейчас: ").append(Store.stamp(now)).append(yearOf(now) == 2021 ? "  <-- 2021!" : "").append('\n');
        sb.append("- Образ собран: ").append(Store.stamp(Build.TIME)).append(yearOf(Build.TIME) == 2021 ? "  <-- 2021: совпадает с годом сброса" : "").append('\n');
        String se = Sh.cat("/sys/class/rtc/rtc0/since_epoch");
        if (se != null) {
            try {
                long s = Long.parseLong(se.trim()) * 1000L;
                sb.append("- RTC0: ").append(Store.stamp(s)).append(yearOf(s) == 2021 ? "  <-- 2021 в аппаратных часах" : "").append('\n');
            } catch (NumberFormatException e) {
                sb.append("- RTC0: ").append(se).append('\n');
            }
        } else {
            sb.append("- RTC0: недоступен без root\n");
        }
        return sb.toString();
    }

    static boolean hasReadLogs(Context c) {
        return c.checkCallingOrSelfPermission("android.permission.READ_LOGS") == PackageManager.PERMISSION_GRANTED;
    }

    static int yearOf(long ms) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(ms);
        return cal.get(Calendar.YEAR);
    }
}
