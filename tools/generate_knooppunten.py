#!/usr/bin/env python3
"""Genereert app/src/main/assets/knooppunten.csv uit OpenStreetMap-data.

Gebruik:
    python3 tools/generate_knooppunten.py            # haalt data op via Overpass
    python3 tools/generate_knooppunten.py dump.json  # gebruikt een eerder opgehaalde dump
    KNOOPPUNTEN_DUMP=dump.json python3 tools/generate_knooppunten.py  # bewaart de opgehaalde data

Opgehaalde vakken worden bewaard in build/overpass-cache (of KNOOPPUNTEN_CACHE);
een afgebroken download gaat bij een herstart verder. Leeg die map voor verse data.

Uitvoerformaat (één regel per record):
    N,<id>,<nummer>,<lat>,<lon>   een knooppunt
    E,<idA>,<idB>[,<polyline>]    een verbinding tussen twee knooppunten (idA < idB)

De optionele polyline is het pad over de weg van A naar B, gecodeerd als
Google encoded polyline (precisie 1e-5). Het alfabet daarvan (ASCII 63-126)
bevat geen komma. Zonder polyline is het pad onbekend (rechte lijn).

Een fysiek knooppunt staat in OSM vaak als meerdere nodes met hetzelfde
rcn_ref (bijv. aan beide kanten van de weg). Nodes met hetzelfde nummer binnen
CLUSTER_RADIUS_M worden samengevoegd tot één knooppunt. Verbindingen worden
afgeleid uit de fietsnetwerk-relaties (route=bicycle, network=rcn): de
knooppunten die op de wegen van een relatie liggen. Het pad van een
verbinding is de kortste weg tussen beide knooppunten over de wegen van die
relatie, vereenvoudigd met Douglas-Peucker.

Data: © OpenStreetMap-bijdragers, beschikbaar onder de ODbL.
"""
import heapq
import json
import datetime
import math
import os
import re
import sys
import time
import urllib.parse
import urllib.request

OVERPASS_URLS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
]
# Nederland wordt in vakken opgehaald; één query voor het hele land loopt vaak in een time-out.
NL_BOUNDS = (50.70, 3.30, 53.60, 7.30)  # zuid, west, noord, oost
GRID = (4, 3)  # rijen, kolommen
QUERY = """
[out:json][timeout:600];
area["ISO3166-1"="NL"][admin_level=2]->.nl;
rel["route"="bicycle"]["network"="rcn"](area.nl)({bbox})->.r;
way(r.r)->.w;
node(w.w)["rcn_ref"]->.kp;
(node["rcn_ref"](area.nl)({bbox}); .kp;)->.all;
.all out body;
.r out body;
.w out skel geom;
"""
CLUSTER_RADIUS_M = 300
SIMPLIFY_M = 4         # Douglas-Peucker-tolerantie voor de paden
SNAP_M = 300           # max. afstand van een knooppunt tot de route als het er niet op ligt
MAX_SPLIT = 2          # hoe vaak een mislukkend vak in vieren gesplitst mag worden
MAX_DATA_AGE = datetime.timedelta(days=2)  # oudere Overpass-mirrors leveren foute (lege) antwoorden
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE_DIR = os.environ.get("KNOOPPUNTEN_CACHE") or os.path.join(ROOT, "build", "overpass-cache")
OUT = os.environ.get("KNOOPPUNTEN_OUT") or os.path.join(ROOT, "app", "src", "main", "assets", "knooppunten.csv")


class OverpassError(Exception):
    pass


def check_response(data):
    """Overpass geeft bij time-outs of geheugentekort soms HTTP 200 met een half
    antwoord en een 'remark'; sommige mirrors draaien op maanden oude data (en
    leveren dan voor area-queries niets). Zulke antwoorden gelden als mislukt."""
    if "remark" in data:
        raise ValueError("onvolledig antwoord: %s" % data["remark"][:200])
    now = datetime.datetime.now(datetime.timezone.utc)
    for key in ("timestamp_osm_base", "timestamp_areas_base"):
        stamp = data.get("osm3s", {}).get(key)
        if stamp:
            t = datetime.datetime.strptime(stamp, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=datetime.timezone.utc)
            if now - t > MAX_DATA_AGE:
                raise ValueError("verouderde data (%s %s)" % (key, stamp))


