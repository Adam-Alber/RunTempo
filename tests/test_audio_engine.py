"""audio_engine v2 单元测试：BPM 检测（本地与流媒体片段）及实时倍率计算。"""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

import numpy as np
import soundfile as sf

import audio_engine


def _synthesize_click_track(
    out_path: Path, bpm: float = 120.0, duration_s: float = 30.0, sr: int = 22050
) -> Path:
    n_samples = int(duration_s * sr)
    y = np.zeros(n_samples, dtype=np.float32)

    click_len = int(0.04 * sr)
    t_click = np.arange(click_len) / sr
    click = (
        0.8 * np.sin(2.0 * np.pi * 1000.0 * t_click) * np.exp(-60.0 * t_click)
    ).astype(np.float32)

    step = 60.0 / bpm
    beat_time = 0.25
    while beat_time + 0.05 < duration_s:
        idx = int(beat_time * sr)
        end = min(idx + click_len, n_samples)
        y[idx:end] += click[: end - idx]
        beat_time += step

    sf.write(str(out_path), y, sr, format="WAV", subtype="PCM_16")
    return out_path


class TestAudioEngine(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp_dir = tempfile.TemporaryDirectory()
        self.tmp_path = Path(self.tmp_dir.name)
        self.wav_120 = _synthesize_click_track(
            self.tmp_path / "click_120.wav", bpm=120.0, duration_s=30.0
        )

    def tearDown(self) -> None:
        self.tmp_dir.cleanup()

    def test_detect_bpm_local_and_snippet_mode(self) -> None:
        bpm_offset = audio_engine.detect_bpm(self.wav_120, allow_offset=True)
        self.assertAlmostEqual(bpm_offset, 120.0, delta=3.0)

        bpm_snippet = audio_engine.detect_bpm(self.wav_120, allow_offset=False)
        self.assertAlmostEqual(bpm_snippet, 120.0, delta=3.0)

    def test_plan_stretch_and_compute_playback_rate(self) -> None:
        mult, rate = audio_engine.plan_stretch(90, 180, smart=True)
        self.assertEqual(mult, 2)
        self.assertAlmostEqual(rate, 1.0, places=6)

        # 正常范围同步
        m, r, over = audio_engine.compute_playback_rate(
            160, 180, max_pct=25, smart=True, sync_lock=True
        )
        self.assertEqual(m, 1)
        self.assertAlmostEqual(r, 1.125, places=4)
        self.assertFalse(over)

        # 关闭 sync_lock 回退 1.0
        _, r_off, over_off = audio_engine.compute_playback_rate(
            160, 180, max_pct=25, smart=True, sync_lock=False
        )
        self.assertAlmostEqual(r_off, 1.0, places=4)
        self.assertFalse(over_off)

        # 超限不钳制 -> 1.0；超限钳制 -> 1.25
        _, r_noclamp, over1 = audio_engine.compute_playback_rate(
            128, 180, max_pct=25, smart=True, sync_lock=True, clamp_over_limit=False
        )
        self.assertTrue(over1)
        self.assertAlmostEqual(r_noclamp, 1.0, places=4)

        _, r_clamp, over2 = audio_engine.compute_playback_rate(
            128, 180, max_pct=25, smart=True, sync_lock=True, clamp_over_limit=True
        )
        self.assertTrue(over2)
        self.assertAlmostEqual(r_clamp, 1.25, places=4)

        # PotPlayer 实时微调 +5%
        _, r_nudge, _ = audio_engine.compute_playback_rate(
            180, 180, max_pct=25, smart=True, sync_lock=True, manual_offset_pct=5.0
        )
        self.assertAlmostEqual(r_nudge, 1.05, places=4)


if __name__ == "__main__":
    unittest.main()
