#!/usr/bin/env python3
"""Generate FRIDAY's original animated F-core splash asset.

No stock/person artwork is used. The centrepiece is a crisp F monogram,
surrounded by restrained cyan/violet holographic rings and orbiting particles.
"""
from __future__ import annotations

import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

ANDROID_DIR = Path(__file__).resolve().parents[1]
ASSET_DIR = ANDROID_DIR / "app" / "src" / "main" / "assets"
OUTPUT_GIF = ASSET_DIR / "friday_avatar_motion.gif"

W, H = 420, 560
FRAMES = 24
DURATION = 90


def glow_layer(size: tuple[int, int], draw_fn, blur: float) -> Image.Image:
    layer = Image.new("RGBA", size, (0, 0, 0, 0))
    draw_fn(ImageDraw.Draw(layer))
    return layer.filter(ImageFilter.GaussianBlur(blur))


def make_frame(index: int) -> Image.Image:
    phase = 2 * math.pi * index / FRAMES
    base = Image.new("RGB", (W, H), (3, 7, 19))
    px = base.load()
    cx, cy = W / 2, H / 2
    for y in range(H):
        for x in range(W):
            d = math.sqrt(((x-cx)/(W*.72))**2 + ((y-cy)/(H*.58))**2)
            a = max(0.0, 1.0-d)
            px[x, y] = (3 + int(10*a), 7 + int(5*a), 19 + int(28*a))

    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    for radius, alpha, color in [(168, 22, (20, 110, 255)), (132, 30, (112, 40, 255)), (92, 25, (0, 210, 255))]:
        gd.ellipse((cx-radius, cy-radius, cx+radius, cy+radius), fill=(*color, alpha))
    base = Image.alpha_composite(base.convert("RGBA"), glow.filter(ImageFilter.GaussianBlur(55)))

    rings = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    rd = ImageDraw.Draw(rings)
    rd.ellipse((cx-154, cy-154, cx+154, cy+154), outline=(65, 208, 255, 150), width=3)
    rd.ellipse((cx-132, cy-132, cx+132, cy+132), outline=(151, 88, 255, 130), width=2)
    rd.ellipse((cx-101, cy-101, cx+101, cy+101), outline=(67, 185, 255, 90), width=1)
    start = (index * 11) % 360
    rd.arc((cx-168, cy-168, cx+168, cy+168), start, start+78, fill=(125, 85, 255, 255), width=7)
    rd.arc((cx-168, cy-168, cx+168, cy+168), start+180, start+224, fill=(75, 235, 255, 235), width=5)
    for i in range(48):
        angle = 2*math.pi*i/48 + phase*.12
        radius = 143 + 8*math.sin(phase+i*.7)
        x, y = cx+math.cos(angle)*radius, cy+math.sin(angle)*radius
        color = (255, 190, 105, 210) if i%6 == 0 else (173, 133, 255, 180)
        rr = 2.2 if i%3 else 3.2
        rd.ellipse((x-rr,y-rr,x+rr,y+rr), fill=color)
    base = Image.alpha_composite(base, rings.filter(ImageFilter.GaussianBlur(5)))
    base = Image.alpha_composite(base, rings)

    # Crisp, unmistakable F monogram: vertical stem, top bar and middle bar.
    logo = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ld = ImageDraw.Draw(logo)
    # Slight breathing scale, never rotates or distorts the letter.
    scale = 1.0 + .018*math.sin(phase)
    bw, bh = 118*scale, 174*scale
    x0, y0 = cx-bw/2, cy-bh/2
    top = 38*scale
    mid = 31*scale
    stem = 35*scale
    points = [
        (x0,y0),(x0+bw,y0),(x0+bw,y0+top),(x0+stem,y0+top),
        (x0+stem,y0+bh*.43),(x0+bw*.78,y0+bh*.43),
        (x0+bw*.78,y0+bh*.43+mid),(x0+stem,y0+bh*.43+mid),
        (x0+stem,y0+bh),(x0,y0+bh)
    ]
    ld.polygon(points, fill=(225, 250, 255, 255))
    # Cyan accent node, separate from the letter for a recognisable brand signature.
    ld.ellipse((cx+72,cy+76,cx+88,cy+92), fill=(90,240,255,255))
    base = Image.alpha_composite(base, logo.filter(ImageFilter.GaussianBlur(18)))
    base = Image.alpha_composite(base, logo)

    # Quiet scanning ticks around the outer ring.
    details = Image.new("RGBA", (W,H), (0,0,0,0))
    dd = ImageDraw.Draw(details)
    for i in range(36):
        angle = 2*math.pi*i/36 + phase*.05
        r1, r2 = 176, 184 if i%3 else 191
        dd.line((cx+math.cos(angle)*r1,cy+math.sin(angle)*r1,
                 cx+math.cos(angle)*r2,cy+math.sin(angle)*r2),
                fill=(90,205,255,105),width=2)
    base = Image.alpha_composite(base, details)
    return base.convert("RGB")


def main() -> None:
    ASSET_DIR.mkdir(parents=True, exist_ok=True)
    frames = [make_frame(i) for i in range(FRAMES)]
    frames[0].save(
        OUTPUT_GIF, format="GIF", save_all=True,
        append_images=frames[1:], duration=DURATION,
        loop=0, optimize=True, disposal=2,
    )
    print(f"Generated original FRIDAY F-core: {W}x{H}, {FRAMES} frames, {OUTPUT_GIF.stat().st_size} bytes")


if __name__ == "__main__":
    main()
