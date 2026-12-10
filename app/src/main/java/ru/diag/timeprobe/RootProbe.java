package ru.diag.timeprobe;

import android.content.Context;

import java.io.File;

/**
 * То, что требует root. Источник (чип памяти) только ЧИТАЕТСЯ: dd if=/dev/block/... of=файл.
 * Ничего не записывается в разделы и не меняется в системе.
 */
public final class RootProbe {
    private RootProbe() {}

    /** Небольшие служебные разделы, где обычно лежат настройки, калибровки, привязка и данные часов. */
    static final String PART_REGEX =
            "persist|misc|devinfo|frp|ssd|modemst1|modemst2|fsg|fsc|param|cfg|config|factory|nv|calib|rtc|time|"
          + "mcu|car|vehicle|bsp|oem|sv|ds|toyota|private|secdata|keystore|storsec|apdp|logfs|limits|cdt|ddr";

    static final long MAX_PART_BYTES = 128L * 1024 * 1024;

    public static String info() {
        String script =
                "echo '## id'; id\n"
              + "echo; echo '## dumpsys time_detector'; dumpsys time_detector 2>&1 | head -300\n"
              + "echo; echo '## dumpsys time_zone_detector'; dumpsys time_zone_detector 2>&1 | head -150\n"
              + "echo; echo '## dumpsys network_time_update_service'; dumpsys network_time_update_service 2>&1 | head -80\n"
              + "echo; echo '## dumpsys alarm (время/RTC)'; dumpsys alarm 2>&1 | grep -i -E 'time|rtc|clock|nowRTC|nowELAPSED' | head -60\n"
              + "echo; echo '## EPOCH_TIME из VHAL (Android Automotive, 0x11400606)'; "
              + "cmd car_service get-property-value 0x11400606 2>&1 | head -20; dumpsys car_service 2>&1 | grep -i -E 'epoch|time' | head -40\n"
              + "echo; echo '## RTC'; for r in /sys/class/rtc/rtc*; do echo $r; for f in name date time since_epoch hctosys; do echo \"  $f=$(cat $r/$f 2>&1)\"; done; done\n"
              + "echo; echo '## dmesg: rtc / time'; dmesg 2>&1 | grep -i -E 'rtc|hctosys|time|clock' | head -120\n"
              + "echo; echo '## eMMC ext_csd / UFS'; ls /sys/kernel/debug/mmc* 2>&1 | head; cat /sys/kernel/debug/mmc0/mmc0:0001/ext_csd 2>&1 | head -5\n"
              + "echo; echo '## разделы по имени'; ls -l /dev/block/by-name/ /dev/block/bootdevice/by-name/ 2>&1\n"
              + "echo; echo '## файлы с time/rtc/clock в persist и vendor'; "
              + "find /persist /mnt/vendor/persist /mnt/vendor /data/vendor /data/system /data/misc -maxdepth 4 "
              + "\\( -iname '*time*' -o -iname '*rtc*' -o -iname '*clock*' -o -iname '*zone*' \\) 2>/dev/null | head -150\n"
              + "echo; echo '## где в persist встречается 2021'; grep -r -l -a '2021' /persist /mnt/vendor/persist 2>/dev/null | head -50\n"
              + "echo; echo '## процессы производителя / времени'; ps -A -o USER,PID,PPID,NAME 2>/dev/null | grep -i -E 'time|clock|rtc|gnss|gps|desay|sv|toyota|vehicle|car|mcu|can|ipc|dcm' | head -100\n"
              + "echo; echo '## init: сервисы, связанные со временем'; grep -r -i -h -E 'service .*(time|rtc|clock|mcu|vehicle)' /system/etc/init /vendor/etc/init /odm/etc/init 2>/dev/null | head -60\n";
        return Sh.su(script, 120_000);
    }

    /** Снять служебные разделы в файлы. Возвращает текстовый протокол. */
    public static String dumpPartitions(Context c) {
        File out = new File(Store.dir(c), "partitions_" + Store.fileStamp());
        String o = out.getAbsolutePath();
        String script =
                "set -u\n"
              + "OUT='" + o + "'; mkdir -p \"$OUT\"\n"
              + "BYNAME=/dev/block/by-name; [ -d $BYNAME ] || BYNAME=/dev/block/bootdevice/by-name\n"
              + "echo \"источник: $BYNAME\"\n"
              + "ls -l $BYNAME > \"$OUT/by-name.txt\" 2>&1\n"
              + "cat /proc/partitions > \"$OUT/proc_partitions.txt\" 2>&1\n"
              + "for p in $(ls $BYNAME); do\n"
              + "  base=$(echo $p | sed -E 's/_(a|b)$//')\n"
              + "  echo \"$base\" | grep -q -i -x -E '(" + PART_REGEX + ")[0-9]*' || continue\n"
              + "  dev=$(readlink -f $BYNAME/$p)\n"
              + "  size=$(blockdev --getsize64 $dev 2>/dev/null || echo 0)\n"
              + "  if [ \"$size\" -gt " + MAX_PART_BYTES + " ]; then echo \"пропуск $p ($size байт > лимита)\"; continue; fi\n"
              + "  dd if=$dev of=\"$OUT/$p.img\" bs=1048576 2>/dev/null && echo \"OK  $p  $dev  $size байт\" || echo \"ERR $p\"\n"
              + "done\n"
              + "(cd \"$OUT\" && sha256sum *.img > SHA256SUMS.txt 2>/dev/null)\n"
              + "chmod -R a+r \"$OUT\"\n"
              + "echo; echo \"Готово: $OUT\"\n";
        return Sh.su(script, 600_000);
    }
}
