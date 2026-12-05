#!/usr/bin/env python3
"""Draws the TV's banner and icons from the logo, and writes its paths for the setup screens.

Usage: python3 tools/make_launcher_assets.py   (needs Pillow and numpy)

The logo is tools/logo.svg: the mark, a picture in two halves whose gap is a note's stem, with the
note's head and flag cut into them, above the name in Jost Bold. Its left half and the name are
silver and its right half slate. On a light background graphite takes silver's place, so the half
that stands out most is the same on either. Everything is drawn from the paths at the size it's
shown, never scaled from a bitmap. On the TV's home screen the logo stands on a deep graphite: the
banner shows all of it, the icon the mark alone, which every shape the system cuts it to keeps.
"""
import os
import re
import xml.etree.ElementTree as ET

import numpy as np
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "androidApp", "src", "main", "res")
LOGO = os.path.join(ROOT, "tools", "logo.svg")
LOGO_KT = os.path.join(ROOT, "layers", "setup", "src", "commonMain", "kotlin", "io", "github", "hazymorning",
                       "klangbild", "setup", "Logo.kt")
NS = "{http://www.w3.org/2000/svg}"

BACKDROP = "#111418"  # what the logo stands on in the launcher
GRAPHITE = "#1E2227"  # silver's place on a light background
WHITE = "#FFFFFF"


# Paths ---------------------------------------------------------------------------------------

def _curve(points, steps):
    """Points along a Bézier curve of any degree, the start left out."""
    p = np.asarray(points, dtype=np.float64)
    out = []
    for i in range(1, steps + 1):
        t = i / steps
        q = p
        while len(q) > 1:
            q = q[:-1] * (1 - t) + q[1:] * t
        out.append((q[0][0], q[0][1]))
    return out


def subpaths(d):
    """The closed outlines of an SVG path made of M, L, H, V, C, Q and Z (all absolute, as the
    logo's are), as lists of points."""
    tokens = re.findall(r"[MLHVCQZ]|-?(?:\d+\.?\d*|\.\d+)(?:e-?\d+)?", d)
    out, pts, i, cmd = [], [], 0, None
    x = y = 0.0
    while i < len(tokens):
        if tokens[i] in "MLHVCQZ":
            cmd = tokens[i]
            i += 1
            if cmd == "Z":
                if pts:
                    out.append(pts)
                pts = []
                continue
        n = [float(v) for v in tokens[i:i + {"M": 2, "L": 2, "H": 1, "V": 1, "C": 6, "Q": 4}[cmd]]]
        i += len(n)
        if cmd == "M":
            if pts:
                out.append(pts)
            x, y = n
            pts = [(x, y)]
            cmd = "L"  # more pairs after a move draw lines
        elif cmd == "L":
            x, y = n
            pts.append((x, y))
        elif cmd == "H":
            x = n[0]
            pts.append((x, y))
        elif cmd == "V":
            y = n[0]
            pts.append((x, y))
        elif cmd == "C":
            pts += _curve([(x, y), n[0:2], n[2:4], n[4:6]], 16)
            x, y = n[4:6]
        elif cmd == "Q":
            pts += _curve([(x, y), n[0:2], n[2:4]], 12)
            x, y = n[2:4]
    if pts:
        out.append(pts)
    return out


def _transform(value):
    """An SVG transform made of translate and scale, as a matrix (a, b, c, d, e, f)."""
    m = np.eye(3)
    for name, args in re.findall(r"(translate|scale)\(([^)]*)\)", value or ""):
        v = [float(a) for a in re.split(r"[\s,]+", args.strip())]
        if name == "translate":
            step = np.array([[1, 0, v[0]], [0, 1, v[1] if len(v) > 1 else 0], [0, 0, 1]])
        else:
            step = np.array([[v[0], 0, 0], [0, v[1] if len(v) > 1 else v[0], 0], [0, 0, 1]])
        m = m @ step
    return m


def shapes(svg):
    """The filled paths of [svg] in its own units: (fill, path data, matrix) each, in order."""
    out = []

    def walk(node, fill, matrix):
        fill = node.get("fill", fill)
        matrix = matrix @ _transform(node.get("transform"))
        if node.tag == NS + "path":
            out.append((fill, node.get("d"), matrix))
        for child in node:
            walk(child, fill, matrix)

    walk(ET.parse(svg).getroot(), "#000000", np.eye(3))
    return out


def outlines(d, matrix):
    """The outlines of path data [d] with [matrix] applied."""
    return [[tuple((matrix @ (px, py, 1))[:2]) for px, py in sub] for sub in subpaths(d)]


def coverage(polygons, w, h, ss=8):
    """How much of each of [w] × [h] pixels the [polygons] (in pixels) cover, from 0 to 1, by
    the nonzero rule as SVG fills, with [ss] × [ss] samples a pixel."""
    W, H = w * ss, h * ss
    diff = np.zeros((H, W + 1), dtype=np.int32)
    for poly in polygons:
        p = np.asarray(poly, dtype=np.float64) * ss
        x0, y0 = p[:, 0], p[:, 1]
        x1, y1 = np.roll(x0, -1), np.roll(y0, -1)
        sign = np.sign(y1 - y0).astype(np.int32)
        # The rows whose sample centers lie between an edge's ends, and where it crosses them.
        r0 = np.clip(np.ceil(np.minimum(y0, y1) - 0.5), 0, H).astype(np.int64)
        r1 = np.clip(np.ceil(np.maximum(y0, y1) - 0.5), 0, H).astype(np.int64)
        count = np.where(sign != 0, r1 - r0, 0)
        edge = np.repeat(np.arange(len(p)), count)
        rows = r0[edge] + np.arange(count.sum()) - np.repeat(np.cumsum(count) - count, count)
        t = (rows + 0.5 - y0[edge]) / (y1[edge] - y0[edge])
        xs = x0[edge] + t * (x1[edge] - x0[edge])
        cols = np.clip(np.ceil(xs - 0.5), 0, W).astype(np.int64)
        np.add.at(diff, (rows, cols), sign[edge])
    inside = np.cumsum(diff[:, :W], axis=1) != 0
    return inside.reshape(h, ss, w, ss).mean(axis=(1, 3))


