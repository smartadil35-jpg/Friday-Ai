"""Render a 9:16 trading Short with Hindi voiceover and a thumbnail."""
from __future__ import annotations

import asyncio
import math
import os
import subprocess
from pathlib import Path

import imageio_ffmpeg
import numpy as np
from PIL import Image, ImageDraw, ImageFont

WIDTH, HEIGHT, FPS = 720, 1280, 24
OUT = Path("output/friday_trading_short.mp4")
THUMB = Path("output/friday_thumbnail.png")
AUDIO = Path("output/friday_voice.mp3")


def font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont:
    candidates = (
        ["/usr/share/fonts/truetype/noto/NotoSansDevanagari-Bold.ttf",
         "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"]
        if bold else
        ["/usr/share/fonts/truetype/noto/NotoSansDevanagari-Regular.ttf",
         "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"]
    )
    for path in candidates:
        if Path(path).exists():
            return ImageFont.truetype(path, size=size)
    return ImageFont.load_default()


def wrap_text(draw: ImageDraw.ImageDraw, text: str, face: ImageFont.FreeTypeFont,
              max_width: int) -> list[str]:
    words, lines, line = text.split(), [], ""
    for word in words:
        trial = f"{line} {word}".strip()
        if draw.textbbox((0, 0), trial, font=face)[2] <= max_width:
            line = trial
        else:
            if line:
                lines.append(line)
            line = word
    if line:
        lines.append(line)
    return lines or [""]


def create_voice(text: str) -> None:
    voice = os.getenv("VIDEO_VOICE", "hi-IN-MadhurNeural")
    command = ["edge-tts", "--voice", voice, "--text", text,
               "--write-media", str(AUDIO)]
    try:
        subprocess.run(command, check=True, timeout=90,
                       stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired, FileNotFoundError) as exc:
        detail = getattr(exc, "stderr", b"")
        raise SystemExit("Hindi voice generation failed. Check network/voice service and retry. "
                         + (detail.decode("utf-8", "ignore")[-500:] if isinstance(detail, bytes) else ""))


