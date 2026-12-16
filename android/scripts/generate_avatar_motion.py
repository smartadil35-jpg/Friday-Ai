#!/usr/bin/env python3
"""Generate a lightweight 2.5D looping motion GIF from FRIDAY's approved still avatar.

This keeps the original artwork and face. A smooth mesh displacement makes the
hair sway, head tilt slightly, arms swing at the shoulders, and torso breathe.
The Android app layers its existing TTS-driven mouth and blink overlay on top.
"""
from __future__ import annotations

import base64
import io
import math
from pathlib import Path

from PIL import Image

ANDROID_DIR = Path(__file__).resolve().parents[1]
ASSET_DIR = ANDROID_DIR / "app" / "src" / "main" / "assets"
SOURCE_B64 = ASSET_DIR / "friday_avatar_front.b64"
OUTPUT_GIF = ASSET_DIR / "friday_avatar_motion.gif"

FRAME_WIDTH = 320
FRAME_HEIGHT = 480
FRAME_COUNT = 12
FRAME_DURATION_MS = 180
GRID_COLUMNS = 12
GRID_ROWS = 18


def centered_aspect_crop(image: Image.Image, aspect: float) -> Image.Image:
    width, height = image.size
    current = width / height
    if current > aspect:
        crop_width = int(height * aspect)
        left = (width - crop_width) // 2
        return image.crop((left, 0, left + crop_width, height))
    crop_height = int(width / aspect)
    top = (height - crop_height) // 2
    return image.crop((0, top, width, top + crop_height))


def gaussian(u: float, v: float, cx: float, cy: float, sx: float, sy: float) -> float:
    return math.exp(-0.5 * (((u - cx) / sx) ** 2 + ((v - cy) / sy) ** 2))


def main() -> None:
    if not SOURCE_B64.is_file():
        raise FileNotFoundError(f"Required avatar asset not found: {SOURCE_B64}")

    encoded = "".join(SOURCE_B64.read_text(encoding="utf-8").split())
    raw = base64.b64decode(encoded, validate=True)
    source = Image.open(io.BytesIO(raw)).convert("RGB")
    source = centered_aspect_crop(source, FRAME_WIDTH / FRAME_HEIGHT)
    source = source.resize((FRAME_WIDTH, FRAME_HEIGHT), Image.Resampling.LANCZOS)

    xs = [round(i * FRAME_WIDTH / GRID_COLUMNS) for i in range(GRID_COLUMNS + 1)]
    ys = [round(i * FRAME_HEIGHT / GRID_ROWS) for i in range(GRID_ROWS + 1)]
    frames: list[Image.Image] = []

    for frame_index in range(FRAME_COUNT):
        phase = 2.0 * math.pi * frame_index / FRAME_COUNT
        displacements: dict[tuple[int, int], tuple[float, float]] = {}

        for y in ys:
            for x in xs:
                u, v = x / FRAME_WIDTH, y / FRAME_HEIGHT
                hair = gaussian(u, v, 0.30, 0.31, 0.14, 0.20)
                head = gaussian(u, v, 0.50, 0.30, 0.105, 0.11)
                left_arm = gaussian(u, v, 0.27, 0.64, 0.07, 0.16)
                right_arm = gaussian(u, v, 0.73, 0.64, 0.07, 0.16)
                chest = gaussian(u, v, 0.50, 0.54, 0.13, 0.13)
                torso = gaussian(u, v, 0.50, 0.69, 0.20, 0.22)

                # Keep the outer frame edges pinned so the background never tears.
                edge = min(1.0, u / 0.08, (1.0 - u) / 0.08, v / 0.08, (1.0 - v) / 0.08)
                edge = max(0.0, edge)
                edge = edge * edge * (3.0 - 2.0 * edge)

                dx = 0.0
                dy = 0.0

                # Hair has the most visible movement, with a soft phase offset by height.
                dx += 15.0 * math.sin(phase + v * 3.0) * hair
                dy += 3.2 * math.sin(phase + u * 4.0) * hair

                # Small head/neck turn; restrained so the TTS mouth overlay stays aligned.
                angle = math.radians(2.8) * math.sin(phase + 0.3) * head
                pivot_x, pivot_y = FRAME_WIDTH * 0.50, FRAME_HEIGHT * 0.32
                dx += -angle * (y - pivot_y)
                dy += angle * (x - pivot_x)

                # Arms drift independently around their shoulder pivots.
                arm_sway = math.sin(phase)
                dx += -10.0 * arm_sway * left_arm * (0.3 + v)
                dx += 10.0 * arm_sway * right_arm * (0.3 + v)
                dy += 3.5 * math.cos(phase) * (left_arm + right_arm)

                # Gentle chest breathing and whole-body floating.
                dx += 3.0 * math.sin(phase) * ((u - 0.5) * 2.0) * chest
                dy += -3.0 * math.sin(phase) * chest
                dy += 2.0 * math.sin(phase) * torso

                displacements[(x, y)] = (dx * edge, dy * edge)

        mesh = []
        for row in range(GRID_ROWS):
            for column in range(GRID_COLUMNS):
                x0, x1 = xs[column], xs[column + 1]
                y0, y1 = ys[row], ys[row + 1]
                ul = displacements[(x0, y0)]
                ll = displacements[(x0, y1)]
                lr = displacements[(x1, y1)]
                ur = displacements[(x1, y0)]
                # Source quad order: upper-left, lower-left, lower-right, upper-right.
                quad = (
                    x0 - ul[0], y0 - ul[1],
                    x0 - ll[0], y1 - ll[1],
                    x1 - lr[0], y1 - lr[1],
                    x1 - ur[0], y0 - ur[1],
                )
                mesh.append(((x0, y0, x1, y1), quad))

        frame = source.transform(
            (FRAME_WIDTH, FRAME_HEIGHT),
            Image.Transform.MESH,
            mesh,
            resample=Image.Resampling.BICUBIC,
        )
        frames.append(frame)

    # A shared palette avoids color flicker between frames.
    palette = source.quantize(colors=192, method=Image.Quantize.MEDIANCUT)
    gif_frames = [frame.quantize(palette=palette, dither=Image.Dither.NONE) for frame in frames]
    gif_frames[0].save(
        OUTPUT_GIF,
        format="GIF",
        save_all=True,
        append_images=gif_frames[1:],
        duration=FRAME_DURATION_MS,
        loop=0,
        optimize=True,
        disposal=2,
    )
    print(
        f"Generated {OUTPUT_GIF.name}: {FRAME_WIDTH}x{FRAME_HEIGHT}, "
        f"{FRAME_COUNT} frames, {OUTPUT_GIF.stat().st_size} bytes"
    )


if __name__ == "__main__":
    main()
