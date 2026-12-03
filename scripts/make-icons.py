#!/usr/bin/env python3
"""
Draws the Tellora icon (a phone and a laptop linked by a signal) and writes
every copy the three apps use:

  macOS    macos/Tellora/Assets.xcassets/AppIcon.appiconset/icon_*.png
  Windows  windows/src/main/resources/icon.png, tray.png  (the .ico is made
           from the Mac PNGs by scripts/build-windows.sh)
  Android  res/drawable/ic_launcher_{background,foreground}.xml (adaptive
           icon vectors) and res/mipmap-*/ic_launcher[_round].webp

The artwork is defined once on a 100×100 grid (GEOMETRY below) and either
rasterised with Pillow or written out as Android vector paths.

Usage: python3 scripts/make-icons.py   (needs Pillow)
"""
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent

# Colours
TOP = (124, 77, 255)       # violet
BOTTOM = (40, 20, 110)     # deep indigo
WHITE = (255, 255, 255, 255)
SIGNAL = (255, 200, 90, 255)

# ── Geometry on a 100×100 grid (content is centred in it) ─────────────────
STROKE = 5.0
PHONE = dict(x=6, y=16, w=27, h=68, r=7)                 # outline
PHONE_BAR = (15.5, 76, 23.5, 76)                         # home indicator line
SCREEN = dict(x=51, y=28, w=41, h=34, r=4.5)             # laptop lid, outline
BASE = dict(x=45, y=67, w=53, h=7, r=3.5)                # laptop base, filled
SIGNAL_CENTER = (36.5, 47)                               # waves radiate right from here
SIGNAL_DOT_R = 2.9
WAVES = [(6.0, 3.4), (10.5, 3.4)]                        # (radius, stroke)
WAVE_SPAN = 48                                           # degrees either side of horizontal


def draw_artwork(d: ImageDraw.ImageDraw, ox: float, oy: float, s: float):
    """Draws the 100-unit artwork with its origin at (ox, oy), scaled by s px/unit."""
    def P(x, y):
        return ox + x * s, oy + y * s

    def rrect(g, **kw):
        x0, y0 = P(g["x"], g["y"])
        x1, y1 = P(g["x"] + g["w"], g["y"] + g["h"])
        d.rounded_rectangle([x0, y0, x1, y1], radius=g["r"] * s, **kw)

    rrect(PHONE, outline=WHITE, width=round(STROKE * s))
    x0, y0 = P(PHONE_BAR[0], PHONE_BAR[1])
    x1, y1 = P(PHONE_BAR[2], PHONE_BAR[3])
    w = 3 * s
    d.rounded_rectangle([x0, y0 - w / 2, x1, y1 + w / 2], radius=w / 2, fill=WHITE)
    rrect(SCREEN, outline=WHITE, width=round(STROKE * s))
    rrect(BASE, fill=WHITE)

    cx, cy = P(*SIGNAL_CENTER)
    r = SIGNAL_DOT_R * s
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=SIGNAL)
    for radius, width in WAVES:
        R = radius * s
        d.arc([cx - R, cy - R, cx + R, cy + R], start=-WAVE_SPAN, end=WAVE_SPAN,
              fill=SIGNAL, width=round(width * s))


def gradient(size: int) -> Image.Image:
    strip = Image.new("RGB", (1, 256))
    for y in range(256):
        t = y / 255
        strip.putpixel((0, y), tuple(round(TOP[i] + (BOTTOM[i] - TOP[i]) * t) for i in range(3)))
    return strip.resize((size, size)).convert("RGBA")


def render(size: int, shape: str, content: float, pad: float = 0.0) -> Image.Image:
    """shape: 'squircle' (macOS / Windows), 'square' or 'circle' (legacy Android).
    content: fraction of the canvas the 100-unit artwork spans."""
    ss = 4
    n = size * ss
    art = gradient(n)
    d = ImageDraw.Draw(art)
    s = n * content / 100
    off = (n - 100 * s) / 2
    draw_artwork(d, off, off, s)

    mask = Image.new("L", (n, n), 0)
    md = ImageDraw.Draw(mask)
    p = n * pad
    if shape == "squircle":
        md.rounded_rectangle([p, p, n - p, n - p], radius=(n - 2 * p) * 0.225, fill=255)
    elif shape == "circle":
        md.ellipse([p, p, n - p, n - p], fill=255)
    else:
        md.rounded_rectangle([p, p, n - p, n - p], radius=(n - 2 * p) * 0.12, fill=255)
    out = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    out.paste(art, (0, 0), mask)
    return out.resize((size, size), Image.LANCZOS)


# ── Android vectors ───────────────────────────────────────────────────────

