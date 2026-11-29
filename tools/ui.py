#!/usr/bin/env python3
"""Kleine adb-helper om de app op tekst te bedienen (voor docs/TESTSCRIPT.md).

Gebruik (kies het toestel met ANDROID_SERIAL of -s):

    python3 tools/ui.py tekst                 # alle zichtbare teksten/omschrijvingen
    python3 tools/ui.py tik "Nieuwe route"    # tik op element met deze tekst (of content-desc)
    python3 tools/ui.py tik "Knooppunt 55" --deel   # deel van de tekst is genoeg
    python3 tools/ui.py wacht "Mijn routes" --tijd 20
    python3 tools/ui.py is "Je bent er!"      # exit 0 als zichtbaar, anders 1
    python3 tools/ui.py foto shot.png         # schermafbeelding

Werkt via `uiautomator dump`; Compose zet Text als `text` en contentDescription als
`content-desc` in de boom.
"""
import argparse
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


def adb(serial, *args, binary=False):
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    out = subprocess.run(cmd, capture_output=True, timeout=60)
    return out.stdout if binary else out.stdout.decode("utf-8", "replace")


def dump(serial):
    # Op oudere Android-versies mislukt een dump soms ("could not get idle state"); dan opnieuw.
    for _ in range(6):
        xml = adb(serial, "exec-out", "uiautomator", "dump", "/dev/tty")
        start = xml.find("<?xml")
        end = xml.rfind("</hierarchy>")
        if start >= 0 and end > 0:
            return ET.fromstring(xml[start:end + len("</hierarchy>")])
        time.sleep(2)
    raise SystemExit("uiautomator dump mislukt")


def nodes(root):
    for n in root.iter("node"):
        label = n.get("text") or n.get("content-desc") or ""
        m = re.findall(r"\d+", n.get("bounds", ""))
        if label and len(m) == 4:
            x1, y1, x2, y2 = map(int, m)
            yield label, (x1 + x2) // 2, (y1 + y2) // 2, n


def find(serial, label, partial, index):
    hits = [
        (l, x, y) for l, x, y, _ in nodes(dump(serial))
        if (label in l if partial else l == label)
    ]
    return hits[index] if len(hits) > index else None


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("-s", dest="serial", default=os.environ.get("ANDROID_SERIAL"))
    p.add_argument("actie", choices=["tekst", "tik", "wacht", "is", "foto"])
    p.add_argument("waarde", nargs="?")
    p.add_argument("--deel", action="store_true", help="deel van de tekst is genoeg")
    p.add_argument("--nr", type=int, default=0, help="welke treffer (0 = eerste)")
    p.add_argument("--tijd", type=float, default=10, help="seconden wachten (wacht/tik)")
    a = p.parse_args()

    if a.actie == "tekst":
        for l, x, y, _ in nodes(dump(a.serial)):
            print(f"{x:5d},{y:5d}  {l}")
    elif a.actie == "foto":
        with open(a.waarde, "wb") as f:
            f.write(adb(a.serial, "exec-out", "screencap", "-p", binary=True))
    elif a.actie == "is":
        sys.exit(0 if find(a.serial, a.waarde, a.deel, a.nr) else 1)
    else:  # tik / wacht
        deadline = time.time() + a.tijd
        while True:
            hit = find(a.serial, a.waarde, a.deel, a.nr)
            if hit:
                break
            if time.time() > deadline:
                print(f"niet gevonden: {a.waarde}", file=sys.stderr)
                sys.exit(1)
            time.sleep(1)
        if a.actie == "tik":
            adb(a.serial, "shell", "input", "tap", str(hit[1]), str(hit[2]))
        print(f"{hit[0]} @ {hit[1]},{hit[2]}")


if __name__ == "__main__":
    main()