def post(query, attempts):
    body = urllib.parse.urlencode({"data": query}).encode()
    wait = 30
    for attempt in range(attempts):
        url = OVERPASS_URLS[attempt % len(OVERPASS_URLS)]
        req = urllib.request.Request(url, data=body, headers={"User-Agent": "knooppunten-fietsen-datagen/1.0"})
        try:
            with urllib.request.urlopen(req, timeout=900) as resp:
                data = json.load(resp)
            check_response(data)
            return data
        except Exception as e:  # noqa: BLE001 - netwerk- en serverfouten: opnieuw proberen
            print("  poging %d via %s mislukt: %s" % (attempt + 1, url, e), file=sys.stderr)
            if attempt + 1 < attempts:
                print("  opnieuw over %ds" % wait, file=sys.stderr)
                time.sleep(wait)
                wait = min(wait * 2, 600)
    raise OverpassError("Overpass blijft onbereikbaar")


def fetch_box(box, name, depth=0):
    """Haalt één vak op; elk geslaagd vak wordt in CACHE_DIR bewaard zodat een
    herstart verder kan. Blijft een vak mislukken, dan wordt het in vier
    kleinere vakken gesplitst (kleinere queries lopen minder snel in een time-out)."""
    s, w, n, e = box
    f = os.path.join(CACHE_DIR, "%.4f_%.4f_%.4f_%.4f.json" % box)
    if os.path.exists(f):
        print("vak %s: uit cache" % name, file=sys.stderr)
        with open(f) as fh:
            return json.load(fh)["elements"]
    split_marker = f[:-len(".json")] + ".split"
    data = None
    if not os.path.exists(split_marker):
        print("vak %s" % name, file=sys.stderr)
        try:
            data = post(QUERY.format(bbox="%.4f,%.4f,%.4f,%.4f" % box),
                        attempts=3 if depth < MAX_SPLIT else 8)
        except OverpassError:
            if depth >= MAX_SPLIT:
                raise SystemExit("Overpass blijft onbereikbaar; probeer het later opnieuw "
                                 "(geslaagde vakken staan in %s)." % CACHE_DIR)
            os.makedirs(CACHE_DIR, exist_ok=True)
            open(split_marker, "w").close()  # bij een herstart meteen de deelvakken nemen
    if data is None:
        print("vak %s: opsplitsen" % name, file=sys.stderr)
        ml, mo = (s + n) / 2, (w + e) / 2
        parts = [(s, w, ml, mo), (s, mo, ml, e), (ml, w, n, mo), (ml, mo, n, e)]
        return [el for i, b in enumerate(parts) for el in fetch_box(b, "%s.%d" % (name, i + 1), depth + 1)]
    os.makedirs(CACHE_DIR, exist_ok=True)
    with open(f + ".tmp", "w") as fh:
        json.dump(data, fh)
    os.replace(f + ".tmp", f)
    return data["elements"]


def fetch():
    south, west, north, east = NL_BOUNDS
    rows, cols = GRID
    merged = {}
    for r in range(rows):
        for c in range(cols):
            box = (south + (north - south) * r / rows, west + (east - west) * c / cols,
                   south + (north - south) * (r + 1) / rows, west + (east - west) * (c + 1) / cols)
            for el in fetch_box(box, "%d/%d" % (r * cols + c + 1, rows * cols)):
                merged[(el["type"], el["id"])] = el
    return {"elements": list(merged.values())}


def dist_m(a, b):
    lat = math.radians((a[0] + b[0]) / 2)
    dx = math.radians(b[1] - a[1]) * math.cos(lat)
    dy = math.radians(b[0] - a[0])
    return 6371000 * math.hypot(dx, dy)


def norm_ref(ref):
    ref = ref.strip()
    return str(int(ref)) if ref.isdigit() else ref


