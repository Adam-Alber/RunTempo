"""RunTempo 多音源插件包。"""

from music_sources.base import MusicSourcePlugin, PlaybackInfo, PluginManifest, TrackItem
from music_sources.plugin_manager import PluginManager
from music_sources.stream_proxy import LocalStreamProxy

__all__ = [
    "LocalStreamProxy",
    "MusicSourcePlugin",
    "PlaybackInfo",
    "PluginManager",
    "PluginManifest",
    "TrackItem",
]
