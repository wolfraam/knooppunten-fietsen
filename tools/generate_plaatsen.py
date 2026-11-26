#!/usr/bin/env python3
"""Genereert app/src/main/assets/plaatsen.tsv: alle Nederlandse plaatsnamen
(steden, dorpen en gehuchten) voor het zoekveld in het bewerkscherm.

Gebruik:
    python3 tools/generate_plaatsen.py

Uitvoerformaat (één plaats per regel, tab-gescheiden, UTF-8):
    <naam>\t<soort>\t<provincie>\t<lat>\t<lon>\t<andere namen, ;-gescheiden>

Soort: c (city), t (town), v (village), h (hamlet). Andere namen komen uit
official_name, alt_name, old_name, short_name en name:nl (bijv. 's-Gravenhage bij Den Haag).

Aanpak zonder Overpass-'area'-queries (de gebiedendatabase is op drukke of
afwijkende mirrors vaak onbruikbaar): één query haalt alle plaatsen in een vak
rond Nederland, een tweede de grenzen van de 12 provincies. Per plaats wordt
lokaal bepaald in welke provincie hij ligt; plaatsen buiten alle provincies
(België, Duitsland) vallen af. Geslaagde antwoorden worden bewaard in
build/plaatsen-cache (of PLAATSEN_CACHE); leeg die map voor verse data.

Data: © OpenStreetMap-bijdragers, beschikbaar onder de ODbL.
"""
import json
import math
import os
import sys

import generate_knooppunten
from generate_knooppunten import post  # zelfde retries en controle op verouderde data

# Eigen mirrorvolgorde: maps.mail.ru was op 2026-11-26 actueel en minder druk dan overpass-api.de.
generate_knooppunten.OVERPASS_URLS = [
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass-api.de/api/interpreter",
]

PROVINCIES = {
    "NL-DR": "Drenthe",
    "NL-FL": "Flevoland",
    "NL-FR": "Friesland",
    "NL-GE": "Gelderland",
    "NL-GR": "Groningen",
    "NL-LI": "Limburg",
    "NL-NB": "Noord-Brabant",
    "NL-NH": "Noord-Holland",
    "NL-OV": "Overijssel",
    "NL-UT": "Utrecht",
    "NL-ZE": "Zeeland",
    "NL-ZH": "Zuid-Holland",
}
NL_BOUNDS = "50.70,3.30,53.70,7.30"  # zuid, west, noord, oost (incl. Waddeneilanden)
PLACES_QUERY = """
[out:json][timeout:300];
nwr["place"~"^(city|town|village|hamlet)$"]["name"](%s);
out tags center;
""" % NL_BOUNDS
PROVINCES_QUERY = """
[out:json][timeout:300];
rel["boundary"="administrative"]["admin_level"="4"]["ISO3166-2"~"^NL-(DR|FL|FR|GE|GR|LI|NB|NH|OV|UT|ZE|ZH)$"];
out geom;
"""
SOORT = {"city": "c", "town": "t", "village": "v", "hamlet": "h"}
ALT_KEYS = ("official_name", "alt_name", "old_name", "short_name", "name:nl")
DEDUPE_M = 2000   # dezelfde naam als node én als vlak: één plaats
# Plaatsen die buiten de provinciegrenzen vallen maar toch vindbaar moeten zijn:
# naam -> (provincie, extra andere namen, (lat, lon) in de buurt). In OSM is er één knoop
# "Baarle" voor het hele dorp; die ligt in een Belgische enclave.
EXCEPTIONS = {"Baarle": ("Noord-Brabant", ["Baarle-Nassau"], (51.44, 4.93))}
SIMPLIFY_M = 50   # vereenvoudiging van de provinciegrenzen; scheelt veel rekentijd
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE_DIR = os.environ.get("PLAATSEN_CACHE") or os.path.join(ROOT, "build", "plaatsen-cache")
OUT = os.environ.get("PLAATSEN_OUT") or os.path.join(ROOT, "app", "src", "main", "assets", "plaatsen.tsv")


def dist_m(a, b):
    dlat = math.radians(b[0] - a[0])
    dlon = math.radians(b[1] - a[1]) * math.cos(math.radians((a[0] + b[0]) / 2))
    return 6371000 * math.hypot(dlat, dlon)


def clean(s):
    return " ".join(s.replace("\t", " ").split())


def fetch(name, query):
    """Eén query; een geslaagd antwoord wordt bewaard, zodat een herstart verder kan."""
    f = os.path.join(CACHE_DIR, name + ".json")
    if os.path.exists(f):
        print("%s: uit cache" % name, file=sys.stderr, flush=True)
        with open(f) as fh:
            return json.load(fh)
    print("%s ophalen" % name, file=sys.stderr, flush=True)
    data = post(query, attempts=8)
    os.makedirs(CACHE_DIR, exist_ok=True)
    with open(f + ".tmp", "w") as fh:
        json.dump(data, fh)
    os.replace(f + ".tmp", f)
    return data


# --- Provinciegrenzen -------------------------------------------------------

def assemble_rings(ways):
    """Plakt wegstukken (lijsten van (lat, lon)) aan elkaar tot gesloten ringen.
    Onvolledige ringen worden toch gesloten; dat geeft hooguit een kleine fout langs de rand."""
    ways = [w for w in ways if len(w) >= 2]
    rings = []
    while ways:
        ring = list(ways.pop())
        while ring[0] != ring[-1]:
            end = ring[-1]
            for i, w in enumerate(ways):
                if w[0] == end:
                    ring.extend(w[1:])
                elif w[-1] == end:
                    ring.extend(reversed(w[:-1]))
                else:
                    continue
                ways.pop(i)
                break
            else:
                ring.append(ring[0])
        rings.append(ring)
    return rings


