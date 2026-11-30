#!/usr/bin/env python3
"""Generates icons for the Pebble appstore, the watch launcher and Android.

Run from the repo root:  python3 store/tools/make_art.py
Everything is drawn from the same geometry in unit coordinates (0..1) and
supersampled, so each size is crisp.
"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SS = 8  # supersampling factor

BLUE = (10, 155, 235)
BLUE_DARK = (6, 92, 160)
WHITE = (255, 255, 255)
PEBBLE = (236, 240, 243)
PEBBLE_SHADE = (176, 190, 200)

# Skip geometry: touch-down points on the water line, shrinking arcs, then the
# pebble in flight on the last arc.
WATER_Y = 0.70
TOUCH = [0.14, 0.44, 0.66]
PEAKS = [0.30, 0.47]           # apex y of arc between consecutive touches
RIPPLE_RX = [0.11, 0.085, 0.06]
PEBBLE_C = (0.80, 0.53)
PEBBLE_R = (0.11, 0.075)


def parabola(x0, x1, y_base, y_peak, n=60, t_end=1.0):
    pts = []
    for i in range(n + 1):
        t = t_end * i / n
        x = x0 + (x1 - x0) * t
        y = y_base - (y_base - y_peak) * 4 * t * (1 - t)
        pts.append((x, y))
    return pts


def draw_scene(d, size, ox, oy, scale, line_w, color_line, color_ripple, pebble, shade, simple=False):
    """Draw into ImageDraw `d`; geometry unit square mapped to (ox, oy, scale)."""
    P = lambda x, y: (ox + x * scale, oy + y * scale)
    w = max(1, int(line_w * scale))

    # Ripples (ellipse outlines) at each touch-down.
    for x, rx in zip(TOUCH, RIPPLE_RX):
        ry = rx * 0.34
        box = [P(x - rx, WATER_Y - ry), P(x + rx, WATER_Y + ry)]
        d.ellipse(box, outline=color_ripple, width=max(1, int(w * 0.55)))
        if not simple:
            rx2 = rx * 0.5
            ry2 = ry * 0.5
            d.ellipse([P(x - rx2, WATER_Y - ry2), P(x + rx2, WATER_Y + ry2)], outline=color_ripple, width=max(1, int(w * 0.45)))

    # Bounce arcs (dashed in the full icon, solid when tiny).
    arcs = [parabola(TOUCH[0], TOUCH[1], WATER_Y, PEAKS[0]),
            parabola(TOUCH[1], TOUCH[2], WATER_Y, PEAKS[1])]
    # Last arc: from the final touch rising to the pebble.
    x0, x1 = TOUCH[2], TOUCH[2] + 2 * (PEBBLE_C[0] - TOUCH[2])
    peak = 0.40
    last = parabola(x0, x1, WATER_Y, peak, t_end=0.5 * 0.92)
    arcs.append(last)
    for pts in arcs:
        pts = [P(*p) for p in pts]
        if True:  # solid arcs read better than dashes at every size
            d.line(pts, fill=color_line, width=w, joint="curve")
        else:
            # dashes: every other ~5 segments
            seg = 5
            for i in range(0, len(pts) - 1, seg * 2):
                d.line(pts[i:i + seg + 1], fill=color_line, width=w, joint="curve")

    # The pebble, slightly tilted via a polygon.
    import math
    cx, cy = PEBBLE_C
    rx, ry = PEBBLE_R
    tilt = math.radians(-14)
    def ell(rxx, ryy, dx=0.0, dy=0.0):
        out = []
        for i in range(72):
            a = 2 * math.pi * i / 72
            x, y = rxx * math.cos(a), ryy * math.sin(a)
            xr = x * math.cos(tilt) - y * math.sin(tilt)
            yr = x * math.sin(tilt) + y * math.cos(tilt)
            out.append(P(cx + xr + dx, cy + yr + dy))
        return out
    if shade is not None:
        d.polygon(ell(rx, ry), fill=shade)
        d.polygon(ell(rx * 0.92, ry * 0.78, -0.006, -0.012), fill=pebble)
    else:
        d.polygon(ell(rx, ry), fill=pebble)


# Bounding box of the scene in unit coords (x0, y0, x1, y1).
CONTENT = (0.03, 0.30, 0.91, 0.74)


def fit(S, frac):
    """(ox, oy, scale) that centres CONTENT in an S-px square at `frac` width."""
    x0, y0, x1, y1 = CONTENT
    scale = S * frac / (x1 - x0)
    ox = S / 2 - (x0 + x1) / 2 * scale
    oy = S / 2 - (y0 + y1) / 2 * scale
    return ox, oy, scale


def rounded_bg(size, radius_frac=0.22):
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    # vertical gradient
    grad = Image.new("RGBA", (size, size))
    gd = ImageDraw.Draw(grad)
    for y in range(size):
        t = y / (size - 1)
        c = tuple(int(BLUE[i] * (1 - t) + BLUE_DARK[i] * t) for i in range(3)) + (255,)
        gd.line([(0, y), (size, y)], fill=c)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size - 1, size - 1], radius=int(size * radius_frac), fill=255)
    img.paste(grad, (0, 0), mask)
    return img


def store_icon(px, simple=False, square=False):
    S = px * SS
    img = rounded_bg(S, 0 if square else 0.22)
    d = ImageDraw.Draw(img)
    ox, oy, sc = fit(S, 0.80)
    draw_scene(d, S, ox, oy, sc, 0.04 if not simple else 0.05,
               WHITE, (255, 255, 255, 170), PEBBLE, PEBBLE_SHADE, simple=simple)
    return img.resize((px, px), Image.LANCZOS)


def menu_icon():
    """25x25 launcher icon drawn with aliased primitives for crisp pixels:
    two shrinking bounces, ripples on the water line, the pebble in flight.
    Color platforms render app icons in greyscale."""
    img = Image.new("RGBA", (25, 25), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    W = (0, 0, 0, 255)  # launcher rows are white; system icons are dark
    d.arc([0, 5, 13, 35], 180, 360, fill=W, width=2)     # big bounce, ends x=0..13 at y=20
    d.arc([12, 14, 19, 28], 180, 360, fill=W, width=2)   # small bounce, x=12..19
    d.line([(0, 22), (3, 22)], fill=W)                   # ripples
    d.line([(10, 22), (14, 22)], fill=W)
    d.line([(17, 22), (20, 22)], fill=W)
    d.ellipse([18, 6, 24, 10], fill=W)                   # pebble
    return img


def android_foreground(px, mono=False):
    """Adaptive icon foreground: 108dp canvas, art inside the 66dp safe zone."""
    S = px * SS
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    ox, oy, sc = fit(S, 64 / 108)
    col = WHITE
    draw_scene(d, S, ox, oy, sc, 0.045, col, col + (180,) if not mono else col,
               col if mono else PEBBLE, None if mono else PEBBLE_SHADE, simple=mono)
    return img.resize((px, px), Image.LANCZOS)


def main():
    store = os.path.join(ROOT, "store")
    os.makedirs(store, exist_ok=True)
    store_icon(144).save(os.path.join(store, "icon-144.png"))
    store_icon(80, simple=True).save(os.path.join(store, "icon-80.png"))
    store_icon(512, square=True).save(os.path.join(store, "icon-512.png"))  # Play Store

    res = os.path.join(ROOT, "watchapp", "resources", "images")
    os.makedirs(res, exist_ok=True)
    menu_icon().save(os.path.join(res, "menu_icon.png"))

    ares = os.path.join(ROOT, "android", "app", "src", "main", "res")
    for dpi, scale in {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}.items():
        d = os.path.join(ares, f"mipmap-{dpi}")
        os.makedirs(d, exist_ok=True)
        px = int(108 * scale)
        android_foreground(px).save(os.path.join(d, "ic_launcher_foreground.png"))
        android_foreground(px, mono=True).save(os.path.join(d, "ic_launcher_monochrome.png"))
    print("done")


if __name__ == "__main__":
    main()


def banner():
    """720x320 appstore banner: icon, name and tagline left; live watch screen right."""
    from PIL import ImageFont
    W, H = 720, 320
    img = Image.new("RGBA", (W, H))
    d = ImageDraw.Draw(img)
    for y in range(H):
        t = y / (H - 1)
        d.line([(0, y), (W, y)], fill=tuple(int(BLUE[i] * (1 - t) + BLUE_DARK[i] * t) for i in range(3)))
    # faint skip motif across the background
    S = H * SS
    deco = Image.new("RGBA", (S * 2, S), (0, 0, 0, 0))
    draw_scene(ImageDraw.Draw(deco), S, -0.1 * S, 0.15 * S, S * 1.3, 0.02,
               (255, 255, 255, 40), (255, 255, 255, 40), (255, 255, 255, 40), None, simple=True)
    deco = deco.resize((H * 2, H), Image.LANCZOS)
    img.alpha_composite(deco, (-40, 0))

    font = "/System/Library/Fonts/Avenir Next.ttc"
    title = ImageFont.truetype(font, 46, index=0)
    sub = ImageFont.truetype(font, 22, index=5)
    icon = store_icon(96)
    img.alpha_composite(icon, (40, 70))
    d = ImageDraw.Draw(img)
    d.text((40, 180), "Skipping Pebbles", font=title, fill=WHITE)
    d.text((42, 238), "Run, walk & ride with your Pebble", font=sub, fill=(225, 240, 252))

    # Watch screen in a round bezel.
    shot = Image.open(os.path.join(ROOT, "store", "screenshots", "gabbro_1_run.png")).convert("RGBA")
    D = 240
    shot = shot.resize((D, D), Image.LANCZOS)
    cx, cy = 590, H // 2
    bez = 14
    d.ellipse([cx - D // 2 - bez, cy - D // 2 - bez, cx + D // 2 + bez, cy + D // 2 + bez], fill=(30, 33, 36))
    mask = Image.new("L", (D, D), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, D - 1, D - 1], fill=255)
    img.paste(shot, (cx - D // 2, cy - D // 2), mask)
    img.convert("RGB").save(os.path.join(ROOT, "store", "banner-720x320.png"))


if __name__ == "__main__" and os.path.exists(os.path.join(ROOT, "store", "screenshots", "gabbro_1_run.png")):
    banner()
