"""音源管理器：专注管理本地曲库与网易云音乐官方认证音源。"""

from __future__ import annotations

from pathlib import Path
from typing import Any

from data_manager import DataManager
from music_sources.base import MusicSourcePlugin, PlaybackInfo, TrackItem
from music_sources.providers.local_plugin import LocalSourcePlugin
from music_sources.providers.netease_plugin import NetEasePlugin


class PluginManager:
    """管理本地曲库与网易云音乐音源及会话凭据。"""

    def __init__(self, dm: DataManager, external_dir: str | Path | None = None) -> None:
        self._dm = dm
        self.external_dir = Path(external_dir) if external_dir else None
        self._plugins: dict[str, MusicSourcePlugin] = {}
        self.reload()

    def reload(self) -> None:
        self._plugins = {
            "local": LocalSourcePlugin(),
            "netease": NetEasePlugin(),
        }
        for pid, plugin in self._plugins.items():
            plugin.configure(self._dm.get_plugin_credentials(pid))

    def list_plugins(self) -> list[MusicSourcePlugin]:
        return list(self._plugins.values())

    def get_plugin(self, plugin_id: str) -> MusicSourcePlugin | None:
        return self._plugins.get(plugin_id)

    def netease_plugin(self) -> NetEasePlugin:
        plugin = self._plugins.get("netease")
        assert isinstance(plugin, NetEasePlugin)
        return plugin

    def save_credentials(self, plugin_id: str, creds: dict[str, str]) -> None:
        self._dm.set_plugin_credentials(plugin_id, creds)
        plugin = self._plugins.get(plugin_id)
        if plugin is not None:
            plugin.configure(self._dm.get_plugin_credentials(plugin_id))

    def get_credentials(self, plugin_id: str) -> dict[str, str]:
        return self._dm.get_plugin_credentials(plugin_id)

    def search(self, plugin_id: str, keyword: str, limit: int = 30) -> list[TrackItem]:
        return self._require(plugin_id).search(keyword, limit=limit)

    def get_featured(self, plugin_id: str, limit: int = 30) -> list[TrackItem]:
        return self._require(plugin_id).get_featured(limit=limit)

    def get_home_recommendations(
        self,
        plugin_id: str = "netease",
        playlist_limit: int = 18,
        song_limit: int = 20,
        category: str = "全部",
    ) -> dict[str, Any]:
        return self.netease_plugin().get_home_recommendations(
            playlist_limit=playlist_limit,
            song_limit=song_limit,
            category=category,
        )

    def import_playlist(
        self, plugin_id: str, url_or_id: str
    ) -> tuple[str, list[TrackItem]]:
        return self._require(plugin_id).import_playlist(url_or_id)

    def resolve_playback(self, plugin_id: str, remote_id: str) -> PlaybackInfo:
        return self._require(plugin_id).resolve_playback(remote_id)

    def get_song_bpm(self, remote_id: str) -> float | None:
        return self.netease_plugin().get_song_bpm(remote_id)

    def qr_login_begin(self, plugin_id: str = "netease") -> dict[str, str]:
        return self.netease_plugin().qr_login_begin()

    def qr_login_poll(self, plugin_id: str, unikey: str) -> dict[str, Any]:
        return self.netease_plugin().qr_login_poll(unikey)

    def get_account_info(self, plugin_id: str = "netease") -> dict[str, Any]:
        return self.netease_plugin().get_account_info()

    def list_user_playlists(
        self, plugin_id: str = "netease", uid: int | None = None
    ) -> list[dict[str, Any]]:
        return self.netease_plugin().list_user_playlists(uid=uid)

    def _require(self, plugin_id: str) -> MusicSourcePlugin:
        plugin = self._plugins.get(plugin_id)
        if plugin is None:
            raise KeyError(f"未找到音源: {plugin_id}")
        return plugin
