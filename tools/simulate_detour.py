#!/usr/bin/env python3
"""Test het terugleiden naar de route: rij een stuk route, ga eraf, en volg dan de app terug.

De rit (nep-GPS via `adb emu geo fix`, net als simulate_route.py):
  1. route  — langs de route tot --af (standaard na 30% van de route);
  2. eraf   — haaks van de route af, --uit meter naar --kant;
  3. naast  — optioneel --parallel meter rechtdoor in de rijrichting van de route
              (vooruit, of achteruit met een negatieve waarde);
  4. pauze  — --pauze seconden stilstaan, om rustig naar het scherm te kijken;
  5. terug  — elke stap richting het terugkeerpunt, berekend zoals RouteTrack.rejoin in de app;
  6. verder — vanaf het terugkeerpunt --na meter verder over de route (of met --tot-einde
              helemaal tot het eind).

Naast de route toont het script per positie wat de app hoort te laten zien:
afstand hemelsbreed tot het terugkeerpunt en het knooppunt daarna.

Gebruik:
    python3 tools/simulate_detour.py 55 31                        # Hilversum, 250 m naar rechts
    python3 tools/simulate_detour.py 55 31 --kant links --uit 400
    python3 tools/simulate_detour.py 55 31 --parallel 600         # naast de route vooruit
    python3 tools/simulate_detour.py 55 31 --parallel -300        # terug, tegen de route in
    python3 tools/simulate_detour.py 55 31 --af 1.2 --tot-einde
    python3 tools/simulate_detour.py 55 31 --droog                # alleen de punten tonen

adb en knooppunten zoeken: zie simulate_route.py.
"""
import argparse
import math
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from simulate_route import (  # noqa: E402
    HILVERSUM, distance, find_adb, find_nodes, full_route, hold, load_network, print_route,
    resample, route_points, send, write_gpx,
)

# Zelfde waarden als in RouteTrack.kt.
METERS_PER_DEGREE = 111_195.0
SKIP_WEIGHT = 0.25
PASSED_M = 15.0
OFF_ROUTE_M = 50.0


class Track:
    """Het traject met per hoekpunt de afstand vanaf het begin (zoals RouteTrack)."""

    def __init__(self, points, node_points):
        self.points = points
        self.along = [0.0]
        for a, b in zip(points, points[1:]):
            self.along.append(self.along[-1] + distance(*a, *b))
        self.length = self.along[-1]
        # Afstand langs het traject tot elk knooppunt: het eerste hoekpunt op dat knooppunt vanaf het vorige.
        self.node_along = []
        i = 0
        for p in node_points:
            while self.points[i] != p:
                i += 1
            self.node_along.append(self.along[i])

    def point_at(self, d):
        d = min(max(d, 0.0), self.length)
        for j in range(len(self.points) - 1):
            if self.along[j + 1] >= d:
                span = self.along[j + 1] - self.along[j]
                t = 0.0 if span <= 0 else (d - self.along[j]) / span
                (lat1, lon1), (lat2, lon2) = self.points[j], self.points[j + 1]
                return lat1 + t * (lat2 - lat1), lon1 + t * (lon2 - lon1)
        return self.points[-1]

    def bearing_at(self, d):
        a = self.point_at(max(0.0, d - 10.0))
        b = self.point_at(min(self.length, d + 25.0))
        return bearing(*a, *b)

    def between(self, start, end):
        """Het stuk traject van `start` tot `end` meter, als punten."""
        out = [self.point_at(start)]
        out += [p for p, d in zip(self.points, self.along) if start < d < end]
        out.append(self.point_at(end))
        return out

    def rejoin(self, lat, lon, start):
        """Terugkeerpunt (along, lat, lon, afstand); kopie van RouteTrack.rejoin."""
        start = min(max(start, 0.0), self.length)
        if len(self.points) == 1 or start >= self.length:
            p = self.point_at(start)
            return start, p[0], p[1], distance(lat, lon, *p)
        kx = math.cos(math.radians(lat)) * METERS_PER_DEGREE
        lead = SKIP_WEIGHT / math.sqrt(1 - SKIP_WEIGHT ** 2)
        best, best_cost = None, math.inf
        for j in range(len(self.points) - 1):
            if self.along[j + 1] <= start:
                continue
            span = self.along[j + 1] - self.along[j]
            if span <= 0:
                continue
            t0 = min(max((start - self.along[j]) / span, 0.0), 1.0)
            (lat1, lon1), (lat2, lon2) = self.points[j], self.points[j + 1]
            ax, ay = (lon1 - lon) * kx, (lat1 - lat) * METERS_PER_DEGREE
            dx, dy = (lon2 - lon) * kx - ax, (lat2 - lat) * METERS_PER_DEGREE - ay
            length = math.hypot(dx, dy)
            if length == 0:
                t = t0
            else:
                foot = -(ax * dx + ay * dy) / length ** 2
                h = abs(ax * dy - ay * dx) / length
                t = min(max(foot - lead * h / length, t0), 1.0)
            dist = math.hypot(ax + t * dx, ay + t * dy)
            at = self.along[j] + t * span
            cost = dist + SKIP_WEIGHT * (at - start)
            if cost < best_cost:
                best_cost = cost
                best = (at, lat1 + t * (lat2 - lat1), lon1 + t * (lon2 - lon1), dist)
        return best

    def offset(self, lat, lon):
        """Kortste afstand tot het traject (hemelsbreed, vlakke benadering)."""
        kx = math.cos(math.radians(lat)) * METERS_PER_DEGREE
        best = math.inf
        for (lat1, lon1), (lat2, lon2) in zip(self.points, self.points[1:]):
            ax, ay = (lon1 - lon) * kx, (lat1 - lat) * METERS_PER_DEGREE
            dx, dy = (lon2 - lon) * kx - ax, (lat2 - lat) * METERS_PER_DEGREE - ay
            len2 = dx * dx + dy * dy
            t = 0.0 if len2 == 0 else min(max(-(ax * dx + ay * dy) / len2, 0.0), 1.0)
            best = min(best, math.hypot(ax + t * dx, ay + t * dy))
        return best

    def next_node_after_rejoin(self, at):
        """Index van het knooppunt dat de app na het terugkeerpunt toont (zoals RouteTrack.rejoinInfo)."""
        return next((i for i, d in enumerate(self.node_along) if d >= at - PASSED_M), None)


