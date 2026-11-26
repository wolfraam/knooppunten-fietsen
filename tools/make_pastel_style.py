#!/usr/bin/env python3
"""
Maakt de kaartstijl voor de navigatiekaart: de vectorstijl "standaard" van de PDOK
BRT-Achtergrondkaart, met zachtere kleuren zodat hij lijkt op de pastel-rasterkaart.

PDOK heeft geen pastel-vectorstijl; deze stijl gebruikt dezelfde vectortegels en lettertypen
van PDOK, alleen de vlak- en lijnkleuren zijn verzacht. Labels blijven zoals ze zijn.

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
BACKGROUND = "#F4F3EF"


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

    # Buiten Nederland en tijdens het laden geen zwart vlak.
    style["layers"].insert(0, {"id": "achtergrond", "type": "background", "paint": {"background-color": BACKGROUND}})
    style["name"] = "BRT Achtergrondkaart pastel (afgeleid van PDOK standaard)"
    style.pop("center", None)
    style.pop("zoom", None)

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(style, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{len(style['layers'])} lagen geschreven naar {OUT}", file=sys.stderr)


if __name__ == "__main__":
    main()
