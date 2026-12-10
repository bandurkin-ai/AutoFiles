#!/usr/bin/env python3
"""
Поиск дат 2021 года в дампах разделов (*.img) или любых бинарных файлах.

Ищет:
  1. текст: 2021-MM-DD, 2021/MM/DD, 2021.MM.DD, 20210101..20211231 рядом с time/date/rtc
  2. Unix-время в секундах (uint32/uint64 little/big endian, выровненное на 4) в пределах 2021 года
  3. Unix-время в миллисекундах (uint64 LE, выровненное на 8) в пределах 2021 года
  4. строки со словами time/rtc/clock/zone/epoch/ntp/gnss

Использование:
  python -I scan_dump.py <файл или папка> [--year 2021] [--max 40]

Только читает файлы.
"""
import argparse
import datetime as dt
import os
import re
import struct
import sys


def year_range(year):
    a = int(dt.datetime(year, 1, 1, tzinfo=dt.timezone.utc).timestamp())
    b = int(dt.datetime(year + 1, 1, 1, tzinfo=dt.timezone.utc).timestamp()) - 1
    return a, b


def hexctx(data, off, n=16):
    s = max(0, off - n)
    e = min(len(data), off + n + 8)
    chunk = data[s:e]
    hx = " ".join(f"{b:02x}" for b in chunk)
    asc = "".join(chr(b) if 32 <= b < 127 else "." for b in chunk)
    return f"0x{s:08x}: {hx}  |{asc}|"


def nearby_text(data, off, n=48):
    chunk = data[max(0, off - n): off + n]
    return "".join(chr(b) if 32 <= b < 127 else "." for b in chunk)


def scan(path, year, maxhits):
    with open(path, "rb") as f:
        data = f.read()
    lo, hi = year_range(year)
    y = str(year).encode()
    print(f"\n===== {path}  ({len(data)} байт)")
    if not data.strip(b"\x00") or not data.strip(b"\xff"):
        print("  (раздел пустой: только 0x00 или только 0xFF)")
        return

    # 1. текстовые даты
    pat = re.compile(rb"(?<!\d)" + y + rb"[-/.](0[1-9]|1[0-2])[-/.](0[1-9]|[12]\d|3[01])")
    hits = list(pat.finditer(data))
    pat2 = re.compile(rb"(?<!\d)" + y + rb"(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])(?!\d)")
    hits2 = [m for m in pat2.finditer(data)
             if re.search(rb"(?i)time|date|rtc|clock|build|ver", data[max(0, m.start() - 64): m.end() + 64])]
    print(f"  [текст] дат {year} вида YYYY-MM-DD: {len(hits)}, вида YYYYMMDD рядом с time/date/build: {len(hits2)}")
    for m in (hits + hits2)[:maxhits]:
        print(f"    0x{m.start():08x}  {nearby_text(data, m.start())!r}")

    # 2. uint32 секунды
    cnt = 0
    shown = 0
    for off in range(0, len(data) - 4, 4):
        for fmt, name in (("<I", "u32le"), (">I", "u32be")):
            v = struct.unpack_from(fmt, data, off)[0]
            if lo <= v <= hi:
                cnt += 1
                if shown < maxhits:
                    shown += 1
                    t = dt.datetime.fromtimestamp(v, dt.timezone.utc)
                    print(f"    {name} 0x{off:08x} = {v} = {t:%Y-%m-%d %H:%M:%S} UTC   {hexctx(data, off)}")
    print(f"  [epoch, сек] значений в {year}: {cnt}" + (" (много совпадений = скорее шум)" if cnt > 500 else ""))

    # 3. uint64 миллисекунды
    cnt = 0
    shown = 0
    for off in range(0, len(data) - 8, 8):
        v = struct.unpack_from("<Q", data, off)[0]
        if lo * 1000 <= v <= hi * 1000 + 999:
            cnt += 1
            if shown < maxhits:
                shown += 1
                t = dt.datetime.fromtimestamp(v / 1000, dt.timezone.utc)
                print(f"    u64le-ms 0x{off:08x} = {v} = {t:%Y-%m-%d %H:%M:%S} UTC   {hexctx(data, off)}")
    print(f"  [epoch, мс] значений в {year}: {cnt}")

    # 4. строки про время
    strs = re.findall(rb"[\x20-\x7e]{6,}", data)
    kw = re.compile(rb"(?i)(rtc|settime|timezone|time_zone|epoch|ntp|gnss|clock|hctosys|persist\.sys\.time)")
    found = [s for s in strs if kw.search(s)]
    uniq = list(dict.fromkeys(found))
    print(f"  [строки] со словами time/rtc/clock/...: {len(uniq)} уникальных")
    for s in uniq[:maxhits]:
        print("    " + s.decode("ascii", "replace")[:160])


def main():
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:
        pass
    ap = argparse.ArgumentParser()
    ap.add_argument("target")
    ap.add_argument("--year", type=int, default=2021)
    ap.add_argument("--max", type=int, default=40)
    a = ap.parse_args()
    files = []
    if os.path.isdir(a.target):
        for r, _, fs in os.walk(a.target):
            for f in sorted(fs):
                if f.endswith((".img", ".bin", ".dat")) or "." not in f:
                    files.append(os.path.join(r, f))
    else:
        files = [a.target]
    if not files:
        print("Нет файлов .img/.bin/.dat")
        return 1
    for f in files:
        try:
            scan(f, a.year, a.max)
        except MemoryError:
            print(f"\n===== {f}: слишком большой файл")
    return 0


if __name__ == "__main__":
    sys.exit(main())
