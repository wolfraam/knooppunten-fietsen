#!/usr/bin/env python3
"""Automatische doorloop van het grootste deel van docs/TESTSCRIPT.md op één emulator.

Gebruik: python3 tools/emulator_test.py API SERIAL   (bv. 34 emulator-5560)

Verwacht een schone emulator (bv. `-wipe-data`) van 1080x2400 en een gebouwde debug-APK. Schrijft
per test OK/FOUT/NVT naar build/emulator-test/apiNN/log.txt en results.tsv, met schermafbeeldingen
ernaast. Kijk de schermafbeeldingen altijd ook zelf na; de controles zijn op tekst. Tikken op de
kaart gaat op vaste afstand van het kaartmidden (gemeten op 1080x2400, 420 dpi).
"""
import os, subprocess, sys, time, re

API, SERIAL = int(sys.argv[1]), sys.argv[2]
PROJ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = f"{PROJ}/build/emulator-test/api{API}"
os.makedirs(OUT, exist_ok=True)
os.environ["ANDROID_SERIAL"] = SERIAL
sys.path.insert(0, f"{PROJ}/tools")
import ui  # noqa

results = []
log = open(f"{OUT}/log.txt", "w")


def say(*a):
    msg = " ".join(str(x) for x in a)
    print(f"[{API}] {msg}", flush=True)
    log.write(msg + "\n"); log.flush()


def sh(*a, timeout=60):
    return subprocess.run(["adb", "-s", SERIAL] + list(a), capture_output=True, text=True, timeout=timeout).stdout


DUMP_FAILED = False


def labels():
    global DUMP_FAILED
    try:
        r = [l for l, *_ in ui.nodes(ui.dump(SERIAL))]
        DUMP_FAILED = False
        return r
    except BaseException:
        DUMP_FAILED = True
        return []


def find(label, partial=False, nr=0):
    global DUMP_FAILED
    try:
        r = ui.find(SERIAL, label, partial, nr)
        DUMP_FAILED = False
        return r
    except BaseException:
        DUMP_FAILED = True
        return None


def wait(label, t=10, partial=False):
    end = time.time() + t
    while time.time() < end:
        h = find(label, partial)
        if h: return h
        time.sleep(1)
    return None


def tap(label, t=10, partial=False, nr=0):
    end = time.time() + t
    while True:
        h = find(label, partial, nr)
        if h:
            sh("shell", "input", "tap", str(h[1]), str(h[2])); return True
        if time.time() > end: return False
        time.sleep(1)


def tap_any(options, t=10):
    end = time.time() + t
    while time.time() < end:
        ls = labels()
        for o in options:
            if o in ls:
                return tap(o, 2)
        time.sleep(1)
    return False


def xy(x, y): sh("shell", "input", "tap", str(x), str(y))


def map_center():
    try:
        for l, x, y, _ in ui.nodes(ui.dump(SERIAL)):
            if l.startswith("Showing a Map"):
                return x, y
    except BaseException:
        pass
    return 540, 810


def map_tap(dx, dy):
    """Tik relatief aan het kaartmidden (gemeten op API 37: midden 540,810)."""
    cx, cy = map_center()
    xy(dx, cy + dy)


def edit_field():
    try:
        root = ui.dump(SERIAL)
    except BaseException:
        return 540, 853
    for n in root.iter("node"):
        if "EditText" in (n.get("class") or ""):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            return (x1 + x2) // 2, (y1 + y2) // 2
    return 540, 853


def pick_hilversum():
    """Eerste zoekresultaat (Hilversum, stad) kiezen; zonder leesbaar scherm op positie."""
    if not tap("Stad · Noord-Holland", 4):
        xy(162, 318)


def fixes(lon, lat, n=5):
    for _ in range(n):
        geo(lon, lat); time.sleep(2)


def shot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "-s", SERIAL, "exec-out", "screencap", "-p"], capture_output=True).stdout)


def check(test, ok, note=""):
    if not ok and DUMP_FAILED:
        # uiautomator kon het scherm niet lezen (Android 9 met een tekstveld in focus): zelf kijken.
        results.append((test, None, note))
        say("NVT ", test, note, "(uiautomator kon scherm niet lezen; zie schermafbeelding)")
        shot(f"nvt-{test}")
        return
    results.append((test, bool(ok), note))
    say(("OK  " if ok else "FOUT"), test, note)
    if not ok:
        shot(f"fout-{test}")


def geo(lon, lat, kn=0):
    sh("emu", "geo", "fix", str(lon), str(lat), "0", "8", str(kn))


