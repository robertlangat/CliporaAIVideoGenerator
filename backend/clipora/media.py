"""FFmpeg/FFprobe helpers: input validation, provider image prep, caption rendering and final assembly."""
from __future__ import annotations

import json
import shutil
import subprocess
import tempfile
from dataclasses import dataclass
from pathlib import Path

from .schemas import ApiError

FFMPEG = shutil.which("ffmpeg") or "ffmpeg"
FFPROBE = shutil.which("ffprobe") or "ffprobe"

IMAGE_MAGIC = {
    b"\xff\xd8\xff": "image/jpeg",
    b"\x89PNG\r\n\x1a\n": "image/png",
}


class MediaError(Exception):
    pass


def run(cmd: list[str], timeout: int = 600) -> None:
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    if proc.returncode != 0:
        raise MediaError(f"{Path(cmd[0]).name} failed: {proc.stderr.strip()[-800:]}")


@dataclass
class ProbeResult:
    width: int | None
    height: int | None
    duration: float | None
    has_audio: bool
    codec: str | None


def probe(path: Path) -> ProbeResult:
    proc = subprocess.run(
        [FFPROBE, "-v", "error", "-print_format", "json", "-show_streams", "-show_format", str(path)],
        capture_output=True, text=True, timeout=60,
    )
    if proc.returncode != 0:
        raise MediaError("Unreadable media file")
    data = json.loads(proc.stdout or "{}")
    streams = data.get("streams", [])
    video = next((s for s in streams if s.get("codec_type") == "video"), None)
    dur = data.get("format", {}).get("duration") or (video or {}).get("duration")
    return ProbeResult(
        width=int(video["width"]) if video and video.get("width") else None,
        height=int(video["height"]) if video and video.get("height") else None,
        duration=float(dur) if dur not in (None, "N/A") else None,
        has_audio=any(s.get("codec_type") == "audio" for s in streams),
        codec=(video or {}).get("codec_name"),
    )


def sniff_image_mime(data: bytes) -> str | None:
    for magic, mime in IMAGE_MAGIC.items():
        if data.startswith(magic):
            return mime
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "image/webp"
    return None


def validate_image(data: bytes, max_bytes: int, min_side: int, max_side: int) -> tuple[str, int, int]:
    """Validates type by content (not the client's claim), size and dimensions."""
    if len(data) > max_bytes:
        raise ApiError(413, "file_too_large", f"Images must be under {max_bytes // (1024 * 1024)} MB.")
    mime = sniff_image_mime(data)
    if mime is None:
        raise ApiError(415, "unsupported_type", "Use a JPEG, PNG or WebP image.")
    with tempfile.NamedTemporaryFile(suffix=".img") as tmp:
        tmp.write(data)
        tmp.flush()
        try:
            info = probe(Path(tmp.name))
        except MediaError:
            raise ApiError(422, "corrupt_image", "That image couldn't be read.")
    if not info.width or not info.height:
        raise ApiError(422, "corrupt_image", "That image couldn't be read.")
    if min(info.width, info.height) < min_side:
        raise ApiError(422, "image_too_small", f"Images need to be at least {min_side}px on each side.")
    if max(info.width, info.height) > max_side:
        raise ApiError(422, "image_too_large", f"Images can be at most {max_side}px on a side.")
    return mime, info.width, info.height


def prepare_image_for_provider(src: Path, dest: Path, max_side: int = 1920) -> Path:
    """Re-encodes to a JPEG no larger than max_side (keeps data URIs well under provider limits, strips metadata)."""
    run([FFMPEG, "-y", "-loglevel", "error", "-i", str(src),
         "-vf", f"scale='if(gt(iw,ih),min({max_side},iw),-2)':'if(gt(iw,ih),-2,min({max_side},ih))'",
         "-frames:v", "1", "-q:v", "3", "-map_metadata", "-1", str(dest)])
    return dest


# ---------------------------------------------------------------- captions

def _ass_time(ms: int) -> str:
    cs = max(0, ms) // 10
    return f"{cs // 360000}:{cs // 6000 % 60:02d}:{cs // 100 % 60:02d}.{cs % 100:02d}"


def _ass_escape(text: str) -> str:
    return text.replace("\\", "\\\\").replace("{", "(").replace("}", ")").replace("\n", "\\N")


