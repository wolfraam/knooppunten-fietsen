#!/usr/bin/env python3
"""
Maakt de kaartstijl voor alle kaarten in de app: de vectorstijl "standaard" van de PDOK
BRT-Achtergrondkaart met eigen kleuren, palet "Zonlicht" (hoog contrast, voor buiten).

Dezelfde vectortegels en lettertypen van PDOK. Eerst worden alle vlak- en lijnkleuren verzacht;
daarna krijgen land, gebouwen, wegen, water en begroeiing de kleuren uit [PALET]:
- land (in de tegels ook erven, tuinen, akkers en bedrijventerrein) een lichte tint, zodat witte
  straten zich ervan onderscheiden;
- gebouwen duidelijk donkerder, straten wit met een donkere rand;
- stoepen, pleinen en bospaden ("overige weg") en sloten/beken (laag waterdeellijn), die in de
  PDOK-stijl ontbreken.
Labels blijven zoals ze zijn. Voorstellen en vergelijking: https://claude.ai/artifact/1oUXRRcBHB1fGKajkHtVj3

Gebruik:  python3 tools/make_pastel_style.py
Schrijft: app/src/main/assets/pdok-pastel.json
"""
import colorsys
import json
import re
import sys
import urllib.request
from pathlib import Path

STYLE_URL = "https://api.pdok.nl/kadaster/brt-achtergrondkaart/ogc/v1/styles/standaard__webmercatorquad?f=mapbox"
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/pdok-pastel.json"

# Alleen deze paint-eigenschappen worden verzacht; tekstkleuren blijven leesbaar.
SOFTEN = {"fill-color", "fill-outline-color", "line-color", "circle-color", "background-color"}
HEX = re.compile(r"^#([0-9a-fA-F]{6})$")

# Palet "Zonlicht". *_rand: de rand langs het vlak (wegen) of de omtrek (gebouwen).
PALET = dict(
    land="#EFECE4", bebouwd="#E1DACF", gebouw="#C2B6A7", gebouw_rand="#A3968A",
    straat="#FFFFFF", straat_rand="#A39A8D", lokaal="#FFFFFF", lokaal_rand="#978D7F",
    hoofd="#FFDF85", hoofd_rand="#BF9A3E", snel="#FFB65A", snel_rand="#BF7F33",
    overig="#F6F3EE", overig_rand="#BDB3A6", fietspad="#E9B3A8", tunnel="#E4DFD7",
    water="#8CC0E3", sloot="#6AA8D6", bos="#BCD7AB", heide="#DAC0D5", zand="#EEDFB1", gras="#D3E4C1",
    spoor="#857B70",
)
# Breedte (px) van de rand langs wegvlakken.
RAND_BREED = 2.0

ROADS_MAJOR = ["E-weg", "autosnelweg", "autosnelweg op brug", "autosnelweg oprit/afrit"]
ROADS_MAIN = ["hoofdweg", "hoofdweg op brug", "hoofdweg oprit/afrit",
              "regionale weg", "regionale weg op brug", "regionale weg oprit/afrit"]
ROADS_LOCAL = ["lokale weg", "lokale weg op brug"]
STREETS = ["straat", "straat op brug"]
TUNNELS = ["autosnelweg in tunnel", "regionale weg in tunnel", "lokale weg in tunnel", "hoofdweg in tunnel",
           "straat in tunnel", "weg in tunnel"]
# In de tegels heet dit "overige weg"; de PDOK-stijl zoekt op "overig" en tekende het daardoor niet.
OTHER = ["overige weg", "overig"]


def pastel(hex_color: str) -> str:
    r, g, b = (int(hex_color[i:i + 2], 16) / 255 for i in (1, 3, 5))
    h, l, s = colorsys.rgb_to_hls(r, g, b)
    s *= 0.55
    l += (1 - l) * 0.35
    r, g, b = colorsys.hls_to_rgb(h, l, s)
    return "#{:02X}{:02X}{:02X}".format(*(round(c * 255) for c in (r, g, b)))


def soften(value):
    if isinstance(value, str):
        return pastel(value) if HEX.match(value) else value
    if isinstance(value, list):
        return [soften(v) for v in value]
    return value


def match(pairs, default="transparent"):
    """["match", vistext, [waarden], kleur, ..., default]"""
    expr = ["match", ["get", "vistext"]]
    for keys, value in pairs:
        expr += [keys if len(keys) > 1 else keys[0], value]
    return expr + [default]


def road_colors(p, rim=False):
    k = (lambda a: p[a + "_rand"]) if rim else (lambda a: p[a])
    pairs = [(ROADS_MAJOR, k("snel")), (ROADS_MAIN, k("hoofd")), (ROADS_LOCAL, k("lokaal")), (STREETS, k("straat")),
             (OTHER, k("overig"))]
    pairs += [(["fietspad"], p["gebouw_rand"] if rim else p["fietspad"]), (TUNNELS, p["tunnel"])]
    return match(pairs)