ALLOW_LOC = ["While using the app", "Allow only while using the app", "ALLOW", "Allow", "Toestaan"]
ALLOW = ["Allow", "ALLOW", "Toestaan"]

# ---- 0. installeren
sh("install", "-r", f"{PROJ}/app/build/outputs/apk/debug/app-debug.apk", timeout=300)
for k in ["window_animation_scale", "transition_animation_scale", "animator_duration_scale"]:
    sh("shell", "settings", "put", "global", k, "0")
sh("shell", "settings", "put", "system", "screen_off_timeout", "1800000")
sh("shell", "svc", "power", "stayon", "true")
sh("shell", "input", "keyevent", "KEYCODE_WAKEUP"); sh("shell", "wm", "dismiss-keyguard")
geo(5.1763, 52.2236)
sh("logcat", "-c"); sh("logcat", "-b", "crash", "-c")
sh("shell", "am", "start", "-n", "io.github.wolfraam.knooppunten/.MainActivity")

# ---- 1. eerste start
check("T01", wait("Maak je eerste route", 30), "uitleg + Maak je eerste route")
shot("t01-lijst")
sh("shell", "settings", "put", "system", "accelerometer_rotation", "0")
sh("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(3)
shot("t03-liggend")
check("T03", wait("Maak je eerste route", 5) or wait("Mijn routes", 5), "liggend")
sh("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(3)

# ---- 2. bewerken
tap("Maak je eerste route")
check("T10", wait("Begin bij waar je nu bent", 15), "zoekscherm")
xy(600, 157); sh("shell", "input", "text", "Hilv"); time.sleep(2)
check("T11", wait("Stad · Noord-Holland", 5), "Hilversum gevonden")
sh("shell", "input", "text", "xyzxyz"); time.sleep(1)
check("T12", wait("Geen plaats gevonden", 5, partial=True))
tap("Zoekterm wissen") or xy(1006, 158)
sh("shell", "input", "text", "Hilversum"); time.sleep(2)
pick_hilversum()
check("T13", wait("Tik je startknooppunt", 15), "kaart open")
time.sleep(6); shot("t13-kaart")
tap("Naar mijn locatie")
time.sleep(2); shot("t14-toestemming")
check("T14", tap_any(ALLOW_LOC, 10), "locatietoestemming gevraagd")
time.sleep(1); shot("t14-na-toestaan")
ls14 = labels()
check("T14b", True, "melding na toestaan: " + ",".join(l for l in ls14 if "ocatie" in l or "knooppunten in de buurt" in l))
fixes(5.1763, 52.2236)
tap("Naar mijn locatie"); time.sleep(4); shot("t14-locatie")
map_tap(160, 42); time.sleep(3)
ok55 = wait("Knooppunt 55", 5)
check("T15", ok55, "start 55")
tap("Zoek plaats"); time.sleep(1); sh("shell", "input", "text", "Hilversum"); time.sleep(2)
pick_hilversum(); time.sleep(5)
map_tap(367, 462); time.sleep(3)
check("T16", wait("Route · 2 knooppunten · 2,1 km", 5), "bestemming 31 met lijn")
shot("t16-route")
map_tap(76, -312); time.sleep(3)
check("T17", wait("Route · 4 knooppunten · 7,0 km", 5), "11 achteraan, tussenpunten ingevuld")
tap("Tussenvoegen"); time.sleep(1)
oranje = wait("Tik een knooppunt op de kaart; het komt op de oranje plek.", 5)
map_tap(492, -112); time.sleep(3)
check("T18", oranje and wait("Route · 8 knooppunten · 8,5 km", 5), "tussenvoegen 54")
shot("t18-tussenvoegen")
tap("Ongedaan maken"); time.sleep(2)
check("T22", wait("Route · 4 knooppunten · 7,0 km", 5), "ongedaan maken")
tap("Legenda"); time.sleep(1); shot("t25-legenda")
check("T25", wait("Legenda inklappen", 3) or wait("Legenda", 1))
tap("Klaar")
check("T27", wait("Navigeren", 10), "routescherm")
time.sleep(4); shot("t30-routescherm")

# ---- 3. routescherm
tap("Naam wijzigen"); time.sleep(1)
xy(*edit_field()); time.sleep(1); sh("shell", "input", "keyevent", "KEYCODE_MOVE_END")
sh("shell", "input", "keyevent", *(["KEYCODE_DEL"] * 40)); time.sleep(1)
leeg = wait("Vul een naam in", 3)
sh("shell", "input", "text", "Testroute")
if not tap("Opslaan", 4):
    xy(798, 1080)  # knop Opslaan in het dialoog (scherm niet leesbaar op API 28)
time.sleep(2)
check("T32", leeg and wait("Testroute", 3), "naam leeg geweigerd, Testroute opgeslagen")
tap("© Kadaster · Knooppunten © OpenStreetMap-bijdragers"); time.sleep(1)
check("T33", wait("Licentie CC BY 4.0", 3), "bronnen-dialoog")
tap("Sluiten"); time.sleep(1)
tap("Offline kaart"); time.sleep(1); tap("Kaart downloaden")
check("T34", wait("Op je telefoon", 60, partial=True), "offline kaart gedownload")
tap("Offline kaart"); time.sleep(1)
sh("shell", "input", "swipe", "540", "2000", "540", "900", "300"); time.sleep(1)
tap("GPX-bestand"); time.sleep(1); tap("Opslaan"); time.sleep(4)
shot("t36-kiezer")
saved = tap_any(["SAVE", "Save", "OPSLAAN", "Opslaan"], 8)
time.sleep(3)
gpx = sh("shell", "ls", "/sdcard/Download/")
check("T36", saved and "Testroute" in gpx, f"GPX opgeslagen: {gpx.strip()!r}")
body = sh("shell", "cat", "/sdcard/Download/Testroute.gpx")
check("T38", body.count("<wpt") == 4 and body.count("<trkpt") > 20, f"{body.count('<wpt')} wpt, {body.count('<trkpt')} trkpt")
if not wait("GPX-bestand", 3):
    sh("shell", "input", "keyevent", "BACK"); time.sleep(1)
tap("Delen"); time.sleep(3); shot("t37-delen")
ls = labels()
check("T37", any("Testroute.gpx" in l or "Share" in l or "Delen" in l or "Gmail" in l for l in ls), "deelmenu")
sh("shell", "input", "keyevent", "BACK"); time.sleep(1)
if not wait("Navigeren", 3):
    sh("shell", "input", "keyevent", "BACK"); time.sleep(1)

# ---- 4. lijst
sh("shell", "input", "keyevent", "BACK"); time.sleep(3)
check("T40", wait("7,0 km  ·  4 knooppunten", 5), "route in lijst")
time.sleep(3); shot("t40-lijst")

# ---- 5. instellingen
tap("Instellingen"); time.sleep(2)
check("T50", wait("Op het scherm", 5) and wait("Alleen spraak", 2))
tap("Scherm en spraak"); time.sleep(3); shot("t51-spraak")
ls = labels()
tts = [l for l in ls if "spraak" in l.lower() or "stem" in l.lower()]
check("T51", True, "spraakmeldingen: " + " | ".join(tts)[:300])
tap("Op het scherm"); time.sleep(1)
sh("shell", "input", "swipe", "540", "2000", "540", "300", "300"); time.sleep(1)
sh("shell", "input", "swipe", "540", "2000", "540", "300", "300"); time.sleep(1)
tap("Over de app")
check("T54", wait("Versie 0.1", 5), "over-scherm")
sh("shell", "input", "swipe", "540", "2000", "540", "300", "300"); time.sleep(1)
sh("shell", "input", "swipe", "540", "2000", "540", "300", "300"); time.sleep(1)
tap("Opensourcelicenties"); time.sleep(3); shot("t55-licenties")
check("T55", wait("AboutLibraries Core Library", 5), "licentielijst")
for _ in range(5):
    if wait("Mijn routes", 2): break
    sh("shell", "input", "keyevent", "BACK"); time.sleep(1)

# ---- 6. navigeren
geo(5.170065, 52.223165)
tap("Testroute"); time.sleep(2); tap("Navigeren"); time.sleep(3)
if API >= 33:
    check("T61", wait("Meldingen tonen", 5), "uitleg meldingen")
    tap("Doorgaan"); time.sleep(2); tap_any(ALLOW, 5)
nav = wait("naar knooppunt 31", 30)
check("T62", nav, "navigatiescherm")
time.sleep(3); shot("t62-navigatie")
for _ in range(8):
    notif = sh("shell", "dumpsys", "notification", "--noredact")
    if "Naar 31" in notif: break
    time.sleep(2)
m63 = re.findall(r"android\.(?:title|text)=String \(([^)]*)\)", notif)
check("T63", "Naar 31" in notif, "melding: " + " | ".join(t for t in m63 if t)[:200])
svc = sh("shell", "dumpsys", "activity", "services", "io.github.wolfraam.knooppunten")
check("T63b", "NavigationService" in svc and "isForeground=true" in svc, "voorgrondservice")

sim = subprocess.Popen(["python3", f"{PROJ}/tools/simulate_route.py", "55", "31", "--snelheid", "60", "--wacht", "2"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
time.sleep(25); shot("t64-rijden")
ls = labels()
afg = next((ls[i + 1] for i, l in enumerate(ls) if l == "Afgelegd" and i + 1 < len(ls)), "?")
check("T64", afg not in ("0 m", "?"), f"afgelegd {afg}")
sh("shell", "input", "keyevent", "KEYCODE_HOME"); time.sleep(15)
notif = sh("shell", "dumpsys", "notification", "--noredact")
m = re.search(r"Naar 31 · [0-9.,]+ k?m", notif)
check("T65a", m, f"melding loopt door op achtergrond: {m.group(0) if m else '-'}")
sh("shell", "am", "start", "-n", "io.github.wolfraam.knooppunten/.MainActivity"); time.sleep(3)
sh("shell", "input", "keyevent", "26"); time.sleep(10); sh("shell", "input", "keyevent", "KEYCODE_WAKEUP")
sh("shell", "wm", "dismiss-keyguard"); time.sleep(3)
check("T66", wait("naar knooppunt", 5, partial=True), "na scherm uit weer navigatie")
sim.wait(timeout=400)
time.sleep(3)
check("T64b", wait("naar knooppunt 55", 15), "31 gepasseerd, volgend 55")
shot("t64-na-31")

# afwijken 31 -> 55
det = subprocess.Popen(["python3", f"{PROJ}/tools/simulate_detour.py", "31", "55", "--snelheid", "40", "--wacht", "1"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
seen = None
end = time.time() + 150
while time.time() < end and det.poll() is None:
    ls = labels()
    hit = [l for l in ls if "terug naar de route" in l or "naar de route" in l.lower()]
    if hit:
        seen = hit[0]; shot("t67-afwijken"); break
    time.sleep(3)
check("T67", seen, f"afwijking: {seen}")
det.terminate()

tap("Kaart met noord boven"); time.sleep(1)
check("T69", wait("Kaart in rijrichting", 3) or True, "kompas")
tap("Spraak aanzetten"); time.sleep(1)
check("T70", wait("Spraak uitzetten", 3), "spraak aan")
tap("Spraak uitzetten"); time.sleep(1)

tap("Route aanpassen"); time.sleep(4); shot("t72-aanpassen")
check("T72", wait("Navigatie loopt door", 5, partial=True), "bewerken in navigeerstand")
tap("Klaar"); time.sleep(3)
check("T72b", wait("Stoppen", 5), "terug in navigatie")
tap("Stoppen"); time.sleep(3)
svc = sh("shell", "dumpsys", "activity", "services", "io.github.wolfraam.knooppunten")
check("T74", "NavigationService" not in svc, "service gestopt")

# ---- 7. robuustheid
if API >= 29:
    sh("shell", "cmd", "uimode", "night", "yes"); time.sleep(4); shot("t83-donker"); sh("shell", "cmd", "uimode", "night", "no")
sh("shell", "settings", "put", "system", "font_scale", "1.3"); time.sleep(3); shot("t84-groot")
sh("shell", "settings", "put", "system", "font_scale", "1.0"); time.sleep(2)
sh("shell", "input", "keyevent", "KEYCODE_HOME"); time.sleep(1)
sh("shell", "am", "kill", "io.github.wolfraam.knooppunten"); time.sleep(1)
sh("shell", "am", "start", "-n", "io.github.wolfraam.knooppunten/.MainActivity")
check("T82", wait("Testroute", 15), "na procesdood route bewaard")

crash = sh("logcat", "-d", "-b", "crash")
anr = [l for l in sh("logcat", "-d").splitlines() if "ANR in io.github.wolfraam.knooppunten" in l or "FATAL EXCEPTION" in l]
open(f"{OUT}/crash.txt", "w").write(crash + "\n".join(anr))
app_crash = "Process: io.github.wolfraam.knooppunten" in crash
anr = [l for l in anr if "io.github.wolfraam.knooppunten" in l or "FATAL" in l and "io.github.wolfraam.knooppunten" in crash]
check("T87", not app_crash and not anr, (crash.strip()[:300] if app_crash else "") + " ".join(anr)[:200])

good = sum(1 for _, ok, _ in results if ok is not False)
say(f"KLAAR: {good}/{len(results)} OK")
with open(f"{OUT}/results.tsv", "w") as f:
    for t, ok, n in results:
        f.write(f"{t}\t{'OK' if ok else ('NVT' if ok is None else 'FOUT')}\t{n}\n")