def write_ass(cues: list[dict], width: int, height: int, position: str, dest: Path, watermark: str | None = None) -> Path:
    align = {"bottom": 2, "middle": 5, "top": 8}[position]
    font_size = max(18, int(height * 0.045))
    margin_v = int(height * (0.12 if position == "bottom" else 0.10))
    lines = [
        "[Script Info]", "ScriptType: v4.00+", f"PlayResX: {width}", f"PlayResY: {height}", "WrapStyle: 0", "",
        "[V4+ Styles]",
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, "
        "ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
        f"Style: Caption,Open Sans,{font_size},&H00FFFFFF,&H00FFFFFF,&H00000000,&H80000000,1,0,0,0,100,100,0,0,1,{max(2, font_size // 12)},1,{align},40,40,{margin_v},1",
        f"Style: Mark,Open Sans,{max(14, font_size // 2)},&H40FFFFFF,&H40FFFFFF,&H80000000,&H00000000,1,0,0,0,100,100,0,0,1,1,0,9,24,24,24,1",
        "", "[Events]", "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
    ]
    for c in cues:
        if c["end_ms"] > c["start_ms"] and c["text"].strip():
            lines.append(f"Dialogue: 0,{_ass_time(c['start_ms'])},{_ass_time(c['end_ms'])},Caption,,0,0,0,,{_ass_escape(c['text'].strip())}")
    if watermark:
        lines.append(f"Dialogue: 1,0:00:00.00,9:59:59.00,Mark,,0,0,0,,{_ass_escape(watermark)}")
    dest.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return dest


def _filter_path(p: Path) -> str:
    # Escape for use inside an FFmpeg filtergraph option value.
    return str(p).replace("\\", "/").replace(":", "\\:").replace("'", "\\'")


# ---------------------------------------------------------------- assembly

@dataclass
class AssemblyInput:
    clips: list[Path]
    width: int
    height: int
    cues: list[dict]
    caption_position: str
    narration: list[tuple[float, Path]]  # (start offset seconds, audio file)
    music: Path | None
    music_volume: float
    narration_volume: float
    duck_music: bool
    watermark: str | None
    fonts_dir: Path


