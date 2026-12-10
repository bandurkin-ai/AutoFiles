package ru.diag.timeprobe;

import java.util.regex.Pattern;

/**
 * Чтение системного журнала. Работает только если приложению выдано READ_LOGS:
 *   adb shell pm grant ru.diag.timeprobe android.permission.READ_LOGS
 * Без этого Android отдаёт приложению только его собственные строки.
 */
public final class Logcat {
    private Logcat() {}

    /** Строки, по которым видно, кто и откуда ставит время. */
    static final Pattern INTERESTING = Pattern.compile(
            "(?i)(settime|set_time|settimeofday|clock_settime|setcurrenttime|time_detector|timedetector|"
          + "suggest(ed)?(Manual|Network|Gnss|External|Telephony)?Time|TimeZoneDetector|NetworkTimeUpdate|"
          + "ntp|nitz|AlarmManager.*(time|clock)|AlarmManagerService|rtc|hctosys|EPOCH_TIME|vehicle.*time|"
          + "time.*(sync|update|change)|clock.*(sync|update)|gnss.*time|gps.*time|utc|\\b2021[-/.]|"
          + "TIME_SET|ACTION_TIME|TIMEZONE_CHANGED|setTimeZone|persist\\.sys\\.timezone)");

    /** Последние строки всех буферов журнала, отфильтрованные по INTERESTING. */
    public static String snapshotFiltered(int maxLines) {
        String raw = Sh.run(20_000, "logcat", "-d", "-v", "threadtime", "-b", "main", "-b", "system", "-b", "events", "-b", "crash");
        if (raw.contains("[ошибка")) raw = Sh.run(20_000, "logcat", "-d", "-v", "threadtime");
        String[] lines = raw.split("\n");
        java.util.ArrayList<String> hits = new java.util.ArrayList<>();
        for (String l : lines) if (INTERESTING.matcher(l).find()) hits.add(l);
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, hits.size() - maxLines); i < hits.size(); i++) sb.append(hits.get(i)).append('\n');
        if (sb.length() == 0) sb.append("(подходящих строк нет; всего строк журнала: ").append(lines.length).append(")\n");
        return sb.toString();
    }

    /** Полный журнал (все буферы), для отчёта. */
    public static String full() {
        return Sh.run(30_000, "logcat", "-d", "-v", "threadtime", "-b", "all");
    }
}
