# Сбор диагностики времени с магнитолы по adb (USB или Wi-Fi).
# Ничего не меняет на магнитоле, кроме (по желанию) установки TimeProbe и выдачи ей READ_LOGS.
#
# Использование:
#   .\collect_adb.ps1                          # только собрать
#   .\collect_adb.ps1 -Apk ..\TimeProbe.apk    # поставить приложение, выдать READ_LOGS, собрать
#   .\collect_adb.ps1 -Serial 192.168.1.50:5555

param(
    [string]$Serial = "",
    [string]$Apk = "",
    [string]$OutDir = ""
)

$ErrorActionPreference = "Continue"
$adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
if (-not $adb) { $adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" }
if (-not (Test-Path $adb)) { Write-Error "adb не найден. Установите platform-tools и добавьте в PATH."; exit 1 }

$sargs = @()
if ($Serial) { $sargs = @("-s", $Serial) }
function A { & $adb @sargs @args 2>&1 }

if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot ("hu_" + (Get-Date -Format "yyyyMMdd_HHmmss")) }
New-Item -ItemType Directory -Force $OutDir | Out-Null
Write-Host "Папка: $OutDir"

A devices -l | Tee-Object (Join-Path $OutDir "00_devices.txt")
# Сборка на магнитоле userdebug: adb root обычно разрешён и даёт полный dumpsys/logcat
A root | Tee-Object -Append (Join-Path $OutDir "00_devices.txt")
Start-Sleep -Seconds 3
A wait-for-device

if ($Apk) {
    A install -r -g $Apk | Tee-Object (Join-Path $OutDir "01_install.txt")
    A shell pm grant ru.diag.timeprobe android.permission.READ_LOGS | Tee-Object -Append (Join-Path $OutDir "01_install.txt")
    A shell pm grant ru.diag.timeprobe android.permission.DUMP | Tee-Object -Append (Join-Path $OutDir "01_install.txt")
}

$cmds = [ordered]@{
    "10_time_now"           = "date; echo; date -u; echo; cat /proc/uptime; echo; grep btime /proc/stat; echo; for r in /sys/class/rtc/rtc*; do echo `$r; for f in name date time since_epoch hctosys; do echo `"  `$f=`$(cat `$r/`$f 2>&1)`"; done; done"
    "11_getprop"            = "getprop"
    "12_settings_global"    = "settings list global"
    "13_settings_system"    = "settings list system"
    "14_settings_secure"    = "settings list secure"
    "20_time_detector"      = "dumpsys time_detector"
    "21_time_zone_detector" = "dumpsys time_zone_detector"
    "22_network_time"       = "dumpsys network_time_update_service"
    "23_alarm"              = "dumpsys alarm"
    "24_location"           = "dumpsys location"
    "25_car_service"        = "dumpsys car_service"
    "26_vhal_epoch_time"    = "cmd car_service get-property-value 0x11400606"
    "27_dsv_services"       = "for s in com.desaysv.ivi.vds.vehicle.service.VehicleService com.desaysv.ivi.vds.vdev.service.VehicleDevice dcm_service dsv_car_power EthComService; do echo `"===== `$s`"; dumpsys `$s 2>&1 | head -400; done"
    "28_mcu_rtc"            = "getprop sys.vehicle.mcu.version; for r in /sys/class/rtc/rtc*; do echo `$r `$(cat `$r/name) `$(cat `$r/since_epoch); done; dmesg | grep -i -E 'rtc|hctosys|settime|time' | head -100"
    "30_set_time_holders"  = "dumpsys package | grep -E 'Package \[|SET_TIME|SUGGEST_.*TIME|CAR_EPOCH_TIME' | grep -B1 -E 'SET_TIME|SUGGEST_.*TIME|CAR_EPOCH_TIME'"
    "31_packages"           = "pm list packages -f -U"
    "32_services"           = "service list"
    "33_processes"          = "ps -A -o USER,PID,PPID,NAME"
    "40_partitions"         = "cat /proc/partitions; echo; ls -l /dev/block/by-name/ /dev/block/bootdevice/by-name/ 2>&1"
    "41_storage_chip"       = "for b in /sys/block/*; do echo `$b; for f in size device/type device/name device/manfid device/oemid device/date device/cid device/fwrev device/rev device/vendor device/model device/life_time device/pre_eol_info; do v=`$(cat `$b/`$f 2>/dev/null) && echo `"  `$f=`$v`"; done; done"
    "50_logcat_all"         = "logcat -d -v threadtime -b all"
    "51_dmesg"              = "dmesg"
}

foreach ($k in $cmds.Keys) {
    Write-Host "  $k"
    A shell $cmds[$k] | Out-File -Encoding utf8 (Join-Path $OutDir "$k.txt")
}

# Выборка из logcat: кто ставит время
$pat = 'setTime|settimeofday|clock_settime|time_detector|TimeDetector|suggest.*Time|NetworkTimeUpdate|NITZ|EPOCH_TIME|hctosys|TIME_SET|2021-'
Get-Content (Join-Path $OutDir "50_logcat_all.txt") | Select-String -Pattern $pat |
    Out-File -Encoding utf8 (Join-Path $OutDir "52_logcat_time_only.txt")

# Забрать журналы TimeProbe, если приложение уже работало
A pull /sdcard/Download/TimeProbe (Join-Path $OutDir "TimeProbe") | Out-Null
A pull /sdcard/Android/data/ru.diag.timeprobe/files (Join-Path $OutDir "TimeProbe_appdir") | Out-Null

Write-Host ""
Write-Host "Готово. Главное смотреть в:"
Write-Host "  20_time_detector.txt    - последние предложения времени и их источник (manual / gnss / network / external)"
Write-Host "  52_logcat_time_only.txt - строки с установкой времени и процессом"
Write-Host "  30_set_time_holders.txt - пакеты с правом менять время"
Write-Host "  26_vhal_epoch_time.txt  - время, которое приходит от автомобиля (если Android Automotive)"