def paint(img, polygons, color):
    """Fills [polygons] on [img] (an h × w × 3 float array, sRGB) with [color]."""
    h, w = img.shape[:2]
    a = coverage(polygons, w, h)[..., None]
    img[:] = img * (1 - a) + np.asarray(color, dtype=np.float64) * a


# The logo ------------------------------------------------------------------------------------

def _bounds(polygons):
    p = np.concatenate([np.asarray(poly) for poly in polygons])
    return p[:, 0].min(), p[:, 1].min(), p[:, 0].max(), p[:, 1].max()


def rgb(color):
    return tuple(int(color[i:i + 2], 16) for i in (1, 3, 5))


_LOGO = shapes(LOGO)  # the mark's left half, its right half and the name, 100 units wide
(SILVER, LEFT, _), (SLATE, RIGHT, _), (_, NAME, _) = _LOGO
HEIGHT = float(ET.parse(LOGO).getroot().get("viewBox").split()[3])
MARK_HEIGHT = _bounds(subpaths(LEFT) + subpaths(RIGHT))[3]

ICON_MARK = 54  # the mark's width in the launcher icon (dp)


def banner(path, w=320, h=180, mark=112):
    """The whole logo on the backdrop, its mark [mark] px wide, in the banner's middle. Its left
    and top edges fall on whole pixels."""
    k = mark / 100
    dx, dy = (w - mark) // 2, round((h - HEIGHT * k) / 2)
    img = np.zeros((h, w, 3))
    img[:] = rgb(BACKDROP)
    for fill, d, m in _LOGO:
        paint(img, [[(dx + x * k, dy + y * k) for x, y in poly] for poly in outlines(d, m)], rgb(fill))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    Image.fromarray(np.round(img).astype(np.uint8), "RGB").save(path, optimize=True)


def _number(v):
    return f"{v:.4f}".rstrip("0").rstrip(".")


def vector(path, comment, side, width, parts):
    """The mark as a vector drawable of [side] dp, [width] dp wide in its middle, each of its
    [parts] (a color and path data) a path of its own."""
    k = width / 100
    body = "\n".join(
        f'        <path\n            android:fillColor="#FF{color[1:]}"\n            android:pathData="{d}" />'
        for color, d in parts
    )
    xml = f"""<?xml version="1.0" encoding="utf-8"?>
<!-- {comment} Made by tools/make_launcher_assets.py from tools/logo.svg. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{side}dp"
    android:height="{side}dp"
    android:viewportWidth="{side}"
    android:viewportHeight="{side}">
    <group
        android:translateX="{_number((side - width) / 2)}"
        android:translateY="{_number((side - MARK_HEIGHT * k) / 2)}"
        android:scaleX="{_number(k)}"
        android:scaleY="{_number(k)}">
{body}
    </group>
</vector>
"""
    with open(path, "w") as f:
        f.write(xml)


def colors(path):
    """The icon's background as a color resource."""
    with open(path, "w") as f:
        f.write(f"""<?xml version="1.0" encoding="utf-8"?>
<!-- Made by tools/make_launcher_assets.py. -->
<resources>
    <!-- The graphite behind the launcher icon's mark (mipmap-anydpi/ic_launcher.xml). -->
    <color name="icon_background">#FF{BACKDROP[1:]}</color>
</resources>
""")


def kotlin(path):
    """The logo's paths and colors for the setup screens."""
    def argb(color):
        return f"0xFF{color[1:]}.toInt()"

    with open(path, "w") as f:
        f.write(f"""// Made by tools/make_launcher_assets.py from tools/logo.svg.
package io.github.hazymorning.klangbild.setup

/**
 * The logo both setup screens show, as path data [WIDTH] by [HEIGHT]: the mark's left half and the
 * name in [LEAD], its right half in [QUIET]. The lead is [SILVER] on a dark background and
 * [GRAPHITE] on a light one, the other half [SLATE] on either.
 */
object Logo {{
    const val WIDTH = 100f
    const val HEIGHT = {_number(HEIGHT)}f
    const val LEAD = "{LEFT}{NAME}"
    const val QUIET = "{RIGHT}"
    const val SILVER = {argb(SILVER)}
    const val SLATE = {argb(SLATE)}
    const val GRAPHITE = {argb(GRAPHITE)}
}}
""")


if __name__ == "__main__":
    banner(os.path.join(RES, "drawable-xhdpi", "banner.png"))
    # The icon's layers are 108 dp, of which the system shows the middle 72 in its own shape and
    # every shape keeps a circle of 66. The mark, ICON_MARK dp wide in the middle, stays inside it.
    vector(os.path.join(RES, "drawable", "ic_launcher_foreground.xml"),
           "The mark for the launcher icon, on graphite (mipmap-anydpi/ic_launcher.xml).",
           108, ICON_MARK, [(SILVER, LEFT), (SLATE, RIGHT)])
    colors(os.path.join(RES, "values", "colors.xml"))
    vector(os.path.join(RES, "drawable", "ic_notification.xml"),
           "The mark for the speaker's notification (Android needs an icon there).",
           24, 20, [(WHITE, LEFT), (WHITE, RIGHT)])
    kotlin(LOGO_KT)
    print("ok")