def simplify(pts, tol_m):
    """Douglas-Peucker in een lokaal vlak (meters)."""
    if len(pts) < 3:
        return pts
    lat0 = math.radians(pts[0][0])
    kx = 6371000 * math.cos(lat0) * math.pi / 180
    ky = 6371000 * math.pi / 180
    xy = [(p[1] * kx, p[0] * ky) for p in pts]
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        i, j = stack.pop()
        (ax, ay), (bx, by) = xy[i], xy[j]
        dx, dy = bx - ax, by - ay
        norm = math.hypot(dx, dy)
        best, best_d = -1, tol_m
        for k in range(i + 1, j):
            px, py = xy[k]
            if norm == 0:
                d = math.hypot(px - ax, py - ay)
            else:
                d = abs(dx * (ay - py) - dy * (ax - px)) / norm
            if d > best_d:
                best, best_d = k, d
        if best >= 0:
            keep[best] = True
            stack.append((i, best))
            stack.append((best, j))
    return [p for p, k in zip(pts, keep) if k]


def encode_polyline(pts):
    out = []
    prev_lat = prev_lon = 0
    for lat, lon in pts:
        ilat, ilon = int(round(lat * 1e5)), int(round(lon * 1e5))
        for v in (ilat - prev_lat, ilon - prev_lon):
            v = ~(v << 1) if v < 0 else v << 1
            while v >= 0x20:
                out.append(chr((0x20 | (v & 0x1F)) + 63))
                v >>= 5
            out.append(chr(v + 63))
        prev_lat, prev_lon = ilat, ilon
    return "".join(out)


def shortest_path(rel_ways, ways, coords, sources, targets):
    """Kortste pad (lijst node-ids) over de wegen van één relatie, van een van
    de sources naar een van de targets; None als ze niet verbonden zijn."""
    adj = {}
    for wid in rel_ways:
        nodes = ways[wid]
        for a, b in zip(nodes, nodes[1:]):
            if a == b:
                continue
            d = dist_m(coords[a], coords[b])
            adj.setdefault(a, []).append((b, d))
            adj.setdefault(b, []).append((a, d))
    dist = {s: 0.0 for s in sources}
    prev = {}
    heap = [(0.0, s) for s in sources]
    heapq.heapify(heap)
    while heap:
        d, u = heapq.heappop(heap)
        if d > dist.get(u, math.inf):
            continue
        if u in targets:
            path = [u]
            while path[-1] in prev:
                path.append(prev[path[-1]])
            return path[::-1]
        for v, w in adj.get(u, ()):
            nd = d + w
            if nd < dist.get(v, math.inf):
                dist[v] = nd
                prev[v] = u
                heapq.heappush(heap, (nd, v))
    return None


def endpoints(cluster_idx, cluster, rel_nodes, cluster_of, coords):
    """De OSM-nodes van de relatie die bij dit knooppunt horen; ligt het
    knooppunt niet op de route, dan de dichtstbijzijnde node binnen SNAP_M."""
    own = {n for n in rel_nodes if cluster_of.get(n) == cluster_idx}
    if own:
        return own
    c = (cluster["lat"], cluster["lon"])
    best = min(rel_nodes, key=lambda n: dist_m(coords[n], c), default=None)
    if best is not None and dist_m(coords[best], c) <= SNAP_M:
        return {best}
    return set()