def assemble(inp: AssemblyInput, dest: Path, workdir: Path) -> ProbeResult:
    """Normalises clips to one size/fps, concatenates, burns captions, mixes narration + ducked music."""
    if not inp.clips:
        raise MediaError("No clips to assemble")
    W, H = inp.width, inp.height
    durations = [probe(c).duration or 0.0 for c in inp.clips]
    total = sum(durations)
    cmd = [FFMPEG, "-y", "-loglevel", "error"]
    for clip in inp.clips:
        cmd += ["-i", str(clip)]
    n = len(inp.clips)
    idx = n
    narr_idx: list[tuple[int, float]] = []
    for offset, audio in inp.narration:
        cmd += ["-i", str(audio)]
        narr_idx.append((idx, offset)); idx += 1
    music_idx = None
    if inp.music is not None:
        cmd += ["-stream_loop", "-1", "-i", str(inp.music)]
        music_idx = idx; idx += 1

    parts = []
    for i in range(n):
        parts.append(
            f"[{i}:v]scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2:color=black,"
            f"setsar=1,fps=24,format=yuv420p[v{i}]"
        )
    parts.append("".join(f"[v{i}]" for i in range(n)) + f"concat=n={n}:v=1:a=0[vcat]")
    vlabel = "vcat"
    if inp.cues or inp.watermark:
        ass = write_ass(inp.cues, W, H, inp.caption_position, workdir / "captions.ass", inp.watermark)
        parts.append(f"[vcat]subtitles=filename='{_filter_path(ass)}':fontsdir='{_filter_path(inp.fonts_dir)}'[vout]")
        vlabel = "vout"

    audio_label = None
    if narr_idx:
        for k, (i, offset) in enumerate(narr_idx):
            ms = int(offset * 1000)
            parts.append(f"[{i}:a]aresample=44100,aformat=channel_layouts=stereo,adelay={ms}|{ms},volume={inp.narration_volume:.2f}[n{k}]")
        if len(narr_idx) > 1:
            parts.append("".join(f"[n{k}]" for k in range(len(narr_idx))) + f"amix=inputs={len(narr_idx)}:normalize=0:duration=longest[narr]")
        else:
            parts.append("[n0]anull[narr]")
        audio_label = "narr"
    if music_idx is not None:
        parts.append(f"[{music_idx}:a]aresample=44100,aformat=channel_layouts=stereo,atrim=0:{total:.3f},volume={inp.music_volume:.2f}[mus]")
        if audio_label:
            if inp.duck_music:
                parts.append("[narr]asplit=2[narr_mix][narr_key]")
                parts.append("[mus][narr_key]sidechaincompress=threshold=0.02:ratio=8:attack=20:release=400[ducked]")
                parts.append("[ducked][narr_mix]amix=inputs=2:normalize=0:duration=first[aout]")
            else:
                parts.append("[mus][narr]amix=inputs=2:normalize=0:duration=first[aout]")
        else:
            parts.append("[mus]anull[aout]")
        audio_label = "aout"
    if audio_label is None:
        parts.append(f"anullsrc=r=44100:cl=stereo,atrim=0:{total:.3f}[aout]")
        audio_label = "aout"
    elif audio_label == "narr":
        parts.append(f"[narr]apad,atrim=0:{total:.3f}[aout]")
        audio_label = "aout"

    cmd += ["-filter_complex", ";".join(parts), "-map", f"[{vlabel}]", "-map", f"[{audio_label}]",
            "-t", f"{total:.3f}", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", str(dest)]
    run(cmd, timeout=1800)
    return probe(dest)


# ---------------------------------------------------------------- demo renders (no AI involved)

def render_demo_clip(dest: Path, width: int, height: int, duration: int, label: str, fonts_dir: Path, image: Path | None = None) -> Path:
    """Renders an obviously-synthetic SAMPLE clip. With an image, animates it with a slow zoom (Ken Burns)."""
    font = fonts_dir / "OpenSans.ttf"
    text = _drawtext_escape(label[:60])
    overlay = (
        f"drawtext=fontfile='{_filter_path(font)}':text='SAMPLE OUTPUT':fontcolor=white:fontsize=h/18:x=(w-tw)/2:y=h*0.08:box=1:boxcolor=black@0.5:boxborderw=16,"
        f"drawtext=fontfile='{_filter_path(font)}':text='{text}':fontcolor=white:fontsize=h/34:x=(w-tw)/2:y=h*0.86:box=1:boxcolor=black@0.4:boxborderw=10"
    )
    if image is not None:
        frames = duration * 24
        vf = (f"scale={width * 2}:{height * 2}:force_original_aspect_ratio=increase,crop={width * 2}:{height * 2},"
              f"zoompan=z='min(zoom+0.0015,1.25)':d={frames}:x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':s={width}x{height}:fps=24,{overlay},format=yuv420p")
        cmd = [FFMPEG, "-y", "-loglevel", "error", "-loop", "1", "-i", str(image), "-vf", vf, "-t", str(duration)]
    else:
        src = f"gradients=s={width}x{height}:c0=0x6C4CF5:c1=0xFF5C7A:x0=0:y0=0:x1={width}:y1={height}:speed=0.03:duration={duration}:rate=24"
        vf = f"drawbox=x='(w/2)-60+80*sin(t*2)':y='(h/2)-60':w=120:h=120:color=white@0.35:t=fill,{overlay},format=yuv420p"
        cmd = [FFMPEG, "-y", "-loglevel", "error", "-f", "lavfi", "-i", src, "-vf", vf, "-t", str(duration)]
    run(cmd + ["-c:v", "libx264", "-preset", "veryfast", "-crf", "28", "-an", "-movflags", "+faststart", str(dest)])
    return dest


def render_demo_image(dest: Path, width: int, height: int, label: str, fonts_dir: Path, image: Path | None = None) -> Path:
    font = fonts_dir / "OpenSans.ttf"
    overlay = f"drawtext=fontfile='{_filter_path(font)}':text='SAMPLE · {_drawtext_escape(label[:30])}':fontcolor=white:fontsize=h/20:x=(w-tw)/2:y=h*0.85:box=1:boxcolor=black@0.5:boxborderw=12"
    if image is not None:
        cmd = [FFMPEG, "-y", "-loglevel", "error", "-i", str(image), "-vf",
               f"scale={width}:{height}:force_original_aspect_ratio=increase,crop={width}:{height},hue=s=1.8,edgedetect=mode=colormix:high=0.2,{overlay}"]
    else:
        cmd = [FFMPEG, "-y", "-loglevel", "error", "-f", "lavfi", "-i", f"gradients=s={width}x{height}:c0=0x6C4CF5:c1=0xFFC93C:duration=0.1", "-vf", overlay]
    run(cmd + ["-frames:v", "1", str(dest)])
    return dest


def render_demo_speech(dest: Path, text: str) -> Path:
    """A soft tone sequence standing in for narration (length ~ words / 2.5 s). Not speech."""
    seconds = max(1.5, len(text.split()) / 2.5)
    run([FFMPEG, "-y", "-loglevel", "error", "-f", "lavfi", "-i",
         f"aevalsrc=0.15*sin(2*PI*330*t)*lt(mod(t\\,0.4)\\,0.25):s=44100:d={seconds:.2f}", "-c:a", "aac", "-b:a", "96k", "-f", "adts", str(dest)])
    return dest


def _drawtext_escape(s: str) -> str:
    return s.replace("\\", "\\\\").replace("'", "’").replace(":", "\\:").replace("%", "\\%")
