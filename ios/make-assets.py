#!/usr/bin/env python3
"""Turns the Android vector drawables into the iOS asset catalogs. Run again if a drawable changes."""
import json, pathlib, subprocess, tempfile, xml.etree.ElementTree as ET

here = pathlib.Path(__file__).resolve().parent
source = here.parent / "app/src/main/res/drawable"
A = "{http://schemas.android.com/apk/res/android}"
INFO = {"author": "xcode", "version": 1}


def shapes(node):
    out = ""
    for n in node:
        g = lambda k, d=None: n.get(A + k, d)
        if n.tag == "group":
            out += f'<g transform="translate({g("translateX", 0)} {g("translateY", 0)}) scale({g("scaleX", 1)} {g("scaleY", 1)})">{shapes(n)}</g>'
        elif n.tag == "path":
            rule = ' fill-rule="evenodd"' if g("fillType") == "evenOdd" else ""
            stroke = f' stroke="{colour(g("strokeColor"))}" stroke-width="{g("strokeWidth")}" stroke-linecap="{g("strokeLineCap", "butt")}" stroke-linejoin="{g("strokeLineJoin", "miter")}"' if g("strokeColor") else ""
            out += f'<path d="{g("pathData")}" fill="{colour(g("fillColor")) if g("fillColor") else "none"}"{rule}{stroke}/>'
    return out


def colour(c):
    if not c.startswith("#"):
        return "#000000"
    return "#" + c[-6:]


def svg(name, back=""):
    root = ET.parse(source / f"{name}.xml").getroot()
    w, h = root.get(A + "viewportWidth"), root.get(A + "viewportHeight")
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">{back}{shapes(root)}</svg>'


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(data if isinstance(data, str) else json.dumps(data, indent=2) + "\n")


cat = here / "Shared/Art.xcassets"
write(cat / "Contents.json", {"info": INFO})
for f in sorted(source.glob("*.xml")):
    if f.stem in ("ic_foreground", "ic_monochrome"):
        continue
    write(cat / f"{f.stem}.imageset/{f.stem}.svg", svg(f.stem))
    tint = "original" if f.stem.startswith("gull") or f.stem == "ic_warning_ink" else "template"
    write(cat / f"{f.stem}.imageset/Contents.json", {"images": [{"filename": f"{f.stem}.svg", "idiom": "universal"}], "info": INFO,
          "properties": {"preserves-vector-representation": True, "template-rendering-intent": tint}})

app = here / "Skyline/Assets.xcassets"
write(app / "Contents.json", {"info": INFO})
write(app / "AppIcon.appiconset/Contents.json", {"images": [{"filename": "icon.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}], "info": INFO})
with tempfile.TemporaryDirectory() as tmp:
    # Android launchers show the middle 72 of the 108 units.
    icon = svg("ic_foreground", '<rect width="108" height="108" fill="#93BECB"/>').replace('width="108" height="108" viewBox="0 0 108 108"', 'width="1024" height="1024" viewBox="18 18 72 72"')
    p = pathlib.Path(tmp) / "icon.svg"
    p.write_text(icon)
    subprocess.run(["swift", str(here / "render-icon.swift"), str(p), str(app / "AppIcon.appiconset/icon.png")], check=True)