def main():
    if len(sys.argv) > 1:
        with open(sys.argv[1]) as f:
            data = json.load(f)
    else:
        data = fetch()
        dump = os.environ.get("KNOOPPUNTEN_DUMP")
        if dump:
            with open(dump, "w") as f:
                json.dump(data, f)
    elements = data["elements"]
    osm_nodes = [e for e in elements if e["type"] == "node" and "rcn_ref" in e.get("tags", {})]
    rels = [e for e in elements if e["type"] == "relation"]
    ways = {}
    coords = {}  # osm node id -> (lat, lon), voor alle nodes van de wegen
    for e in elements:
        if e["type"] != "way":
            continue
        ways[e["id"]] = e["nodes"]
        for nid, g in zip(e["nodes"], e.get("geometry") or ()):
            if g:
                coords[nid] = (g["lat"], g["lon"])
    for n in osm_nodes:
        coords.setdefault(n["id"], (n["lat"], n["lon"]))

    # Cluster nodes with the same number that lie close together.
    by_ref = {}
    for n in osm_nodes:
        ref = norm_ref(n["tags"]["rcn_ref"])
        if not ref or len(ref) > 4:
            continue
        by_ref.setdefault(ref, []).append(n)

    cluster_of = {}  # osm node id -> cluster index
    clusters = []    # dicts: id, ref, members
    for ref, nodes in by_ref.items():
        groups = []
        for n in sorted(nodes, key=lambda x: x["id"]):
            p = (n["lat"], n["lon"])
            for g in groups:
                if any(dist_m(p, q) <= CLUSTER_RADIUS_M for q in g["pts"]):
                    g["pts"].append(p)
                    g["ids"].append(n["id"])
                    break
            else:
                groups.append({"pts": [p], "ids": [n["id"]]})
        for g in groups:
            idx = len(clusters)
            lat = sum(p[0] for p in g["pts"]) / len(g["pts"])
            lon = sum(p[1] for p in g["pts"]) / len(g["pts"])
            clusters.append({"id": min(g["ids"]), "ref": ref, "lat": lat, "lon": lon})
            for i in g["ids"]:
                cluster_of[i] = idx

    edges = {}  # (idA, idB) -> polyline of None
    for r in rels:
        rel_ways = [m["ref"] for m in r["members"] if m["type"] == "way" and m["ref"] in ways]
        found = set()
        for wid in rel_ways:
            for nid in ways[wid]:
                if nid in cluster_of:
                    found.add(cluster_of[nid])
        for m in r["members"]:
            if m["type"] == "node" and m["ref"] in cluster_of:
                found.add(cluster_of[m["ref"]])
        pair = None
        match = re.fullmatch(r"\s*(\w+)\s*-\s*(\w+)\s*", r.get("tags", {}).get("ref", ""))
        if match:
            a, b = norm_ref(match.group(1)), norm_ref(match.group(2))
            ca = [c for c in found if clusters[c]["ref"] == a]
            cb = [c for c in found if clusters[c]["ref"] == b]
            if len(ca) == 1 and len(cb) == 1 and ca[0] != cb[0]:
                pair = (ca[0], cb[0])
        if pair is None and len(found) == 2:
            pair = tuple(found)
        if not pair:
            continue
        pair = tuple(sorted(pair, key=lambda c: clusters[c]["id"]))
        key = (clusters[pair[0]]["id"], clusters[pair[1]]["id"])
        if edges.get(key):
            continue  # al een pad via een andere relatie

        rel_nodes = {n for wid in rel_ways for n in ways[wid] if n in coords}
        ca, cb = clusters[pair[0]], clusters[pair[1]]
        src = endpoints(pair[0], ca, rel_nodes, cluster_of, coords)
        dst = endpoints(pair[1], cb, rel_nodes, cluster_of, coords)
        poly = None
        if src and dst:
            path = shortest_path(rel_ways, ways, coords, src, dst)
            if path:
                pts = [(ca["lat"], ca["lon"])] + [coords[n] for n in path] + [(cb["lat"], cb["lon"])]
                poly = encode_polyline(simplify(pts, SIMPLIFY_M))
        edges[key] = poly

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        f.write("# Fietsknooppunten Nederland. Data © OpenStreetMap-bijdragers (ODbL).\n")
        for c in sorted(clusters, key=lambda c: c["id"]):
            f.write("N,%d,%s,%.6f,%.6f\n" % (c["id"], c["ref"], c["lat"], c["lon"]))
        for (a, b), poly in sorted(edges.items()):
            f.write("E,%d,%d,%s\n" % (a, b, poly) if poly else "E,%d,%d\n" % (a, b))
    with_path = sum(1 for p in edges.values() if p)
    print("knooppunten: %d, verbindingen: %d (met pad: %d) -> %s"
          % (len(clusters), len(edges), with_path, OUT))


if __name__ == "__main__":
    main()
