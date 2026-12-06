#!/usr/bin/env python3
"""Draws the TV's banner and icons from the logo, and writes its paths and colors for the setup
screens.

Usage: python3 tools/make_launcher_assets.py   (needs Pillow and numpy)

The logo is tools/logo.svg: the mark, a picture in two halves whose gap is a note's stem, with the
note's head and flag cut into them, above the name in Jost Medium. Its left half and the name have
the beige the setup card's paper shows on screen, its right half the setup code's white at 32%
opacity. On a light background the card's ink takes the place of both. Everything is drawn from
the paths at the size it's shown, never scaled from a bitmap. On the TV's home screen the logo
stands on a dark, warm gradient, in the banner and in the icon, where it leaves room around it in
every shape the system cuts the icon to.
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

GRADIENT = ("#32302E", "#1C1A19")  # what the logo stands on in the launcher, from top to bottom
INK = "#1B1713"  # the logo on a light background: the setup card's ink as it shows there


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
    """The filled paths of [svg] in its own units: (fill, fill opacity, path data, matrix) each, in
    order."""
    out = []

    def walk(node, fill, opacity, matrix):
        fill = node.get("fill", fill)
        opacity = float(node.get("fill-opacity", opacity))
        matrix = matrix @ _transform(node.get("transform"))
        if node.tag == NS + "path":
            out.append((fill, opacity, node.get("d"), matrix))
        for child in node:
            walk(child, fill, opacity, matrix)

    walk(ET.parse(svg).getroot(), "#000000", 1.0, np.eye(3))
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


def paint(img, polygons, color, opacity=1.0):
    """Fills [polygons] on [img] (an h × w × 3 float array, sRGB) with [color] at [opacity]."""
    h, w = img.shape[:2]
    a = coverage(polygons, w, h)[..., None] * opacity
    img[:] = img * (1 - a) + np.asarray(color, dtype=np.float64) * a


# The logo ------------------------------------------------------------------------------------

def _bounds(polygons):
    p = np.concatenate([np.asarray(poly) for poly in polygons])
    return p[:, 0].min(), p[:, 1].min(), p[:, 0].max(), p[:, 1].max()


def rgb(color):
    return tuple(int(color[i:i + 2], 16) for i in (1, 3, 5))


def argb(color, opacity=1.0):
    """[color] at [opacity] as #AARRGGBB, the way Android writes colors."""
    return f"#{round(opacity * 255):02X}{color[1:]}"


_LOGO = shapes(LOGO)  # the mark's left half, its right half and the name, 100 units wide
(BEIGE, _, LEFT, _), (WHITE, QUIET_OPACITY, RIGHT, _), (_, _, NAME, _) = _LOGO
# The lead (the mark's left half and the name) and the quiet half, on a dark and on a light background.
LEAD_ON_DARK, QUIET_ON_DARK = argb(BEIGE), argb(WHITE, QUIET_OPACITY)
LEAD_ON_LIGHT, QUIET_ON_LIGHT = argb(INK), argb(INK, QUIET_OPACITY)
HEIGHT = float(ET.parse(LOGO).getroot().get("viewBox").split()[3])
MARK_HEIGHT = _bounds(subpaths(LEFT) + subpaths(RIGHT))[3]
# Where the name stands: the bottom of its K. The g's tail hangs below, so wherever the logo stands
# on its own, it's centered from the mark's top to here.
BASELINE = _bounds(subpaths(NAME)[:1])[3]

ICON_LOGO = 42  # the logo's width in the launcher icon (dp)


def banner(path, w=320, h=180, logo=104):
    """The logo on the gradient, [logo] px wide, in the banner's middle. Its left and top edges
    fall on whole pixels. A fixed noise of less than a step keeps the gradient from banding."""
    k = logo / 100
    dx, dy = (w - logo) // 2, round((h - BASELINE * k) / 2)
    top, bottom = (np.asarray(rgb(c), dtype=np.float64) for c in GRADIENT)
    v = ((np.arange(h) + 0.5) / h)[:, None, None]
    img = top * (1 - v) + bottom * v + np.zeros((1, w, 1))
    for fill, opacity, d, m in _LOGO:
        paint(img, [[(dx + x * k, dy + y * k) for x, y in poly] for poly in outlines(d, m)], rgb(fill), opacity)
    img += np.random.default_rng(0).random((h, w, 1)) - 0.5
    os.makedirs(os.path.dirname(path), exist_ok=True)
    Image.fromarray(np.round(np.clip(img, 0, 255)).astype(np.uint8), "RGB").save(path, optimize=True)


