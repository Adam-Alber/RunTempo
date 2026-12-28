"""音频元数据读取、BPM 自动检测与实时保调变速倍率规划模块（无 Qt 依赖）。"""

from __future__ import annotations

import math
from pathlib import Path
from typing import Any

import numpy as np
import soundfile as sf
from mutagen import File as MutagenFile

SUPPORTED_EXT = (".mp3", ".wav", ".flac", ".ogg", ".m4a")


def read_metadata(path: str | Path) -> dict[str, Any]:
    """读取音频文件标题、艺术家、专辑与时长。"""
    p = Path(path)
    title = p.stem
    artist = "未知艺术家"
    album = ""
    duration: float | None = None

    try:
        audio = MutagenFile(str(p), easy=True)
        if audio is not None:
            if getattr(audio, "info", None) is not None and getattr(
                audio.info, "length", None
            ):
                duration = float(audio.info.length)
            tags = getattr(audio, "tags", None) or audio
            if tags:
                raw_title = tags.get("title")
                if raw_title and isinstance(raw_title, (list, tuple)) and raw_title[0]:
                    title = str(raw_title[0]).strip() or title
                elif isinstance(raw_title, str) and raw_title.strip():
                    title = raw_title.strip()

                raw_artist = tags.get("artist")
                if raw_artist and isinstance(raw_artist, (list, tuple)) and raw_artist[0]:
                    artist = str(raw_artist[0]).strip() or artist
                elif isinstance(raw_artist, str) and raw_artist.strip():
                    artist = raw_artist.strip()

                raw_album = tags.get("album")
                if raw_album and isinstance(raw_album, (list, tuple)) and raw_album[0]:
                    album = str(raw_album[0]).strip()
                elif isinstance(raw_album, str) and raw_album.strip():
                    album = raw_album.strip()
    except Exception:
        pass

    if duration is None:
        try:
            duration = float(sf.info(str(p)).duration)
        except Exception:
            duration = 0.0

    return {
        "path": str(p),
        "title": title,
        "artist": artist,
        "album": album,
        "duration": round(float(duration), 2),
        "source_id": "local",
    }


def detect_bpm(path: str | Path, allow_offset: bool = True) -> float:
    """使用 librosa 延迟加载检测音频 BPM，精确到 1 位小数。"""
    import librosa

    p = str(path)
    try:
        info = sf.info(p)
    except Exception as exc:
        raise ValueError(
            "当前格式不支持自动测速，请在曲目目录页双击 BPM 手动输入"
        ) from exc

    if allow_offset:
        dur = float(info.duration)
        offset = 15.0 if dur > 60.0 else 0.0
        load_dur = min(90.0, max(1.0, dur - offset)) if dur > 0 else 90.0
        y, sr = librosa.load(p, sr=22050, mono=True, offset=offset, duration=load_dur)
    else:
        y, sr = sf.read(p, dtype="float32", always_2d=False)
        if y.ndim > 1:
            y = np.mean(y, axis=1)
        if sr != 22050:
            y = librosa.resample(y, orig_sr=sr, target_sr=22050)
            sr = 22050
        if y.size > 25 * sr:
            y = y[5 * sr : 65 * sr]

    if y.size == 0:
        raise ValueError("音频内容为空，无法检测 BPM")

    tempo, _ = librosa.beat.beat_track(y=y, sr=sr)
    bpm = round(float(np.atleast_1d(tempo)[0]), 1)
    if bpm <= 0.0 or math.isnan(bpm):
        raise ValueError("未能识别出有效的节拍速度")
    return bpm


def plan_stretch(
    song_bpm: float, target_bpm: float, smart: bool = True
) -> tuple[float, float]:
    """计算最接近目标步频的倍率档位与播放速率 rate。"""
    if song_bpm <= 0 or target_bpm <= 0:
        raise ValueError("BPM 必须大于 0")

    multipliers: tuple[float, ...] = (0.5, 1, 2) if smart else (1,)
    best_mult: float = 1
    best_rate: float = float(target_bpm) / float(song_bpm)
    best_cost = float("inf")

    for m in multipliers:
        rate = float(target_bpm) / (float(song_bpm) * m)
        cost = abs(math.log(rate))
        if cost < best_cost:
            best_cost = cost
            best_mult = m
            best_rate = rate

    return best_mult, best_rate


def stretch_percent(rate: float) -> float:
    """返回相对于原速的变化百分比，例如 1.125 -> +12.5。"""
    return (float(rate) - 1.0) * 100.0


def within_limit(rate: float, max_pct: float) -> bool:
    """判断变速幅度是否在允许的最大百分比范围内。"""
    return abs(stretch_percent(rate)) <= float(max_pct) + 1e-6


def compute_playback_rate(
    song_bpm: float | None,
    target_bpm: float,
    max_pct: float,
    smart: bool = True,
    sync_lock: bool = True,
    clamp_over_limit: bool = False,
    manual_offset_pct: float = 0.0,
) -> tuple[float, float, bool]:
    """计算当前播放器的最终实时倍率。

    返回 (multiplier, final_rate, is_over_limit)。
    """
    if not sync_lock or song_bpm is None or song_bpm <= 0:
        mult: float = 1
        base_rate = 1.0
        over_limit = False
    else:
        mult, rate = plan_stretch(float(song_bpm), float(target_bpm), smart=smart)
        over_limit = not within_limit(rate, max_pct)
        if over_limit:
            if clamp_over_limit:
                lo = 1.0 - float(max_pct) / 100.0
                hi = 1.0 + float(max_pct) / 100.0
                base_rate = max(lo, min(hi, rate))
            else:
                base_rate = 1.0
        else:
            base_rate = rate

    final_rate = base_rate * (1.0 + float(manual_offset_pct) / 100.0)
    final_rate = round(max(0.5, min(2.0, final_rate)), 4)
    return mult, final_rate, over_limit