def vector_paths() -> str:
    """Foreground paths on the 108dp adaptive-icon canvas, content in the 66dp safe zone."""
    s = 0.60                      # 100 units → 60dp
    o = 54 - 50 * s               # centre the grid
    f = lambda v: f"{o + v * s:.2f}"
    k = lambda v: f"{v * s:.2f}"

    def rrect_path(g):
        x, y, w, h, r = g["x"], g["y"], g["w"], g["h"], g["r"]
        return (f"M{f(x + r)},{f(y)} L{f(x + w - r)},{f(y)} "
                f"A{k(r)},{k(r)} 0 0,1 {f(x + w)},{f(y + r)} L{f(x + w)},{f(y + h - r)} "
                f"A{k(r)},{k(r)} 0 0,1 {f(x + w - r)},{f(y + h)} L{f(x + r)},{f(y + h)} "
                f"A{k(r)},{k(r)} 0 0,1 {f(x)},{f(y + h - r)} L{f(x)},{f(y + r)} "
                f"A{k(r)},{k(r)} 0 0,1 {f(x + r)},{f(y)} Z")

    import math
    cx, cy = SIGNAL_CENTER
    waves = []
    for radius, width in WAVES:
        a = math.radians(WAVE_SPAN)
        x0, y0 = cx + radius * math.cos(-a), cy + radius * math.sin(-a)
        x1, y1 = cx + radius * math.cos(a), cy + radius * math.sin(a)
        waves.append((f"M{f(x0)},{f(y0)} A{k(radius)},{k(radius)} 0 0,1 {f(x1)},{f(y1)}", width))
    r = SIGNAL_DOT_R
    dot = (f"M{f(cx - r)},{f(cy)} A{k(r)},{k(r)} 0 1,0 {f(cx + r)},{f(cy)} "
           f"A{k(r)},{k(r)} 0 1,0 {f(cx - r)},{f(cy)} Z")

    def stroke(path, width, color="#FFFFFFFF"):
        return (f'    <path\n        android:pathData="{path}"\n        android:strokeColor="{color}"\n'
                f'        android:strokeWidth="{k(width)}"\n        android:strokeLineCap="round"\n'
                f'        android:strokeLineJoin="round" />\n')

    def fill(path, color="#FFFFFFFF"):
        return f'    <path\n        android:pathData="{path}"\n        android:fillColor="{color}" />\n'

    bar = f"M{f(PHONE_BAR[0])},{f(PHONE_BAR[1])} L{f(PHONE_BAR[2])},{f(PHONE_BAR[3])}"
    out = "    <!-- Phone -->\n" + stroke(rrect_path(PHONE), STROKE) + stroke(bar, 3)
    out += "    <!-- Laptop -->\n" + stroke(rrect_path(SCREEN), STROKE) + fill(rrect_path(BASE))
    out += "    <!-- Signal -->\n" + fill(dot, "#FFFFC85A")
    for path, width in waves:
        out += stroke(path, width, "#FFFFC85A")
    return out


def write_android():
    res = ROOT / "android/app/src/main/res"
    (res / "drawable/ic_launcher_foreground.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Tellora mark: a phone and a laptop linked by a signal.\n"
        "     Generated by scripts/make-icons.py; edit the geometry there. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n    android:height="108dp"\n'
        '    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
        + vector_paths() + "</vector>\n")
    hexc = lambda c: "#FF%02X%02X%02X" % c[:3]
    (res / "drawable/ic_launcher_background.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Tellora icon background: violet to deep indigo, matching the Mac and\n"
        "     Windows icons. Generated by scripts/make-icons.py. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:width="108dp"\n    android:height="108dp"\n'
        '    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
        '    <path android:pathData="M0,0h108v108h-108z">\n'
        '        <aapt:attr name="android:fillColor">\n'
        '            <gradient\n                android:type="linear"\n'
        '                android:startX="54" android:startY="0"\n'
        '                android:endX="54" android:endY="108"\n'
        f'                android:startColor="{hexc(TOP)}"\n'
        f'                android:endColor="{hexc(BOTTOM)}" />\n'
        "        </aapt:attr>\n    </path>\n</vector>\n")
    # Legacy bitmaps (only used before Android 8; kept in step anyway).
    for folder, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
        render(size, "square", 0.62, pad=0.04).save(res / f"mipmap-{folder}/ic_launcher.webp", lossless=True)
        render(size, "circle", 0.56, pad=0.04).save(res / f"mipmap-{folder}/ic_launcher_round.webp", lossless=True)


def write_mac():
    iconset = ROOT / "macos/Tellora/Assets.xcassets/AppIcon.appiconset"
    big = render(1024, "squircle", 0.56, pad=0.098)
    for base in (16, 32, 128, 256, 512):
        for scale in (1, 2):
            px = base * scale
            name = f"icon_{base}x{base}{'@2x' if scale == 2 else ''}.png"
            if not (iconset / name).exists() and px != 1024:
                continue
            img = big if px == 1024 else big.resize((px, px), Image.LANCZOS)
            img.save(iconset / name)


def write_windows():
    res = ROOT / "windows/src/main/resources"
    render(256, "squircle", 0.60, pad=0.04).save(res / "icon.png")
    render(32, "squircle", 0.66, pad=0.02).save(res / "tray.png")


if __name__ == "__main__":
    write_mac()
    write_windows()
    write_android()
    render(512, "squircle", 0.56, pad=0.098).save(ROOT / "scripts/.icon-preview.png")
    print("Icons written.")