def apply_palette(layers, p):
    """Kleurt de lagen volgens palet p en voegt de randen van wegvlakken en de sloten toe."""
    out = []
    for layer in layers:
        lid, paint = layer["id"], layer.setdefault("paint", {})
        if lid == "Onderlegger Nederland":
            # Tot en met tegelzoom 6 hebben de tegels geen waterdeelvlak: dan is "onderlegger Nederland"
            # het Nederlandse zeegebied (met IJsselmeer en Wadden) en "Nederland" het land erin.
            # Vanaf zoom 7 is de onderlegger land én zee en ligt de zee als waterdeelvlak "zee" erop.
            # Vectortegels laden op floor(zoom) (tileSize 512), dus de stap valt samen met de tegelwissel.
            hoog = match([(["land/grens (NL)", "onderlegger Nederland", "Nederland"], p["land"]), (["(zee)water"], p["water"])])
            laag = match([(["land/grens (NL)", "Nederland"], p["land"]), (["(zee)water", "onderlegger Nederland"], p["water"])])
            paint["fill-color"] = ["step", ["zoom"], laag, 7, hoog]
        elif lid == "waterdeelvlak":
            paint["fill-color"] = match([(["zee", "meer, plas", "waterloop", "droogvallend", "water onder brug"], p["water"])])
        elif lid == "Bodemgebruik":
            paint["fill-color"] = match([
                (["bos", "bos: dras, moeras, riet"], p["bos"]), (["heide", "heide: dras, moeras, riet"], p["heide"]),
                (["zand", "zand: dras, moeras, riet"], p["zand"]),
                (["grasland: dras, moeras, riet", "resterend: dras, moeras, riet"], p["gras"]),
                (["bebouwd gebied"], p["bebouwd"]), (["zee", "meer, plas"], p["water"]),
                (["steenglooing", "aanlegsteiger"], p["overig"])])
        elif lid == "Gebouw":
            paint["fill-color"] = p["gebouw"]
            paint["fill-outline-color"] = p["gebouw_rand"]
        elif lid == "wegdeellijn-contour":
            paint["line-color"] = road_colors(p, rim=True)
            paint["line-width"] = ["match", ["get", "vistext"], ["E-weg"], 5, ["autosnelweg", "autosnelweg op brug"], 4,
                                   ROADS_MAIN, 3.5, ROADS_LOCAL + STREETS, 2.5, 1]
        elif lid == "wegdeellijn":
            paint["line-color"] = road_colors(p)
            paint["line-width"] = ["match", ["get", "vistext"], ["E-weg"], 3, ["autosnelweg", "autosnelweg op brug"], 2,
                                   ROADS_MAIN, 2, ROADS_LOCAL + STREETS, 1.2, 1]
        elif lid == "wegdeelvlak":
            # Rand als lijn ónder het vlak: de vlakken bedekken de naden tussen aangrenzende stukken
            # weg, alleen de buitenrand blijft zichtbaar.
            out.append({"id": "wegdeelvlak-rand", "type": "line", "source": "brt", "source-layer": "wegdeelvlak",
                        "paint": {"line-color": road_colors(p, rim=True), "line-width": RAND_BREED}})
            paint["fill-color"] = road_colors(p)
            paint.pop("fill-outline-color", None)
        elif lid in ("spoorbaandeellijn", "metro", "tram"):
            paint["line-color"] = p["spoor"]
        out.append(layer)
        if lid == "waterdeelvlak":
            out.append({"id": "waterdeellijn", "type": "line", "source": "brt", "source-layer": "waterdeellijn",
                        "layout": {"line-join": "round", "line-cap": "round"},
                        "paint": {"line-color": p["sloot"], "line-width": [
                            "interpolate", ["linear"], ["zoom"],
                            13, ["match", ["get", "vistext"], "waterloop (3-6m)", 1.2, 0.6],
                            17, ["match", ["get", "vistext"], "waterloop (3-6m)", 4, 2]]}})
    return out


def main() -> None:
    with urllib.request.urlopen(STYLE_URL, timeout=30) as response:
        style = json.load(response)

    for layer in style["layers"]:
        paint = layer.get("paint", {})
        for key in SOFTEN & paint.keys():
            paint[key] = soften(paint[key])
        if layer["id"] == "straatnamen":
            # Witte rand: straatnamen blijven leesbaar boven wegen en gebouwen.
            paint["text-color"] = "#4A4A4A"
            paint["text-halo-color"] = "rgba(255,255,255,0.85)"
            paint["text-halo-width"] = 1.2

    style["layers"] = apply_palette(style["layers"], PALET)
    # Buiten Nederland en tijdens het laden geen zwart vlak.
    style["layers"].insert(0, {"id": "achtergrond", "type": "background", "paint": {"background-color": PALET["land"]}})
    style["name"] = "BRT Achtergrondkaart Zonlicht (afgeleid van PDOK standaard)"
    style.pop("center", None)
    style.pop("zoom", None)

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(style, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{len(style['layers'])} lagen geschreven naar {OUT}", file=sys.stderr)


if __name__ == "__main__":
    main()