def simplify(points, tol_m):
    """Douglas-Peucker in een lokaal vlak (graden geschaald naar meters rond 52°N)."""
    if len(points) < 3:
        return points
    ky = 111_320.0
    kx = ky * math.cos(math.radians(52))
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = points[a][1] * kx, points[a][0] * ky
        bx, by = points[b][1] * kx, points[b][0] * ky
        dx, dy = bx - ax, by - ay
        norm = math.hypot(dx, dy)
        best, best_i = -1.0, -1
        for i in range(a + 1, b):
            px, py = points[i][1] * kx, points[i][0] * ky
            if norm == 0:
                d = math.hypot(px - ax, py - ay)
            else:
                d = abs(dy * (px - ax) - dx * (py - ay)) / norm
            if d > best:
                best, best_i = d, i
        if best > tol_m:
            keep[best_i] = True
            stack.append((a, best_i))
            stack.append((best_i, b))
    return [p for p, k in zip(points, keep) if k]


class Province:
    def __init__(self, name, rings):
        self.name = name
        self.rings = rings
        lats = [p[0] for r in rings for p in r]
        lons = [p[1] for r in rings for p in r]
        self.bbox = (min(lats), min(lons), max(lats), max(lons))

    def contains(self, lat, lon):
        s, w, n, e = self.bbox
        if not (s <= lat <= n and w <= lon <= e):
            return False
        # Even-oneven over alle ringen: binnenringen (enclaves zoals Baarle-Hertog) tellen vanzelf mee.
        inside = False
        for ring in self.rings:
            for i in range(len(ring) - 1):
                y1, x1 = ring[i]
                y2, x2 = ring[i + 1]
                if (y1 > lat) != (y2 > lat) and lon < x1 + (lat - y1) * (x2 - x1) / (y2 - y1):
                    inside = not inside
        return inside


def load_provinces(data):
    provinces = []
    for el in data["elements"]:
        code = el.get("tags", {}).get("ISO3166-2")
        if el["type"] != "relation" or code not in PROVINCIES:
            continue
        ways = [[(p["lat"], p["lon"]) for p in m["geometry"]]
                for m in el.get("members", [])
                if m["type"] == "way" and m.get("role") in ("outer", "inner", "") and m.get("geometry")]
        rings = [simplify(r, SIMPLIFY_M) for r in assemble_rings(ways)]
        provinces.append(Province(PROVINCIES[code], rings))
        print("  %s: %d ringen, %d punten" % (PROVINCIES[code], len(rings), sum(map(len, rings))),
              file=sys.stderr)
    missing = set(PROVINCIES.values()) - {p.name for p in provinces}
    if missing:
        raise SystemExit("Geen grens gevonden voor: %s" % ", ".join(sorted(missing)))
    return provinces


# --- Plaatsen ---------------------------------------------------------------

def main():
    provinces = load_provinces(fetch("provincies", PROVINCES_QUERY))
    data = fetch("plaatsen", PLACES_QUERY)

    places = []  # (naam, soort, provincie, lat, lon, alts, is_node)
    outside = 0
    for el in data["elements"]:
        tags = el.get("tags", {})
        if el["type"] == "node":
            lat, lon = el["lat"], el["lon"]
        elif "center" in el:
            lat, lon = el["center"]["lat"], el["center"]["lon"]
        else:
            continue
        name = clean(tags["name"])
        alts = []
        provincie = next((p.name for p in provinces if p.contains(lat, lon)), None)
        exception = EXCEPTIONS.get(name)
        if provincie is None and exception and dist_m((lat, lon), exception[2]) < 5000:
            provincie = exception[0]
            alts.extend(exception[1])
        if provincie is None:
            outside += 1
            continue
        for key in ALT_KEYS:
            for alt in tags.get(key, "").split(";"):
                alt = clean(alt)
                if alt and alt != name and alt not in alts:
                    alts.append(alt)
        places.append((name, SOORT[tags["place"]], provincie, lat, lon, alts, el["type"] == "node"))
    print("%d plaatsen in NL, %d erbuiten" % (len(places), outside), file=sys.stderr)

    # Nodes eerst, zodat bij dubbelen de node (het centrum van de kern) blijft.
    places.sort(key=lambda p: (not p[6], p[0]))
    kept = {}
    for p in places:
        same = kept.setdefault(p[0].lower(), [])
        if any(dist_m((p[3], p[4]), (q[3], q[4])) < DEDUPE_M for q in same):
            continue
        same.append(p)
    result = sorted((p for ps in kept.values() for p in ps), key=lambda p: (p[0].lower(), p[2]))

    per_prov = {}
    for p in result:
        per_prov[p[2]] = per_prov.get(p[2], 0) + 1
    for name in sorted(per_prov):
        print("  %-14s %5d" % (name, per_prov[name]), file=sys.stderr)
    if len(per_prov) < len(PROVINCIES) or min(per_prov.values()) < 20:
        raise SystemExit("Verdacht weinig plaatsen in een provincie; niets geschreven.")

    tmp = OUT + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        for name, soort, provincie, lat, lon, alts, _ in result:
            fh.write("%s\t%s\t%s\t%.5f\t%.5f\t%s\n" % (name, soort, provincie, lat, lon, ";".join(alts)))
    os.replace(tmp, OUT)
    counts = {s: sum(1 for p in result if p[1] == s) for s in "ctvh"}
    print("%d plaatsen geschreven naar %s (%s)" % (len(result), OUT, counts), file=sys.stderr)


if __name__ == "__main__":
    main()