def _number(v):
    return f"{v:.4f}".rstrip("0").rstrip(".")


def vector(path, comment, side, width, height, parts):
    """[parts] of the logo (a color as #AARRGGBB and path data each) as a vector drawable of
    [side] dp, [width] dp wide, with its top [height] units in the middle."""
    k = width / 100

    def element(color, d):
        attributes = f'android:fillColor="{color}"\n            android:pathData="{d}"'
        if len(d) <= 800:  # where lint starts to warn
            return f"        <path\n            {attributes} />"
        return ("        <!-- Long, but drawn once: icons are kept as pictures. -->\n"
                f'        <path\n            {attributes}\n            tools:ignore="VectorPath" />')

    body = "\n".join(element(color, d) for color, d in parts)
    tools = '\n    xmlns:tools="http://schemas.android.com/tools"' if "tools:ignore" in body else ""
    xml = f"""<?xml version="1.0" encoding="utf-8"?>
<!-- {comment} Made by tools/make_launcher_assets.py from tools/logo.svg. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"{tools}
    android:width="{side}dp"
    android:height="{side}dp"
    android:viewportWidth="{side}"
    android:viewportHeight="{side}">
    <group
        android:translateX="{_number((side - width) / 2)}"
        android:translateY="{_number((side - height * k) / 2)}"
        android:scaleX="{_number(k)}"
        android:scaleY="{_number(k)}">
{body}
    </group>
</vector>
"""
    with open(path, "w") as f:
        f.write(xml)


def background(path):
    """The launcher icon's background: the gradient, from the top of the part the system shows
    to its bottom."""
    top, bottom = GRADIENT
    with open(path, "w") as f:
        f.write(f"""<?xml version="1.0" encoding="utf-8"?>
<!-- What the launcher icon's logo stands on (mipmap-anydpi/ic_launcher.xml). Made by tools/make_launcher_assets.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0 0H108V108H0Z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:type="linear"
                android:startX="54"
                android:startY="18"
                android:endX="54"
                android:endY="90"
                android:startColor="#FF{top[1:]}"
                android:endColor="#FF{bottom[1:]}" />
        </aapt:attr>
    </path>
</vector>
""")


def kotlin(path):
    """The logo's paths and colors for the setup screens."""
    def literal(color):
        # Above 0x7FFFFFFF the literal is a Long.
        return f"0x{color[1:]}" + (".toInt()" if int(color[1:3], 16) >= 0x80 else "")

    with open(path, "w") as f:
        f.write(f"""// Made by tools/make_launcher_assets.py from tools/logo.svg.
package io.github.hazymorning.klangbild.setup

/**
 * The logo both setup screens show, as path data [WIDTH] by [HEIGHT]: the mark's left half and the
 * name in [LEAD], its right half in [QUIET], each with its color (ARGB) on a dark and on a light
 * background.
 */
object Logo {{
    const val WIDTH = 100f
    const val HEIGHT = {_number(HEIGHT)}f
    const val LEAD = "{LEFT}{NAME}"
    const val QUIET = "{RIGHT}"
    const val LEAD_ON_DARK = {literal(LEAD_ON_DARK)}
    const val QUIET_ON_DARK = {literal(QUIET_ON_DARK)}
    const val LEAD_ON_LIGHT = {literal(LEAD_ON_LIGHT)}
    const val QUIET_ON_LIGHT = {literal(QUIET_ON_LIGHT)}
}}
""")


if __name__ == "__main__":
    banner(os.path.join(RES, "drawable-xhdpi", "banner.png"))
    # The icon's layers are 108 dp, of which the system shows the middle 72 in its own shape and
    # every shape keeps a circle of 66. The logo, ICON_LOGO dp wide in the middle, stays well inside it.
    vector(os.path.join(RES, "drawable", "ic_launcher_foreground.xml"),
           "The logo for the launcher icon, on its gradient (mipmap-anydpi/ic_launcher.xml).",
           108, ICON_LOGO, BASELINE, [(LEAD_ON_DARK, LEFT), (QUIET_ON_DARK, RIGHT), (LEAD_ON_DARK, NAME)])
    background(os.path.join(RES, "drawable", "ic_launcher_background.xml"))
    # The mark alone, since the name couldn't be read at this size. Only its shape counts, since
    # the system colors it, so both halves are whole.
    vector(os.path.join(RES, "drawable", "ic_notification.xml"),
           "The mark for the speaker's notification (Android needs an icon there).",
           24, 20, MARK_HEIGHT, [("#FFFFFFFF", LEFT), ("#FFFFFFFF", RIGHT)])
    kotlin(LOGO_KT)
    print("ok")