def main() -> None:
    market = os.getenv("VIDEO_MARKET", "GOLD").strip().upper()
    if market not in {"GOLD", "NASDAQ"}:
        raise SystemExit("VIDEO_MARKET must be GOLD or NASDAQ")
    default_title = ("Gold Trading: 22K aur 24K mein kya fark hai?" if market == "GOLD"
                     else "NASDAQ: Stock Market ko kaise samjhein?")
    title = os.getenv("VIDEO_TITLE", "").strip() or default_title
    if market not in {"GOLD", "NASDAQ"}:
        raise SystemExit("VIDEO_MARKET must be GOLD or NASDAQ")
    captions = [line.strip() for line in os.getenv("VIDEO_CAPTIONS", "").splitlines()
                if line.strip()]
    if not captions:
        captions = (
            ["22K aur 24K gold mein kya fark hai?",
             "24K gold sabse zyada pure hota hai.",
             "22K gold mein strength ke liye doosri metals milayi jaati hain.",
             "Jewellery kharidte waqt BIS hallmark aur HUID check karein.",
             "Gold rate aur making charges alag ho sakte hain.",
             "Ye sirf educational information hai."]
            if market == "GOLD" else
            ["NASDAQ ek US stock exchange hai.",
             "NASDAQ-100 mein 100 badi non-financial companies hoti hain.",
             "Is index mein technology companies ka bada role hai.",
             "Share kharidne se pehle company aur risk samjhein.",
             "Past performance future returns ki guarantee nahi.",
             "Ye sirf educational information hai."]
        )
    narration = os.getenv("VIDEO_NARRATION", "").strip() or " ".join(captions)
    if len(narration) > 2500:
        raise SystemExit("Narration is too long (maximum 2500 characters)")
    try:
        duration = int(os.getenv("VIDEO_DURATION", "30"))
    except ValueError as exc:
        raise SystemExit("VIDEO_DURATION must be an integer from 20 to 45") from exc
    if not 20 <= duration <= 45:
        raise SystemExit("VIDEO_DURATION must be between 20 and 45 seconds")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    create_voice(narration)
    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    command = [
        ffmpeg, "-y", "-f", "rawvideo", "-vcodec", "rawvideo",
        "-pix_fmt", "rgb24", "-s", f"{WIDTH}x{HEIGHT}", "-r", str(FPS),
        "-i", "-", "-i", str(AUDIO), "-map", "0:v:0", "-map", "1:a:0",
        "-c:v", "libx264", "-preset", "veryfast", "-crf", "22",
        "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k",
        "-af", "apad", "-t", str(duration), "-movflags", "+faststart", str(OUT),
    ]
    title_font, caption_font, small_font = font(42, True), font(48, True), font(25)
    total_frames = duration * FPS
    ff = subprocess.Popen(command, stdin=subprocess.PIPE)
    assert ff.stdin is not None
    try:
        for frame_no in range(total_frames):
            t = frame_no / FPS
            index = min(len(captions) - 1, int(t / duration * len(captions)))
            local_t = (t / duration * len(captions)) - index
            vertical = np.linspace(0, 1, HEIGHT, dtype=np.float32)[:, None]
            gradient = np.empty((HEIGHT, WIDTH, 3), dtype=np.uint8)
            gradient[:, :, 0] = (7 + 8 * vertical).astype(np.uint8)
            gradient[:, :, 1] = (18 + 18 * vertical).astype(np.uint8)
            gradient[:, :, 2] = (42 + 34 * vertical).astype(np.uint8)
            image = Image.fromarray(gradient, mode="RGB")
            draw = ImageDraw.Draw(image, "RGBA")
            pulse = 0.5 + 0.5 * math.sin(t * 1.8)
            draw.ellipse((WIDTH - 190, 100, WIDTH + 80, 370),
                         fill=(28, 142, 218, int(20 + 22 * pulse)))
            draw.rounded_rectangle((48, 56, WIDTH - 48, 138), radius=24,
                                   fill=(15, 42, 74, 230),
                                   outline=(90, 184, 255, 150), width=2)
            draw.text((72, 76), f"FRIDAY  |  {market} MARKET EDUCATION",
                      font=small_font, fill=(160, 220, 255, 255))
            title_lines = wrap_text(draw, title, title_font, WIDTH - 120)[:2]
            y_title = 210
            for line in title_lines:
                box = draw.textbbox((0, 0), line, font=title_font)
                draw.text(((WIDTH - (box[2] - box[0])) / 2, y_title), line,
                          font=title_font, fill=(232, 245, 255, 255))
                y_title += 58
            draw.rounded_rectangle((52, 430, WIDTH - 52, 910), radius=38,
                                   fill=(11, 31, 58, 238),
                                   outline=(55, 145, 210, 210), width=3)
            lines = wrap_text(draw, captions[index], caption_font, WIDTH - 150)
            line_height = 68
            y = 670 - len(lines) * line_height / 2 + int((1 - local_t) * 10)
            for line in lines:
                box = draw.textbbox((0, 0), line, font=caption_font)
                draw.text(((WIDTH - (box[2] - box[0])) / 2, y), line,
                          font=caption_font, fill=(255, 255, 255, 255))
                y += line_height
            draw.text((58, 1010), "Educational content only • Not investment advice",
                      font=small_font, fill=(255, 207, 139, 255))
            progress = frame_no / max(1, total_frames - 1)
            draw.rounded_rectangle((58, 1115, WIDTH - 58, 1127), radius=6,
                                   fill=(50, 76, 105, 255))
            draw.rounded_rectangle((58, 1115, 58 + int((WIDTH - 116) * progress), 1127),
                                   radius=6, fill=(76, 190, 255, 255))
            draw.text((58, 1160), "Verify facts and sources before publishing",
                      font=small_font, fill=(150, 177, 205, 255))
            if frame_no == 0:
                image.save(THUMB, format="PNG")
            ff.stdin.write(image.tobytes())
    finally:
        ff.stdin.close()
    code = ff.wait()
    if code != 0 or not OUT.exists() or OUT.stat().st_size < 10_000:
        raise SystemExit(f"FFmpeg render failed (exit code {code})")
    if not THUMB.exists() or THUMB.stat().st_size < 1000:
        raise SystemExit("Thumbnail generation failed")
    print(f"Rendered {OUT} ({OUT.stat().st_size} bytes)")
    print(f"Rendered {THUMB} ({THUMB.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
