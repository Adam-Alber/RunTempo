"""多音源插件抽象契约与统一数据模型（参考 Rhine Music Database 插件架构）。"""

from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field


@dataclass(slots=True)
class PluginManifest:
    """音源插件声明清单。"""

    id: str
    name: str
    version: str
    description: str
    author: str
    kind: str = "builtin"  # "builtin" | "external"
    capabilities: list[str] = field(default_factory=list)
    auth_fields: list[dict[str, str]] = field(default_factory=list)


@dataclass(slots=True)
class TrackItem:
    """跨音源统一曲目模型。"""

    source_id: str
    remote_id: str
    title: str
    artist: str
    album: str = ""
    duration: float = 0.0
    cover_url: str = ""
    uri: str = ""

    def __post_init__(self) -> None:
        if not self.uri:
            self.uri = f"{self.source_id}://{self.remote_id}"

    def to_song_dict(self) -> dict[str, object]:
        return {
            "path": self.uri,
            "title": self.title,
            "artist": self.artist,
            "album": self.album,
            "duration": float(self.duration or 0.0),
            "source_id": self.source_id,
            "remote_id": self.remote_id,
            "cover_url": self.cover_url,
        }


@dataclass(slots=True)
class PlaybackInfo:
    """音源解析后的可流式播放信息。"""

    url: str
    headers: dict[str, str] = field(default_factory=dict)
    ext: str = "mp3"
    supports_auto_bpm: bool = True
    quality: str = ""
    is_trial: bool = False


class MusicSourcePlugin(ABC):
    """第三方或本地音源插件基类。"""

    manifest: PluginManifest

    def configure(self, credentials: dict[str, str]) -> None:
        """注入插件凭据配置（如 Cookie）。"""
        self._credentials = dict(credentials or {})

    @abstractmethod
    def search(self, keyword: str, limit: int = 30) -> list[TrackItem]:
        """按关键词搜索曲目。"""

    def get_featured(self, limit: int = 40) -> list[TrackItem]:
        """获取默认推荐曲库/榜单。"""
        return []

    @abstractmethod
    def resolve_playback(self, remote_id: str) -> PlaybackInfo:
        """根据远端曲目 ID 解析实时音频流地址与请求头。"""

    def import_playlist(self, url_or_id: str) -> tuple[str, list[TrackItem]]:
        """导入在线歌单或合集，返回 (歌单名称, 曲目列表)。"""
        raise NotImplementedError("当前音源暂不支持歌单/合集导入")
