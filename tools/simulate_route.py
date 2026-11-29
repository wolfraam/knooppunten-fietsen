#!/usr/bin/env python3
"""Laat de Android-emulator een knooppuntroute fietsen (nep-GPS via `adb emu geo fix`).

Gebruik:
    python3 tools/simulate_route.py 55 31                   # Hilversum, 20 km/u
    python3 tools/simulate_route.py 55 31 --snelheid 30     # sneller
    python3 tools/simulate_route.py 12 34 56 --bij 52.09,5.12   # elders (bij Utrecht)
    python3 tools/simulate_route.py 55 31 --droog           # alleen de punten tonen
    python3 tools/simulate_route.py 55 31 --gpx rit.gpx     # GPX voor de Extended Controls

Knooppunten worden op nummer gezocht: het eerste het dichtst bij --bij, elk volgende
het dichtst bij het vorige. Tussen twee knooppunten volgt de rit het pad over de weg
uit de asset, net als RouteTrack.build in de app; zijn ze niet direct verbonden, dan
gaat hij via de kortste route over het netwerk.

adb: $ADB, anders ~/Android/Sdk/platform-tools/adb, anders `adb` uit het PATH.
Bij meerdere toestellen: zet ANDROID_SERIAL (bijv. emulator-5554).
"""
import argparse
import heapq
import math
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

ASSET = Path(__file__).resolve().parent.parent / "app/src/main/assets/knooppunten.csv"
HILVERSUM = (52.2235, 5.1756)
EARTH_RADIUS_M = 6_371_000.0
MAX_START_DISTANCE_M = 15_000.0


def distance(lat1, lon1, lat2, lon2):
    """Afstand hemelsbreed in meters (haversine, zoals KnooppuntNetwork.distance)."""
    dlat = math.radians(lat2 - lat1)
    dlon = math.radians(lon2 - lon1)
    h = math.sin(dlat / 2) ** 2 + math.cos(math.radians(lat1)) * math.cos(math.radians(lat2)) * math.sin(dlon / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(min(max(h, 0.0), 1.0)))


def decode_polyline(s):
    """Google encoded polyline (precisie 1e-5) naar [(lat, lon), ...]."""
    out, i, lat, lon = [], 0, 0, 0
    while i < len(s):
        values = []
        for _ in range(2):
            result = shift = 0
            while True:
                b = ord(s[i]) - 63
                i += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20 or i >= len(s):
                    break
            values.append(~(result >> 1) if result & 1 else result >> 1)
        lat += values[0]
        lon += values[1]
        out.append((lat / 1e5, lon / 1e5))
    return out


def load_network():
    nodes, paths, neighbours = {}, {}, {}
    with open(ASSET, encoding="utf-8") as f:
        for line in f:
            if not line.strip() or line.startswith("#"):
                continue
            parts = line.rstrip("\n").split(",")
            if parts[0] == "N" and len(parts) >= 5:
                nodes[int(parts[1])] = (parts[2], float(parts[3]), float(parts[4]))
            elif parts[0] == "E" and len(parts) >= 3:
                a, b = int(parts[1]), int(parts[2])
                neighbours.setdefault(a, set()).add(b)
                neighbours.setdefault(b, set()).add(a)
                if len(parts) > 3 and parts[3]:
                    paths[(a, b)] = parts[3]
    return nodes, paths, neighbours


def path_between(nodes, paths, a, b):
    """Punten van knooppunt a naar b over de weg, inclusief beide knooppunten zelf."""
    if (a, b) in paths:
        mid = decode_polyline(paths[(a, b)])
    elif (b, a) in paths:
        mid = decode_polyline(paths[(b, a)])[::-1]
    else:
        mid = []
    # Begin en eind van een pad liggen niet precies op het knooppunt (zie RouteTrack.build).
    return [nodes[a][1:]] + mid[1:-1] + [nodes[b][1:]]


def track_length(points):
    return sum(distance(*points[i - 1], *points[i]) for i in range(1, len(points)))


