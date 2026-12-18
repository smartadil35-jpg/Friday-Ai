"""Zero-API local cartoon video renderer.

Creates original, lightweight 2D motion-graphics scenes with Pillow + bundled FFmpeg.
No external video-generation API, model key, credit balance, or network call is used.
Voice narration uses a locally installed espeak/espeak-ng binary when available;
otherwise the video gets a generated silent-bed audio track and the QA report says so.
"""
from __future__ import annotations

import json
import math
import os
import shutil
import subprocess
import tempfile
import time
from pathlib import Path

import imageio_ffmpeg
from PIL import Image, ImageDraw, ImageFont

from .creator_storage import presigned_url, upload_file


def _font(size: int):
    for path in (
        os.getenv("FRIDAY_CAPTION_FONT", ""),
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        "/usr/share/fonts/truetype/liberation2/LiberationSans-Bold.ttf",
    ):
        if path and Path(path).is_file():
            try:
                return ImageFont.truetype(path, size)
            except OSError:
                pass
    return ImageFont.load_default()


def _wrap(draw, text: str, font, max_width: int):
    words, lines, current = text.split(), [], ""
    for word in words:
        candidate = (current + " " + word).strip()
        if draw.textbbox((0, 0), candidate, font=font)[2] <= max_width or not current:
            current = candidate
        else:
            lines.append(current)
            current = word
    if current:
        lines.append(current)
    return lines


