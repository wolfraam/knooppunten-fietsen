#!/usr/bin/env python3
"""Genereert app/src/main/assets/knooppunten.csv uit OpenStreetMap-data.

Gebruik:
    python3 tools/generate_knooppunten.py            # haalt data op via Overpass
    python3 tools/generate_knooppunten.py dump.json  # gebruikt een eerder opgehaalde dump
    KNOOPPUNTEN_DUMP=dump.json python3 tools/generate_knooppunten.py  # bewaart de opgehaalde data

Uitvoerformaat (één regel per record):
    N,<id>,<nummer>,<lat>,<lon>   een knooppunt
    E,<id>,<id>                    een verbinding tussen twee knooppunten

Een fysiek knooppunt staat in OSM vaak als meerdere nodes met hetzelfde
rcn_ref (bijv. aan beide kanten van de weg). Nodes met hetzelfde nummer binnen
CLUSTER_RADIUS_M worden samengevoegd tot één knooppunt. Verbindingen worden
afgeleid uit de fietsnetwerk-relaties (route=bicycle, network=rcn): de
knooppunten die op de wegen van een relatie liggen.

Data: © OpenStreetMap-bijdragers, beschikbaar onder de ODbL.
"""
import json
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
.w out skel;
"""
CLUSTER_RADIUS_M = 300
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "knooppunten.csv")


def post(query):
    body = urllib.parse.urlencode({"data": query}).encode()
    wait = 30
    for attempt in range(8):
        url = OVERPASS_URLS[attempt % len(OVERPASS_URLS)]
        req = urllib.request.Request(url, data=body, headers={"User-Agent": "fietsknooppunt-datagen/1.0"})
        try:
            with urllib.request.urlopen(req, timeout=900) as resp:
                return json.load(resp)
        except Exception as e:  # noqa: BLE001 - netwerk- en serverfouten: opnieuw proberen
            print("  poging %d via %s mislukt: %s; opnieuw over %ds" % (attempt + 1, url, e, wait), file=sys.stderr)
            time.sleep(wait)
            wait = min(wait * 2, 600)
    raise SystemExit("Overpass blijft onbereikbaar; probeer het later opnieuw.")


def fetch():
    south, west, north, east = NL_BOUNDS
    rows, cols = GRID
    merged = {}
    for r in range(rows):
        for c in range(cols):
            s = south + (north - south) * r / rows
            n = south + (north - south) * (r + 1) / rows
            w = west + (east - west) * c / cols
            e = west + (east - west) * (c + 1) / cols
            print("vak %d/%d" % (r * cols + c + 1, rows * cols), file=sys.stderr)
            data = post(QUERY.format(bbox="%.4f,%.4f,%.4f,%.4f" % (s, w, n, e)))
            for el in data["elements"]:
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
    ways = {e["id"]: e["nodes"] for e in elements if e["type"] == "way"}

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

    edges = set()
    for r in rels:
        found = set()
        for m in r["members"]:
            if m["type"] == "way" and m["ref"] in ways:
                for nid in ways[m["ref"]]:
                    if nid in cluster_of:
                        found.add(cluster_of[nid])
            elif m["type"] == "node" and m["ref"] in cluster_of:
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
        if pair:
            x, y = sorted(clusters[c]["id"] for c in pair)
            edges.add((x, y))

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        f.write("# Fietsknooppunten Nederland. Data © OpenStreetMap-bijdragers (ODbL).\n")
        for c in sorted(clusters, key=lambda c: c["id"]):
            f.write("N,%d,%s,%.6f,%.6f\n" % (c["id"], c["ref"], c["lat"], c["lon"]))
        for a, b in sorted(edges):
            f.write("E,%d,%d\n" % (a, b))
    print("knooppunten: %d, verbindingen: %d -> %s" % (len(clusters), len(edges), OUT))


if __name__ == "__main__":
    main()