def shortest_route(nodes, paths, neighbours, start, goal):
    """Dijkstra over de verbindingen; geeft de knooppunt-ids van start tot en met goal."""
    best = {start: 0.0}
    previous = {}
    queue = [(0.0, start)]
    while queue:
        d, node = heapq.heappop(queue)
        if node == goal:
            route = [goal]
            while route[-1] != start:
                route.append(previous[route[-1]])
            return route[::-1]
        if d > best.get(node, math.inf):
            continue
        for nxt in neighbours.get(node, ()):
            length = max(track_length(path_between(nodes, paths, node, nxt)),
                         distance(*nodes[node][1:], *nodes[nxt][1:]))
            nd = d + length
            if nd < best.get(nxt, math.inf):
                best[nxt] = nd
                previous[nxt] = node
                heapq.heappush(queue, (nd, nxt))
    return None


def find_nodes(nodes, numbers, near):
    """Kies per nummer een knooppunt: het eerste bij `near`, elk volgende bij het vorige."""
    chosen = []
    ref = near
    for number in numbers:
        candidates = [(distance(*ref, lat, lon), nid) for nid, (num, lat, lon) in nodes.items() if num == number]
        if not candidates:
            sys.exit(f"Knooppunt {number} bestaat niet in de asset.")
        d, nid = min(candidates)
        if not chosen and d > MAX_START_DISTANCE_M:
            sys.exit(f"Knooppunt {number} ligt {d / 1000:.1f} km van --bij; geef een betere --bij op.")
        chosen.append(nid)
        ref = nodes[nid][1:]
    return chosen


def full_route(nodes, paths, neighbours, chosen):
    """Volledige rij knooppunten, met tussenliggende als twee gekozen niet direct verbonden zijn."""
    route = [chosen[0]]
    for a, b in zip(chosen, chosen[1:]):
        if b in neighbours.get(a, ()):
            route.append(b)
            continue
        via = shortest_route(nodes, paths, neighbours, a, b)
        if via is None:
            sys.exit(f"Geen verbinding tussen {nodes[a][0]} en {nodes[b][0]}.")
        route += via[1:]
    return route


def route_points(nodes, paths, route):
    """Het traject over de weg langs alle knooppunten van `route`."""
    points = [nodes[route[0]][1:]]
    for a, b in zip(route, route[1:]):
        points += path_between(nodes, paths, a, b)[1:]
    return points


def print_route(nodes, route, length, extra=""):
    print("Route: " + " → ".join(nodes[n][0] for n in route) + f"  ({length / 1000:.2f} km{extra})")
    for n in route:
        num, lat, lon = nodes[n]
        print(f"  knooppunt {num:>3}: {lat:.6f}, {lon:.6f}  (osm {n})")


def resample(points, step_m):
    """Punten om de `step_m` meter langs de lijn, plus het eindpunt."""
    out = [points[0]]
    start = 0.0       # afstand langs de lijn tot het begin van dit stuk
    target = step_m   # afstand langs de lijn van het volgende punt
    for (lat1, lon1), (lat2, lon2) in zip(points, points[1:]):
        seg = distance(lat1, lon1, lat2, lon2)
        while seg > 0 and target <= start + seg:
            t = (target - start) / seg
            out.append((lat1 + (lat2 - lat1) * t, lon1 + (lon2 - lon1) * t))
            target += step_m
        start += seg
    if out[-1] != points[-1]:
        out.append(points[-1])
    return out


def find_adb():
    if os.environ.get("ADB"):
        return os.environ["ADB"]
    sdk = Path.home() / "Android/Sdk/platform-tools/adb"
    if sdk.exists():
        return str(sdk)
    if shutil.which("adb"):
        return "adb"
    sys.exit("adb niet gevonden; zet ADB=/pad/naar/adb.")