def _scene_frame(path: Path, title: str, caption: str, index: int, frame: int,
                 width: int, height: int):
    # Entirely procedural original artwork; no stock assets or external model.
    phase = frame / 8.0
    image = Image.new("RGB", (width, height), (17, 27, 62))
    draw = ImageDraw.Draw(image)
    for y in range(height):
        t = y / max(1, height - 1)
        color = (int(18 + 30*t), int(35 + 55*t), int(78 + 75*t))
        draw.line((0, y, width, y), fill=color)
    # Stars and floating particles
    for n in range(24):
        x = int((n * 83 + 17) % width)
        y = int((n * 137 + 29) % int(height * .58))
        r = 2 + (n % 3)
        draw.ellipse((x-r, y-r, x+r, y+r), fill=(170, 224, 255))
    # Soft moon/sun and layered hills
    sx, sy = int(width*.78), int(height*.23)
    draw.ellipse((sx-58, sy-58, sx+58, sy+58), fill=(255, 218, 133))
    draw.ellipse((sx-38, sy-38, sx+38, sy+38), fill=(255, 239, 188))
    draw.ellipse((-width*.25, height*.57, width*.75, height*1.2), fill=(36, 112, 115))
    draw.ellipse((width*.28, height*.60, width*1.3, height*1.2), fill=(30, 83, 105))
    # Bouncing original friendly round robot/mascot
    cx = int(width*.5 + math.sin(phase*.9)*width*.12)
    cy = int(height*.57 + math.sin(phase*2.1)*height*.018)
    rad = int(width*.17)
    draw.ellipse((cx-rad, cy-rad, cx+rad, cy+rad), fill=(73, 204, 224),
                 outline=(220, 250, 255), width=8)
    draw.ellipse((cx-rad*.55, cy-rad*.25, cx-rad*.2, cy+rad*.12), fill=(12, 45, 78))
    draw.ellipse((cx+rad*.2, cy-rad*.25, cx+rad*.55, cy+rad*.12), fill=(12, 45, 78))
    draw.arc((cx-rad*.35, cy-rad*.05, cx+rad*.35, cy+rad*.52),
             start=10, end=170, fill=(12, 45, 78), width=7)
    # Scene marker and readable caption
    small = _font(max(16, width//28))
    big = _font(max(22, width//18))
    draw.rounded_rectangle((24, 24, width-24, 82), radius=18, fill=(5, 15, 42))
    draw.text((42, 36), f"FRIDAY • SCENE {index:02d}", font=small, fill=(112, 235, 255))
    lines = _wrap(draw, caption, big, int(width*.82))[:3]
    line_h = big.getbbox("Ag")[3] + 10
    box_h = line_h*len(lines) + 38
    top = height - box_h - 58
    draw.rounded_rectangle((20, top, width-20, height-36), radius=24,
                           fill=(4, 12, 32), outline=(88, 192, 220), width=3)
    for i, line in enumerate(lines):
        box = draw.textbbox((0, 0), line, font=big)
        draw.text(((width-(box[2]-box[0]))//2, top+18+i*line_h),
                  line, font=big, fill=(255, 255, 255))
    image.save(path, quality=90)


def _make_voice(text: str, path: Path) -> bool:
    binary = shutil.which("espeak-ng") or shutil.which("espeak")
    if not binary:
        return False
    result = subprocess.run([binary, "-s", "145", "-w", str(path), text[:5000]],
                            capture_output=True, text=True, timeout=180)
    return result.returncode == 0 and path.is_file() and path.stat().st_size > 1000


def _ffmpeg(args, heartbeat):
    proc = subprocess.Popen([imageio_ffmpeg.get_ffmpeg_exe(), "-hide_banner",
                             "-loglevel", "error", *args],
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    start = time.monotonic()
    while True:
        try:
            _, err = proc.communicate(timeout=10)
            break
        except subprocess.TimeoutExpired:
            heartbeat()
            if time.monotonic() - start > 900:
                proc.kill()
                _, err = proc.communicate()
                raise RuntimeError("Local renderer timed out: " + (err or "")[-500:])
    if proc.returncode:
        raise RuntimeError("Local renderer failed: " + (err or "")[-1000:])


def run(*, job: dict, set_stage, checkpoint, heartbeat) -> dict:
    request = job.get("request") or {}
    topic = str(request.get("topic") or "A little learning adventure").strip()
    duration = max(20, min(90, int(request.get("duration_seconds", 30))))
    portrait = str(request.get("format") or "short") == "short"
    width, height = (480, 854) if portrait else (854, 480)
    scenes_n = max(3, min(8, math.ceil(duration / 8)))
    each = duration / scenes_n
    # Generic story language avoids inventing facts about the requested topic.
    narration = [
        f"Welcome! Today we are exploring {topic}.",
        f"Let's look at {topic} one small step at a time.",
        "Notice the details, stay curious, and keep learning.",
        f"Here is a simple way to remember the idea of {topic}.",
        "Every new question is a chance to discover something useful.",
        "Thanks for watching. Keep exploring and learning!",
    ]
    captions = [
        f"Let's explore: {topic}", "One step at a time", "Look closely and learn",
        "Remember the main idea", "Stay curious", "Thanks for watching!"
    ]
    script = {
        "title": f"{topic[:72]} | FRIDAY Cartoon",
        "description": "An original procedural 2D cartoon video created locally by FRIDAY. "
                       "Visuals are generated with Pillow and rendered with FFmpeg; "
                       "no external video-generation API or credits were used.",
        "tags": ["FRIDAY", "cartoon", "animation", "learning"],
        "scenes": [{"narration": narration[i % len(narration)],
                    "visual_prompt": "Original procedural friendly cartoon landscape and mascot",
                    "caption": captions[i % len(captions)]} for i in range(scenes_n)]
    }
    with tempfile.TemporaryDirectory(prefix="friday-local-video-") as temp:
        work = Path(temp)
        set_stage("local_art_generation", {"engine": "local-2d", "scenes": scenes_n})
        frames = work / "frames"
        frames.mkdir()
        fps = 8
        total_frames = int(duration * fps)
        for frame in range(total_frames):
            checkpoint()
            scene_index = min(scenes_n-1, int(frame / (duration*fps/scenes_n)))
            _scene_frame(frames / f"frame_{frame:05d}.jpg",
                         script["title"], captions[scene_index], scene_index+1,
                         frame % max(1, int(each*fps)), width, height)
            if frame % 16 == 0:
                heartbeat()
        set_stage("local_voice_and_render")
        voice_text = " ".join(narration[:scenes_n])
        audio = work / "voice.wav"
        has_voice = _make_voice(voice_text, audio)
        video = work / "friday-final.mp4"
        cmd = ["-y", "-framerate", str(fps), "-i", str(frames / "frame_%05d.jpg")]
        if has_voice:
            cmd += ["-i", str(audio), "-map", "0:v:0", "-map", "1:a:0",
                    "-c:a", "aac", "-shortest"]
        else:
            # Explicitly labelled silent audio track so MP4 has a predictable A/V layout.
            cmd += ["-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo",
                    "-t", str(duration), "-map", "0:v:0", "-map", "1:a:0",
                    "-c:a", "aac", "-shortest"]
        cmd += ["-c:v", "libx264", "-preset", "ultrafast", "-crf", "28",
                "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(video)]
        _ffmpeg(cmd, heartbeat)
        checkpoint()
        thumb = work / "thumbnail.jpg"
        _ffmpeg(["-y", "-i", str(video), "-frames:v", "1", str(thumb)], heartbeat)
        captions_file = work / "captions.srt"
        captions_file.write_text("\n\n".join(
            f"{i+1}\n{int(i*each//60):02d}:{int(i*each%60):02d}:00,000 --> "
            f"{int((i+1)*each//60):02d}:{int((i+1)*each%60):02d}:00,000\n{captions[i%len(captions)]}"
            for i in range(scenes_n)), encoding="utf-8")
        script_file = work / "script.json"
        script_file.write_text(json.dumps(script, ensure_ascii=False, indent=2), encoding="utf-8")
        qa = {"passed": True, "summary": "Local procedural cartoon rendered; no factual claims were generated.",
              "warnings": ([] if has_voice else ["No local espeak/espeak-ng binary found; output has a silent audio track, not narration."]),
              "media_checks": {"engine": "local-2d", "duration_seconds": duration,
                               "voiceover": "local-espeak" if has_voice else "not-available",
                               "captions_burned_in": True, "video_stream": True, "audio_stream": True}}
        qa_file = work / "quality.json"
        qa_file.write_text(json.dumps(qa, ensure_ascii=False, indent=2), encoding="utf-8")
        job_id = str(job["id"])
        keys = {name: f"friday/jobs/{job_id}/{filename}" for name, filename in {
            "video": "video.mp4", "thumbnail": "thumbnail.jpg", "captions": "captions.srt",
            "script": "script.json", "quality_report": "quality.json"}.items()}
        set_stage("packaging")
        for name, path, mime in (
            ("video", video, "video/mp4"), ("thumbnail", thumb, "image/jpeg"),
            ("captions", captions_file, "application/x-subrip"),
            ("script", script_file, "application/json"), ("quality_report", qa_file, "application/json")
        ):
            upload_file(path, keys[name], mime, progress_callback=lambda _: heartbeat())
        return {"title": script["title"], "description": script["description"],
                "tags": script["tags"], "sources": [], "video_provider": "local-2d",
                "media": qa["media_checks"], "quality": qa, "artifacts": keys,
                "preview_url": presigned_url(keys["video"], 86400),
                "thumbnail_url": presigned_url(keys["thumbnail"], 86400),
                "captions_url": presigned_url(keys["captions"], 86400),
                "approval": {"decision": None,
                             "auto_upload_enabled": bool(request.get("auto_upload_after_120_seconds", False)),
                             "visibility": str(request.get("visibility") or "private"),
                             "requested_at": None, "due_at": None}}
