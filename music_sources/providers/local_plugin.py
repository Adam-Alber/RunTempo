"""本地曲库音源插件。"""

from __future__ import annotations

from pathlib import Path

from music_sources.base import (
    MusicSourcePlugin,
    PlaybackInfo,
    PluginManifest,
    TrackItem,
)


class LocalSourcePlugin(MusicSourcePlugin):
    """本地音频文件导入与实时变速播放音源。"""

    manifest = PluginManifest(
        id="local",
        name="本地曲库",
        version="2.0.0",
        description="导入本地 MP3 / WAV / FLAC / OGG / M4A 音频文件，支持离线测速与实时保调变速。",
        author="RunTempo",
        kind="builtin",
        capabilities=["LOCAL_IMPORT", "AUTO_BPM", "STREAM"],
        auth_fields=[],
    )

    def search(self, keyword: str, limit: int = 30) -> list[TrackItem]:
        return []

    def resolve_playback(self, remote_id: str) -> PlaybackInfo:
        ext = Path(remote_id).suffix.lstrip(".").lower() or "mp3"
        return PlaybackInfo(url=remote_id, headers={}, ext=ext, supports_auto_bpm=True)