def bearing(lat1, lon1, lat2, lon2):
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dl = math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def move(lat, lon, course, meters):
    """Punt `meters` verder in richting `course` (graden vanaf noord); vlak benaderd."""
    c = math.radians(course)
    return (lat + meters * math.cos(c) / METERS_PER_DEGREE,
            lon + meters * math.sin(c) / (METERS_PER_DEGREE * math.cos(math.radians(lat))))


def straight(start, course, meters, step):
    """Posities om de `step` meter in een rechte lijn, zonder het beginpunt."""
    n = max(1, round(abs(meters) / step))
    return [move(*start, course, meters * k / n) for k in range(1, n + 1)]


def compass(course):
    return ["N", "NO", "O", "ZO", "Z", "ZW", "W", "NW"][round(course / 45.0) % 8]


def main():
    parser = argparse.ArgumentParser(description="Simuleer van de route af gaan en terugkeren, in de emulator.")
    parser.add_argument("knooppunten", nargs="+", help="knooppuntnummers in rijvolgorde, bijv. 55 31")
    parser.add_argument("--bij", default=f"{HILVERSUM[0]},{HILVERSUM[1]}",
                        help="lat,lon waar het eerste knooppunt in de buurt ligt (standaard Hilversum)")
    parser.add_argument("--af", type=float, help="km langs de route waar je eraf gaat (standaard 30%% van de route)")
    parser.add_argument("--uit", type=float, default=250.0, help="meter haaks van de route af (standaard 250)")
    parser.add_argument("--kant", choices=["links", "rechts"], default="rechts", help="welke kant op (standaard rechts)")
    parser.add_argument("--parallel", type=float, default=0.0,
                        help="meter rechtdoor naast de route; negatief = tegen de rijrichting in (standaard 0)")
    parser.add_argument("--pauze", type=float, default=10.0, help="seconden stilstaan naast de route (standaard 10)")
    parser.add_argument("--na", type=float, default=500.0, help="meter verder na terugkeer (standaard 500)")
    parser.add_argument("--tot-einde", action="store_true", help="na terugkeer de hele route afrijden")
    parser.add_argument("--snelheid", type=float, default=20.0, help="km/u (standaard 20)")
    parser.add_argument("--interval", type=float, default=1.0, help="seconden tussen posities (standaard 1)")
    parser.add_argument("--wacht", type=float, default=5.0,
                        help="seconden stilstaan op het startpunt voor de eerste fix (standaard 5)")
    parser.add_argument("--droog", action="store_true", help="niets naar de emulator sturen, alleen tonen")
    parser.add_argument("--gpx", help="schrijf de rit ook als GPX-bestand")
    args = parser.parse_args()
    if len(args.knooppunten) < 2:
        parser.error("geef minstens twee knooppunten op")
    if args.uit <= OFF_ROUTE_M:
        print(f"Let op: --uit {args.uit:g} m is niet meer dan {OFF_ROUTE_M:g} m; de app ziet je dan niet als van de route af.")

    near = tuple(float(x) for x in args.bij.split(","))
    nodes, paths, neighbours = load_network()
    route = full_route(nodes, paths, neighbours, find_nodes(nodes, args.knooppunten, near))
    track = Track(route_points(nodes, paths, route), [nodes[n][1:] for n in route])
    refs = [nodes[n][0] for n in route]
    print_route(nodes, route, track.length)

    leave = track.length * 0.3 if args.af is None else args.af * 1000.0
    if not 0.0 < leave < track.length:
        sys.exit(f"--af moet tussen 0 en {track.length / 1000:.2f} km liggen.")
    step = args.snelheid / 3.6 * args.interval

    # (lat, lon, fase, toelichting) per positie.
    samples = []

    def add(points, phase, note=lambda lat, lon: ""):
        for lat, lon in points:
            samples.append((lat, lon, phase, note(lat, lon)))

    def expected(lat, lon):
        """Wat de app naast de route hoort te tonen."""
        off = track.offset(lat, lon)
        if off <= OFF_ROUTE_M:
            return f"{off:4.0f} m naast de route: app toont de gewone navigatie"
        at, _, _, dist = track.rejoin(lat, lon, leave)
        nxt = track.next_node_after_rejoin(at)
        then = f", dan naar {refs[nxt]}" if nxt is not None else ""
        return f"app: {dist:4.0f} m terug naar de route{then}  (terugkeerpunt op {at / 1000:.2f} km)"

    # 1. Langs de route tot het afslagpunt.
    add(resample(track.between(0.0, leave), step), "route")
    # 2. Haaks eraf.
    course = track.bearing_at(leave)
    side = (course + (90.0 if args.kant == "rechts" else -90.0)) % 360.0
    out = straight(track.point_at(leave), side, args.uit, step)
    add(out, "eraf", expected)
    pos = out[-1]
    # 3. Rechtdoor naast de route.
    if args.parallel:
        par = straight(pos, course, args.parallel, step)
        add(par, "naast", expected)
        pos = par[-1]
    # 4. Stilstaan.
    add([pos] * max(1, round(args.pauze / args.interval)), "pauze", expected)
    # 5. Elke stap richting het terugkeerpunt, zoals een fietser die de pijl volgt.
    first = track.rejoin(*pos, leave)
    for _ in range(10_000):
        at, lat, lon, dist = track.rejoin(*pos, leave)
        if dist <= step:
            pos = (lat, lon)
            add([pos], "terug", expected)
            break
        pos = move(*pos, bearing(*pos, lat, lon), step)
        add([pos], "terug", expected)
    else:
        sys.exit("Het terugkeerpunt wordt niet bereikt; dat is een fout in de berekening.")
    # 6. Verder over de route.
    end = track.length if args.tot_einde else min(track.length, at + args.na)
    if end > at:
        add(resample(track.between(at, end), step)[1:], "verder")

    print(f"Eraf op {leave / 1000:.2f} km, {args.uit:g} m naar {args.kant} ({compass(side)})"
          + (f", {args.parallel:g} m naast de route" if args.parallel else "")
          + f"; eerste terugkeerpunt op {first[0] / 1000:.2f} km, {first[3]:.0f} m hemelsbreed;"
          f" terug op de route op {at / 1000:.2f} km; {len(samples)} posities.")

    if args.gpx:
        write_gpx(args.gpx, [(lat, lon) for lat, lon, _, _ in samples], args.interval)
        print(f"GPX geschreven: {args.gpx}")

    if args.droog:
        for lat, lon, phase, note in samples:
            print(f"{lat:.6f} {lon:.6f}  {phase:<6} {note}".rstrip())
        return

    adb = find_adb()
    print(f"Startpositie ({args.wacht:g} s stilstaan)… Ctrl+C stopt.")
    hold(adb, samples[0][0], samples[0][1], args.wacht, args.interval)

    next_at = time.monotonic()
    phase_shown = None
    try:
        for lat, lon, phase, note in samples:
            send(adb, lat, lon, args.snelheid)
            if phase != phase_shown:
                print(f"\n[{phase}]")
                phase_shown = phase
            print(f"\r  {note or f'{lat:.6f}, {lon:.6f}'}\033[K", end="", flush=True)
            next_at += args.interval
            time.sleep(max(0.0, next_at - time.monotonic()))
    except KeyboardInterrupt:
        print("\nGestopt.")
        return
    print("\nKlaar.")


if __name__ == "__main__":
    main()
