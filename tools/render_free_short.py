"""Free, template-based FRIDAY Shorts renderer. No paid AI/video API is called."""
from __future__ import annotations
import math, os, subprocess
from pathlib import Path
import imageio_ffmpeg
import numpy as np
from PIL import Image, ImageDraw, ImageFont

W, H, FPS = 720, 1280, 24
OUT = Path("output/friday_free_short.mp4")
THUMB = Path("output/friday_free_thumbnail.png")
AUDIO = Path("output/friday_free_voice.mp3")

def get_font(size: int, bold: bool = False):
    paths = (["/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"] if bold else
             ["/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"])
    for p in paths:
        if Path(p).exists(): return ImageFont.truetype(p, size)
    return ImageFont.load_default()

def wrap(draw, text, face, max_width):
    words, lines, line = text.split(), [], ""
    for word in words:
        trial = f"{line} {word}".strip()
        if draw.textbbox((0, 0), trial, font=face)[2] <= max_width: line = trial
        else:
            if line: lines.append(line)
            line = word
    if line: lines.append(line)
    return lines or [""]

def main():
    title = os.getenv("VIDEO_TITLE", "FRIDAY AI SHORT").strip()[:100]
    captions = [x.strip() for x in os.getenv("VIDEO_CAPTIONS", "").splitlines() if x.strip()]
    if not 2 <= len(captions) <= 10:
        raise SystemExit("VIDEO_CAPTIONS must contain 2 to 10 non-empty lines.")
    narration = os.getenv("VIDEO_NARRATION", "").strip() or " ".join(captions)
    if len(narration) > 2500: raise SystemExit("Narration maximum is 2500 characters.")
    try: duration = int(os.getenv("VIDEO_DURATION", "30"))
    except ValueError: raise SystemExit("VIDEO_DURATION must be 20-45 seconds.")
    if not 20 <= duration <= 45: raise SystemExit("VIDEO_DURATION must be 20-45 seconds.")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    voice = os.getenv("VIDEO_VOICE", "hi-IN-MadhurNeural")
    subprocess.run(["edge-tts", "--voice", voice, "--text", narration, "--write-media", str(AUDIO)],
                   check=True, timeout=120, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    cmd = [ffmpeg, "-y", "-f", "rawvideo", "-vcodec", "rawvideo", "-pix_fmt", "rgb24",
           "-s", f"{W}x{H}", "-r", str(FPS), "-i", "-", "-i", str(AUDIO),
           "-map", "0:v:0", "-map", "1:a:0", "-c:v", "libx264", "-preset", "veryfast",
           "-crf", "23", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k",
           "-af", "apad", "-t", str(duration), "-movflags", "+faststart", str(OUT)]
    ff = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    assert ff.stdin is not None
    title_font, cap_font, small = get_font(42, True), get_font(45, True), get_font(22)
    total = duration * FPS
    try:
        for i in range(total):
            t = i / FPS
            phase = t / duration
            idx = min(len(captions)-1, int(phase * len(captions)))
            local = phase * len(captions) - idx
            ygrad = np.linspace(0, 1, H, dtype=np.float32)[:, None]
            frame = np.empty((H, W, 3), dtype=np.uint8)
            frame[:,:,0] = (5 + 15*ygrad).astype(np.uint8)
            frame[:,:,1] = (12 + 25*ygrad).astype(np.uint8)
            frame[:,:,2] = (32 + 55*ygrad).astype(np.uint8)
            img = Image.fromarray(frame)
            d = ImageDraw.Draw(img, "RGBA")
            pulse = .5 + .5*math.sin(t*1.7)
            d.ellipse((W-240, 120, W+120, 480), fill=(28, 135, 220, int(18+28*pulse)))
            d.ellipse((-180, 760, 190, 1130), fill=(155, 45, 190, int(12+20*pulse)))
            d.rounded_rectangle((42, 52, W-42, 132), radius=22, fill=(12, 39, 70, 235),
                                outline=(80, 180, 245, 190), width=2)
            d.text((66, 76), "F R I D A Y  •  AI STUDIO", font=small, fill=(160, 220, 255, 255))
            title_lines = wrap(d, title, title_font, W-120)[:2]
            yy = 205
            for line in title_lines:
                bb=d.textbbox((0,0),line,font=title_font)
                d.text(((W-(bb[2]-bb[0]))/2, yy),line,font=title_font,fill=(235,245,255,255))
                yy += 58
            d.rounded_rectangle((48, 440, W-48, 900), radius=34, fill=(8, 28, 54, 235),
                                outline=(65, 150, 220, 220), width=3)
            lines=wrap(d,captions[idx],cap_font,W-135)
            lh=65; y=670-len(lines)*lh/2+int((1-local)*9)
            for line in lines:
                bb=d.textbbox((0,0),line,font=cap_font)
                d.text(((W-(bb[2]-bb[0]))/2,y),line,font=cap_font,fill=(255,255,255,255)); y+=lh
            d.text((54, 1015), "Original template animation • Hindi voiceover", font=small, fill=(255,210,150,255))
            d.rounded_rectangle((55, 1120, W-55, 1132), radius=6, fill=(45,70,100,255))
            d.rounded_rectangle((55,1120,55+int((W-110)*i/max(1,total-1)),1132),radius=6,fill=(80,195,255,255))
            d.text((55, 1160), "Review facts and rights before publishing", font=small, fill=(155,185,210,255))
            if i == 0: img.save(THUMB)
            ff.stdin.write(img.tobytes())
    finally:
        ff.stdin.close()
    code=ff.wait()
    if code or not OUT.exists() or OUT.stat().st_size < 10000: raise SystemExit(f"FFmpeg failed: {code}")
    if not THUMB.exists(): raise SystemExit("Thumbnail missing")
    print(f"OK: {OUT} ({OUT.stat().st_size} bytes)")
    print(f"OK: {THUMB} ({THUMB.stat().st_size} bytes)")

if __name__ == "__main__": main()