def send(adb, lat, lon, kmh=0.0):
    # Let op: de emulator wil eerst de lengtegraad, dan de breedtegraad. Daarna hoogte, satellieten
    # en snelheid (knopen): zonder snelheid geeft de emulator 0 km/u en telt de ritmeter niets.
    knots = kmh / 1.852
    result = subprocess.run([adb, "emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", "0", "8", f"{knots:.1f}"],
                            capture_output=True, text=True)
    if result.returncode != 0 or "KO" in result.stdout:
        sys.exit(f"adb gaf een fout: {(result.stderr or result.stdout).strip()}\n"
                 "Draait de emulator? (`adb devices`)")


def hold(adb, lat, lon, seconds, interval):
    """Blijf `seconds` seconden op één plek staan (elke `interval` s een fix)."""
    deadline = time.monotonic() + seconds
    while True:
        send(adb, lat, lon)
        if time.monotonic() >= deadline:
            break
        time.sleep(min(interval, max(0.0, deadline - time.monotonic())))


def write_gpx(path, points, interval):
    start = time.time()
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<gpx version="1.1" creator="Knooppunten Fietsen" xmlns="http://www.topografix.com/GPX/1/1">',
             "<trk><trkseg>"]
    for i, (lat, lon) in enumerate(points):
        t = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(start + i * interval))
        lines.append(f'<trkpt lat="{lat:.6f}" lon="{lon:.6f}"><time>{t}</time></trkpt>')
    lines += ["</trkseg></trk>", "</gpx>"]
    Path(path).write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description="Simuleer een fietsrit langs knooppunten in de emulator.")
    parser.add_argument("knooppunten", nargs="+", help="knooppuntnummers in rijvolgorde, bijv. 55 31")
    parser.add_argument("--bij", default=f"{HILVERSUM[0]},{HILVERSUM[1]}",
                        help="lat,lon waar het eerste knooppunt in de buurt ligt (standaard Hilversum)")
    parser.add_argument("--snelheid", type=float, default=20.0, help="km/u (standaard 20)")
    parser.add_argument("--interval", type=float, default=1.0, help="seconden tussen posities (standaard 1)")
    parser.add_argument("--wacht", type=float, default=5.0,
                        help="seconden stilstaan op het startpunt voor de eerste fix (standaard 5)")
    parser.add_argument("--droog", action="store_true", help="niets naar de emulator sturen, alleen tonen")
    parser.add_argument("--gpx", help="schrijf de rit ook als GPX-bestand")
    args = parser.parse_args()
    if len(args.knooppunten) < 2:
        parser.error("geef minstens twee knooppunten op")

    near = tuple(float(x) for x in args.bij.split(","))
    nodes, paths, neighbours = load_network()
    chosen = find_nodes(nodes, args.knooppunten, near)

    route = full_route(nodes, paths, neighbours, chosen)
    points = route_points(nodes, paths, route)

    speed_ms = args.snelheid / 3.6
    samples = resample(points, speed_ms * args.interval)
    length = track_length(points)
    print_route(nodes, route, length, f", {len(samples)} posities, "
                f"~{length / speed_ms / 60:.1f} min bij {args.snelheid:g} km/u")

    if args.gpx:
        write_gpx(args.gpx, samples, args.interval)
        print(f"GPX geschreven: {args.gpx}")

    if args.droog:
        for lat, lon in samples:
            print(f"{lat:.6f} {lon:.6f}")
        return

    adb = find_adb()
    print(f"Startpositie ({args.wacht:g} s stilstaan)… Ctrl+C stopt.")
    hold(adb, *samples[0], args.wacht, args.interval)

    next_at = time.monotonic()
    try:
        for i, (lat, lon) in enumerate(samples):
            send(adb, lat, lon, args.snelheid)
            done = min(i * speed_ms * args.interval, length)
            print(f"\r  {done / 1000:5.2f} / {length / 1000:.2f} km", end="", flush=True)
            next_at += args.interval
            time.sleep(max(0.0, next_at - time.monotonic()))
    except KeyboardInterrupt:
        print("\nGestopt.")
        return
    print("\nAangekomen.")


if __name__ == "__main__":
    main()
