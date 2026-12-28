"""QWebChannel 前后端桥接模块：向 HTML/JS 暴露网易云登录、歌单、官方百科 BPM 与实时保调播放 API。"""

from __future__ import annotations

import base64
import json
import shutil
from datetime import datetime
from pathlib import Path
from typing import Any

import qrcode
from PySide6.QtCore import QBuffer, QIODevice, QObject, QTimer, QUrl, Signal, Slot
from PySide6.QtGui import QColor, QDesktopServices, QImage
from PySide6.QtMultimedia import QAudioOutput, QMediaPlayer
from PySide6.QtWidgets import QFileDialog, QWidget

import audio_engine
from data_manager import (
    STATUS_ANALYZING,
    STATUS_ERROR,
    STATUS_PENDING,
    STATUS_READY,
    DataManager,
)
from music_sources.base import PlaybackInfo, TrackItem
from music_sources.plugin_manager import PluginManager
from music_sources.stream_proxy import LocalStreamProxy
from runtime_paths import app_data_root
from workers import AnalysisQueue, OnlineTaskRunner, WikiBpmBatchFetcher


def render_qr_qimage(url: str, box_size: int = 7) -> QImage:
    """使用 qrcode 与 QImage 渲染清晰二维码（无 Pillow 依赖）。"""
    qr = qrcode.QRCode(border=2, box_size=1)
    qr.add_data(url)
    qr.make(fit=True)
    matrix = qr.get_matrix()
    n = len(matrix)
    img = QImage(n * box_size, n * box_size, QImage.Format_RGB32)
    img.fill(QColor("#FFFFFF"))
    black = QColor("#0E1116").rgb()
    for r, row in enumerate(matrix):
        for c, cell in enumerate(row):
            if cell:
                for dy in range(box_size):
                    for dx in range(box_size):
                        img.setPixel(c * box_size + dx, r * box_size + dy, black)
    return img


def qr_to_base64_png(url: str, box_size: int = 7) -> str:
    """将二维码渲染为 base64 PNG 字符串，供前端 <img src="data:image/png;base64,..."> 使用。"""
    img = render_qr_qimage(url, box_size=box_size)
    buf = QBuffer()
    buf.open(QIODevice.WriteOnly)
    img.save(buf, "PNG")
    raw = bytes(buf.data())
    buf.close()
    return base64.b64encode(raw).decode("ascii")


class BackendBridge(QObject):
    """供 QWebChannel 挂载为 window.backend 的统一后端桥接对象。"""

    stateChanged = Signal(str)
    playlistsChanged = Signal(str)
    tracksChanged = Signal(str)
    accountChanged = Signal(str)
    qrStatusChanged = Signal(str)
    searchResultsChanged = Signal(str)
    discoverChanged = Signal(str)
    cacheInfoChanged = Signal(str)
    toastEmitted = Signal(str, str)

    PLAY_MODES = ("list_loop", "single_loop", "sequential")

    def __init__(
        self,
        data_manager: DataManager,
        plugin_manager: PluginManager | None = None,
        stream_proxy: LocalStreamProxy | None = None,
        parent_widget: QWidget | None = None,
        parent: QObject | None = None,
        default_cache_dir: str | Path | None = None,
    ) -> None:
        super().__init__(parent)
        self.dm = data_manager
        base_dir = app_data_root()
        self.pm = plugin_manager or PluginManager(self.dm, base_dir / "plugins")
        self.proxy = stream_proxy or LocalStreamProxy()
        self._parent_widget = parent_widget

        self._active_playlist_type = "local"
        self._active_playlist_id: str | int = self._first_local_playlist_id()
        self._active_playlist_name = "我的跑步歌单"
        self._active_tracks: list[dict[str, Any]] = []
        self._netease_playlists: list[dict[str, Any]] = []
        self._account_info: dict[str, Any] = {"logged_in": False}
        self._error_messages: dict[int, str] = {}

        self._current_track: dict[str, Any] | None = None
        self._manual_offset_pct = 0.0
        self._playing = False
        self._position_ms = 0
        self._duration_ms = 0
        self._desired_rate = 1.0
        self._over_limit = False
        self._pending_tasks: dict[int, tuple[str, Any]] = {}
        self._qr_unikey: str | None = None
        self._qr_png_b64: str = ""

        # Audio engine (Qt 6.12 native pitchCompensation)
        self.audio_output = QAudioOutput(self)
        self.audio_output.setVolume(int(self.dm.get_setting("volume", "85")) / 100.0)
        self.player = QMediaPlayer(self)
        self.player.setAudioOutput(self.audio_output)
        self._apply_pitch_comp(self._pitch_comp())

        self.player.positionChanged.connect(self._on_pos_changed)
        self.player.durationChanged.connect(self._on_dur_changed)
        self.player.playbackStateChanged.connect(self._on_playback_state_changed)
        self.player.mediaStatusChanged.connect(self._on_media_status_changed)
        self.player.errorOccurred.connect(self._on_player_error)

        # Workers & Local Cache Directory
        self._default_cache_dir = (
            Path(default_cache_dir).resolve()
            if default_cache_dir is not None
            else (base_dir / "data" / "stream_cache").resolve()
        )
        self._cache_dir = self._resolve_configured_cache_dir()
        self.analysis_queue = AnalysisQueue(self.pm, self.proxy, self._cache_dir, self)
        self.analysis_queue.started.connect(self._on_analysis_started)
        self.analysis_queue.analyzed.connect(self._on_analysis_finished)
        self.analysis_queue.failed.connect(self._on_analysis_failed)
        self.analysis_queue.cacheWritten.connect(self._on_cache_written)

        self.wiki_fetcher = WikiBpmBatchFetcher(self.pm, max_workers=4, parent=self)
        self.wiki_fetcher.bpmResolved.connect(self._on_wiki_bpm_resolved)
        self.wiki_fetcher.bpmMissing.connect(self._on_wiki_bpm_missing)

        self._tracks_flush_timer = QTimer(self)
        self._tracks_flush_timer.setSingleShot(True)
        self._tracks_flush_timer.setInterval(250)
        self._tracks_flush_timer.timeout.connect(self._emit_tracks)

        self.net_runner = OnlineTaskRunner(self)
        self.net_runner.taskFinished.connect(self._on_net_finished)
        self.net_runner.taskFailed.connect(self._on_net_failed)

        self._qr_timer = QTimer(self)
        self._qr_timer.setInterval(1500)
        self._qr_timer.timeout.connect(self._poll_qr_once)

        self._reload_local_tracks(emit=False)
        for pending in self.dm.songs_needing_analysis():
            sid = int(pending["id"])
            self.analysis_queue.enqueue(
                sid,
                str(pending.get("source_id") or "local"),
                str(pending["path"]),
                pending.get("remote_id"),
            )

    def _apply_pitch_comp(self, enabled: bool) -> None:
        avail_fn = getattr(self.player, "pitchCompensationAvailability", None)
        if callable(avail_fn):
            avail = avail_fn()
            unavail = getattr(
                getattr(QMediaPlayer, "PitchCompensationAvailability", None),
                "Unavailable",
                None,
            )
            if unavail is not None and avail == unavail:
                return
        self.player.setPitchCompensation(bool(enabled))

    def _first_local_playlist_id(self) -> int:
        pls = self.dm.list_playlists()
        return int(pls[0]["id"]) if pls else 1

    def _target_bpm(self) -> int:
        return int(self.dm.get_setting("target_bpm", "180"))

    def _max_stretch(self) -> int:
        return int(self.dm.get_setting("max_stretch", "25"))

    def _smart_octave(self) -> bool:
        return self.dm.get_setting("smart_octave", "1") == "1"

    def _sync_lock(self) -> bool:
        return self.dm.get_setting("sync_lock", "1") == "1"

    def _pitch_comp(self) -> bool:
        return self.dm.get_setting("pitch_compensation", "1") == "1"

    def _clamp_over_limit(self) -> bool:
        return self.dm.get_setting("clamp_over_limit", "0") == "1"

    def _volume(self) -> int:
        return int(self.dm.get_setting("volume", "85"))

    def _play_mode(self) -> str:
        m = self.dm.get_setting("play_mode", "list_loop")
        return m if m in self.PLAY_MODES else "list_loop"

    def _resolve_configured_cache_dir(self) -> Path:
        raw = self.dm.get_setting("cache_dir", "").strip()
        if raw:
            try:
                p = Path(raw).expanduser().resolve()
                p.mkdir(parents=True, exist_ok=True)
                return p
            except OSError:
                pass
        self._default_cache_dir.mkdir(parents=True, exist_ok=True)
        return self._default_cache_dir

    def _cache_max_mb(self) -> int:
        try:
            val = int(self.dm.get_setting("cache_max_mb", "512"))
        except (TypeError, ValueError):
            val = 512
        if val <= 0:
            return 0
        return max(50, min(4096, val))

    def _cache_auto_clean(self) -> bool:
        return self.dm.get_setting("cache_auto_clean", "1") == "1"

    def _list_cache_files(self, directory: Path | None = None) -> list[dict[str, Any]]:
        target = directory or self._cache_dir
        if not target.is_dir():
            return []
        entries: list[dict[str, Any]] = []
        try:
            for p in target.iterdir():
                if not p.is_file() or p.name.startswith("."):
                    continue
                try:
                    st = p.stat()
                except OSError:
                    continue
                entries.append(
                    {
                        "name": p.name,
                        "size_bytes": int(st.st_size),
                        "modified_ts": float(st.st_mtime),
                        "modified_at": datetime.fromtimestamp(st.st_mtime).strftime(
                            "%Y-%m-%d %H:%M"
                        ),
                        "ext": p.suffix.lstrip(".").upper() or "BIN",
                    }
                )
        except OSError:
            return []
        entries.sort(key=lambda x: x["modified_ts"], reverse=True)
        return entries

    def build_cache_info_dict(self) -> dict[str, Any]:
        files = self._list_cache_files(self._cache_dir)
        total_bytes = sum(int(f["size_bytes"]) for f in files)
        bpm_stats = self.dm.get_bpm_cache_stats()
        return {
            "cache_dir": str(self._cache_dir),
            "default_cache_dir": str(self._default_cache_dir),
            "is_default": self._cache_dir.resolve() == self._default_cache_dir.resolve(),
            "total_bytes": total_bytes,
            "file_count": len(files),
            "max_mb": self._cache_max_mb(),
            "auto_clean": self._cache_auto_clean(),
            "bpm_cache_count": bpm_stats["count"],
            "db_size_bytes": bpm_stats["db_size_bytes"],
            "db_path": bpm_stats["db_path"],
            "files": files,
        }

    def _emit_cache_info(self) -> None:
        self.cacheInfoChanged.emit(
            json.dumps(self.build_cache_info_dict(), ensure_ascii=False)
        )

    def _enforce_cache_limit(self) -> int:
        max_mb = self._cache_max_mb()
        if not self._cache_auto_clean() or max_mb <= 0:
            return 0
        limit_bytes = max_mb * 1024 * 1024
        files = self._list_cache_files(self._cache_dir)
        total_bytes = sum(int(f["size_bytes"]) for f in files)
        if total_bytes <= limit_bytes:
            return 0
        removed = 0
        # 按修改时间从最旧到最新清理
        for entry in sorted(files, key=lambda x: x["modified_ts"]):
            if total_bytes <= limit_bytes:
                break
            fp = self._cache_dir / entry["name"]
            try:
                fp.unlink(missing_ok=True)
                total_bytes -= int(entry["size_bytes"])
                removed += 1
            except OSError:
                continue
        return removed

    def _safe_cache_file(self, name: str) -> Path | None:
        raw = str(name or "").strip()
        if not raw or Path(raw).name != raw or raw in (".", ".."):
            return None
        base = self._cache_dir.resolve()
        candidate = (base / raw).resolve()
        if candidate.parent != base:
            return None
        return candidate

    def _move_cache_files(self, src_dir: Path, dst_dir: Path) -> int:
        if src_dir.resolve() == dst_dir.resolve() or not src_dir.is_dir():
            return 0
        moved = 0
        for p in list(src_dir.iterdir()):
            if not p.is_file() or p.name.startswith("."):
                continue
            dst = dst_dir / p.name
            try:
                if dst.exists():
                    if dst.stat().st_mtime >= p.stat().st_mtime:
                        p.unlink(missing_ok=True)
                        moved += 1
                        continue
                    dst.unlink(missing_ok=True)
                shutil.move(str(p), str(dst))
                moved += 1
            except OSError:
                continue
        return moved

    def _switch_cache_dir(self, target_path: Path, persist_value: str) -> tuple[bool, str]:
        try:
            resolved = target_path.expanduser().resolve()
            resolved.mkdir(parents=True, exist_ok=True)
            probe = resolved / ".runtempo_write_test"
            probe.write_text("ok", encoding="utf-8")
            probe.unlink(missing_ok=True)
        except OSError as exc:
            return False, f"缓存目录不可写：{exc}"

        old_dir = self._cache_dir
        moved = self._move_cache_files(old_dir, resolved)
        self._cache_dir = resolved
        self.dm.set_setting("cache_dir", persist_value)
        self.analysis_queue.set_cache_dir(resolved)
        pruned = self._enforce_cache_limit()
        self._emit_cache_info()
        extra = f"（已迁移 {moved} 个缓存文件）" if moved else ""
        if pruned:
            extra += f"，超限自动清理 {pruned} 个最旧文件"
        return True, f"缓存目录已更新为：{resolved}{extra}"

    def _on_cache_written(self) -> None:
        self._enforce_cache_limit()
        self._emit_cache_info()

    # ------------------------------------------------------------------
    # 状态快照构建
    # ------------------------------------------------------------------
    def _compute_rate(self, song: dict[str, Any] | None) -> tuple[float, float, bool]:
        bpm = song.get("bpm") if song is not None else None
        return audio_engine.compute_playback_rate(
            song_bpm=float(bpm) if bpm is not None else None,
            target_bpm=self._target_bpm(),
            max_pct=self._max_stretch(),
            smart=self._smart_octave(),
            sync_lock=self._sync_lock(),
            clamp_over_limit=self._clamp_over_limit(),
            manual_offset_pct=self._manual_offset_pct,
        )

    def _enrich_track(self, song: dict[str, Any]) -> dict[str, Any]:
        item = dict(song)
        bpm = item.get("bpm")
        if bpm is not None and float(bpm) > 0:
            mult, rate, over = audio_engine.compute_playback_rate(
                float(bpm),
                self._target_bpm(),
                self._max_stretch(),
                smart=self._smart_octave(),
                sync_lock=self._sync_lock(),
                clamp_over_limit=self._clamp_over_limit(),
                manual_offset_pct=0.0,
            )
            item["stretch_mult"] = mult
            item["stretch_rate"] = rate
            item["stretch_pct"] = round(audio_engine.stretch_percent(rate), 1)
            item["over_limit"] = over
        else:
            item["stretch_mult"] = 1
            item["stretch_rate"] = 1.0
            item["stretch_pct"] = 0.0
            item["over_limit"] = False

        status = str(item.get("status") or STATUS_PENDING)
        if self._current_track and item.get("path") == self._current_track.get("path"):
            item["sync_status"] = "playing"
        elif status == STATUS_ANALYZING:
            item["sync_status"] = "analyzing"
        elif status == STATUS_ERROR:
            item["sync_status"] = "error"
            if item.get("id") in self._error_messages:
                item["error_message"] = self._error_messages[int(item["id"])]
        elif bpm is None:
            item["sync_status"] = "pending"
        elif item["over_limit"]:
            item["sync_status"] = "over_limit"
        elif not self._sync_lock():
            item["sync_status"] = "standby"
        else:
            item["sync_status"] = "synced"
        return item

    def build_state_dict(self) -> dict[str, Any]:
        _, rate, over = self._compute_rate(self._current_track)
        self._desired_rate = rate
        self._over_limit = over
        return {
            "playing": self._playing,
            "position_ms": self._position_ms,
            "duration_ms": self._duration_ms,
            "current_track": self._enrich_track(self._current_track)
            if self._current_track
            else None,
            "target_bpm": self._target_bpm(),
            "live_rate": rate,
            "over_limit": over,
            "sync_lock": self._sync_lock(),
            "pitch_comp": self._pitch_comp(),
            "smart_octave": self._smart_octave(),
            "max_stretch": self._max_stretch(),
            "clamp_over_limit": self._clamp_over_limit(),
            "manual_offset_pct": self._manual_offset_pct,
            "play_mode": self._play_mode(),
            "volume": self._volume(),
            "presets": self.dm.list_presets(),
        }

    def build_playlists_dict(self) -> dict[str, Any]:
        return {
            "local": self.dm.list_playlists(),
            "netease": self._netease_playlists,
            "active": {
                "type": self._active_playlist_type,
                "id": self._active_playlist_id,
                "name": self._active_playlist_name,
            },
        }

    def build_tracks_dict(self) -> dict[str, Any]:
        return {
            "playlist_type": self._active_playlist_type,
            "playlist_id": self._active_playlist_id,
            "playlist_name": self._active_playlist_name,
            "tracks": [self._enrich_track(t) for t in self._active_tracks],
        }

    def _emit_state(self) -> None:
        self.stateChanged.emit(json.dumps(self.build_state_dict(), ensure_ascii=False))

    def _emit_playlists(self) -> None:
        self.playlistsChanged.emit(
            json.dumps(self.build_playlists_dict(), ensure_ascii=False)
        )

    def _emit_tracks(self) -> None:
        self.tracksChanged.emit(json.dumps(self.build_tracks_dict(), ensure_ascii=False))

    def _apply_live_dsp(self) -> None:
        _, rate, over = self._compute_rate(self._current_track)
        self._desired_rate = rate
        self._over_limit = over
        self._apply_pitch_comp(self._pitch_comp())
        self.player.setPlaybackRate(rate)
        self._emit_state()

    def _reload_local_tracks(self, emit: bool = True) -> None:
        if self._active_playlist_type != "local":
            return
        pid = int(self._active_playlist_id)
        for p in self.dm.list_playlists():
            if int(p["id"]) == pid:
                self._active_playlist_name = str(p["name"])
                break
        self._active_tracks = self.dm.list_songs(pid)
        if emit:
            self._emit_playlists()
            self._emit_tracks()

    def _hydrate_tracks_with_wiki_bpm(self, tracks: list[dict[str, Any]]) -> None:
        uris = [str(t.get("path") or "") for t in tracks if t.get("path")]
        cached = self.dm.get_cached_bpms(uris)
        to_fetch: list[tuple[str, str]] = []
        for t in tracks:
            uri = str(t.get("path") or "")
            if uri in cached:
                t["bpm"] = cached[uri]
                t["detected_bpm"] = cached[uri]
                t["status"] = STATUS_READY
            elif str(t.get("source_id") or "") == "netease" and t.get("bpm") is None:
                rid = str(t.get("remote_id") or uri.split("://", 1)[-1])
                t["status"] = STATUS_ANALYZING
                to_fetch.append((uri, rid))
        self.wiki_fetcher.clear()
        if to_fetch:
            self.wiki_fetcher.enqueue_batch(to_fetch)

    # ------------------------------------------------------------------
    # Slots 暴露给 JS（window.backend.*）
    # ------------------------------------------------------------------
    @Slot(result=str)
    def getInitialState(self) -> str:
        tid = self.net_runner.submit(self._fetch_account_and_playlists)
        self._pending_tasks[tid] = ("init_account", None)
        return json.dumps(
            {
                "state": self.build_state_dict(),
                "playlists": self.build_playlists_dict(),
                "tracks": self.build_tracks_dict(),
                "account": self._account_info,
            },
            ensure_ascii=False,
        )

    def _fetch_account_and_playlists(self) -> tuple[dict[str, Any], list[dict[str, Any]]]:
        info = self.pm.get_account_info("netease")
        pls: list[dict[str, Any]] = []
        if info.get("logged_in"):
            pls = self.pm.list_user_playlists("netease", uid=info.get("uid"))
        return info, pls

    # --- 网易云扫码登录 & 云端歌单 ---
    @Slot()
    def startNetEaseQrLogin(self) -> None:
        self._qr_timer.stop()
        tid = self.net_runner.submit(lambda: self.pm.qr_login_begin("netease"))
        self._pending_tasks[tid] = ("qr_begin", None)

    @Slot()
    def cancelNetEaseQrLogin(self) -> None:
        self._qr_timer.stop()
        self._qr_unikey = None

    @Slot()
    def logoutNetEase(self) -> None:
        self._qr_timer.stop()
        self._qr_unikey = None
        self.pm.save_credentials("netease", {})
        self.pm.netease_plugin().logout()
        self._account_info = {"logged_in": False}
        self._netease_playlists = []
        self.accountChanged.emit(json.dumps(self._account_info, ensure_ascii=False))
        self._emit_playlists()
        self.toastEmitted.emit("info", "已退出网易云账号")

    @Slot()
    def refreshNetEasePlaylists(self) -> None:
        tid = self.net_runner.submit(self._fetch_account_and_playlists)
        self._pending_tasks[tid] = ("init_account", None)

    @Slot(str)
    def loadNetEasePlaylist(self, playlist_id: str) -> None:
        tid = self.net_runner.submit(
            lambda: self.pm.import_playlist("netease", playlist_id)
        )
        self._pending_tasks[tid] = ("load_ne_pl", playlist_id)

    @Slot(str, str)
    def saveNetEasePlaylistToLocal(self, playlist_id: str, name: str) -> None:
        tid = self.net_runner.submit(
            lambda: self.pm.import_playlist("netease", playlist_id)
        )
        self._pending_tasks[tid] = ("save_ne_pl", name)

    def _poll_qr_once(self) -> None:
        if not self._qr_unikey:
            self._qr_timer.stop()
            return
        unikey = self._qr_unikey
        tid = self.net_runner.submit(
            lambda: self.pm.qr_login_poll("netease", unikey)
        )
        self._pending_tasks[tid] = ("qr_poll", unikey)

    # --- 本地歌单 CRUD ---
    @Slot(int)
    def selectLocalPlaylist(self, playlist_id: int) -> None:
        self.wiki_fetcher.clear()
        self._active_playlist_type = "local"
        self._active_playlist_id = int(playlist_id)
        self._reload_local_tracks(emit=True)

    @Slot(str)
    def createPlaylist(self, name: str) -> None:
        try:
            pid = self.dm.create_playlist(name)
            self.selectLocalPlaylist(pid)
            self.toastEmitted.emit("success", f"已创建歌单“{name.strip()}”")
        except ValueError as exc:
            self.toastEmitted.emit("error", str(exc))

    @Slot(int, str)
    def renamePlaylist(self, playlist_id: int, name: str) -> None:
        try:
            self.dm.rename_playlist(playlist_id, name)
            self._reload_local_tracks(emit=True)
        except ValueError as exc:
            self.toastEmitted.emit("error", str(exc))

    @Slot(int)
    def deletePlaylist(self, playlist_id: int) -> None:
        pls = self.dm.list_playlists()
        if len(pls) <= 1:
            self.toastEmitted.emit("error", "至少保留一个本地歌单")
            return
        self.dm.delete_playlist(playlist_id)
        if self._active_playlist_type == "local" and int(self._active_playlist_id) == int(playlist_id):
            self._active_playlist_id = self._first_local_playlist_id()
        self._reload_local_tracks(emit=True)

    @Slot()
    def importLocalFiles(self) -> None:
        files, _ = QFileDialog.getOpenFileNames(
            self._parent_widget,
            "导入本地音频",
            str(Path.home() / "Music"),
            "音频文件 (*.mp3 *.wav *.flac *.ogg *.m4a)",
        )
        if files:
            self._import_local_paths([Path(f) for f in files])

    @Slot()
    def importLocalFolder(self) -> None:
        folder = QFileDialog.getExistingDirectory(
            self._parent_widget, "选择音乐文件夹", str(Path.home() / "Music")
        )
        if not folder:
            return
        collected = [
            p
            for p in sorted(Path(folder).rglob("*"))
            if p.is_file() and p.suffix.lower() in audio_engine.SUPPORTED_EXT
        ]
        if not collected:
            self.toastEmitted.emit("info", "该文件夹中未找到支持的音频文件")
            return
        self._import_local_paths(collected)

    def _import_local_paths(self, paths: list[Path]) -> None:
        if self._active_playlist_type != "local":
            self._active_playlist_type = "local"
            self._active_playlist_id = self._first_local_playlist_id()
        pid = int(self._active_playlist_id)
        items = [audio_engine.read_metadata(p) for p in paths]
        new_ids = self.dm.add_songs(pid, items)
        self._reload_local_tracks(emit=True)
        for sid in new_ids:
            s = self.dm.get_song(sid)
            if s is not None:
                self.analysis_queue.enqueue(
                    sid, str(s.get("source_id") or "local"), str(s["path"]), s.get("remote_id")
                )

    @Slot(int, float)
    def updateTrackBpm(self, song_id: int, bpm: float) -> None:
        try:
            self.dm.update_song(song_id, bpm=bpm, status=STATUS_READY)
            if self._current_track and self._current_track.get("id") == song_id:
                self._current_track["bpm"] = round(float(bpm), 1)
                self._apply_live_dsp()
            self._reload_local_tracks(emit=True)
        except ValueError as exc:
            self.toastEmitted.emit("error", str(exc))

    @Slot(int, float)
    def scaleTrackBpm(self, song_id: int, factor: float) -> None:
        s = self.dm.get_song(song_id)
        if s is None or s.get("bpm") is None:
            return
        self.updateTrackBpm(song_id, round(float(s["bpm"]) * float(factor), 1))

    @Slot(int, str, str, float)
    def editTrack(self, song_id: int, title: str, artist: str, bpm: float) -> None:
        try:
            fields: dict[str, Any] = {"title": title, "artist": artist}
            if bpm > 0:
                fields["bpm"] = bpm
                fields["status"] = STATUS_READY
            self.dm.update_song(song_id, **fields)
            self._reload_local_tracks(emit=True)
        except ValueError as exc:
            self.toastEmitted.emit("error", str(exc))

    @Slot(str)
    def deleteTracks(self, ids_json: str) -> None:
        ids = [int(x) for x in json.loads(ids_json)]
        if ids:
            self.dm.delete_songs(ids)
            self._reload_local_tracks(emit=True)

    # --- 实时播放控制 ---
    @Slot(str)
    def playTrack(self, track_json: str) -> None:
        track = json.loads(track_json)
        self._play_track_dict(track)

    def _play_track_dict(self, track: dict[str, Any]) -> None:
        self._current_track = dict(track)
        source_id = str(track.get("source_id") or "local")
        if source_id == "local":
            path = str(track.get("path") or "")
            if not Path(path).is_file():
                self.toastEmitted.emit("error", f"找不到本地音频文件：{path}")
                return
            self._start_player_url(path)
            return

        uri = str(track.get("path") or "")
        rid = str(track.get("remote_id") or uri.split("://", 1)[-1])
        if self._current_track.get("bpm") is None and uri:
            cached = self.dm.get_cached_bpm(uri)
            if cached is not None:
                self._current_track["bpm"] = cached
                self._current_track["status"] = STATUS_READY
            elif source_id == "netease":
                self.wiki_fetcher.prioritize(uri, rid)

        self._emit_tracks()
        self._emit_state()
        tid = self.net_runner.submit(lambda: self.pm.resolve_playback(source_id, rid))
        self._pending_tasks[tid] = ("resolve_play", dict(self._current_track))

    def _start_player_url(self, media_url: str) -> None:
        _, rate, over = self._compute_rate(self._current_track)
        self._desired_rate = rate
        self._over_limit = over
        qurl = (
            QUrl(media_url)
            if media_url.startswith(("http://", "https://"))
            else QUrl.fromLocalFile(media_url)
        )
        self.player.setSource(qurl)
        self._apply_pitch_comp(self._pitch_comp())
        self.player.setPlaybackRate(rate)
        self.player.play()
        self._emit_tracks()
        self._emit_state()

    @Slot()
    def togglePlay(self) -> None:
        if self.player.playbackState() == QMediaPlayer.PlayingState:
            self.player.pause()
        else:
            self.player.play()

    @Slot(int)
    def seek(self, ms: int) -> None:
        self.player.setPosition(max(0, int(ms)))

    @Slot()
    def playNext(self) -> None:
        self._play_adjacent(1)

    @Slot()
    def playPrev(self) -> None:
        self._play_adjacent(-1)

    def _play_adjacent(self, step: int) -> None:
        if not self._active_tracks:
            return
        cur_path = self._current_track.get("path") if self._current_track else None
        idx = next(
            (i for i, t in enumerate(self._active_tracks) if t.get("path") == cur_path),
            -1,
        )
        nxt = (0 if step > 0 else len(self._active_tracks) - 1) if idx < 0 else (idx + step) % len(self._active_tracks)
        self._play_track_dict(self._active_tracks[nxt])

    @Slot(int)
    def setVolume(self, vol: int) -> None:
        v = max(0, min(100, int(vol)))
        self.dm.set_setting("volume", str(v))
        self.audio_output.setVolume(v / 100.0)
        self._emit_state()

    @Slot()
    def cyclePlayMode(self) -> None:
        cur = self._play_mode()
        nxt = self.PLAY_MODES[(self.PLAY_MODES.index(cur) + 1) % len(self.PLAY_MODES)]
        self.dm.set_setting("play_mode", nxt)
        self._emit_state()

    # --- 步频 DSP 参数 ---
    @Slot(int)
    def setTargetBpm(self, bpm: int) -> None:
        bpm = max(120, min(220, int(bpm)))
        self.dm.set_setting("target_bpm", str(bpm))
        self._apply_live_dsp()
        self._emit_tracks()

    @Slot(int)
    def addPreset(self, bpm: int) -> None:
        try:
            self.dm.add_preset(bpm)
            self._emit_state()
        except ValueError as exc:
            self.toastEmitted.emit("error", str(exc))

    @Slot(int)
    def deletePreset(self, bpm: int) -> None:
        self.dm.delete_preset(bpm)
        self._emit_state()

    @Slot(bool)
    def setSyncLock(self, enabled: bool) -> None:
        self.dm.set_setting("sync_lock", "1" if enabled else "0")
        self._apply_live_dsp()
        self._emit_tracks()

    @Slot(bool)
    def setPitchComp(self, enabled: bool) -> None:
        self.dm.set_setting("pitch_compensation", "1" if enabled else "0")
        self._apply_live_dsp()

    @Slot(bool)
    def setSmartOctave(self, enabled: bool) -> None:
        self.dm.set_setting("smart_octave", "1" if enabled else "0")
        self._apply_live_dsp()
        self._emit_tracks()

    @Slot(int)
    def setMaxStretch(self, pct: int) -> None:
        self.dm.set_setting("max_stretch", str(max(10, min(40, int(pct)))))
        self._apply_live_dsp()
        self._emit_tracks()

    @Slot(bool)
    def setClampOverLimit(self, enabled: bool) -> None:
        self.dm.set_setting("clamp_over_limit", "1" if enabled else "0")
        self._apply_live_dsp()

    @Slot(float)
    def nudgeSpeed(self, delta_pct: float) -> None:
        self._manual_offset_pct = max(
            -30.0, min(30.0, self._manual_offset_pct + float(delta_pct))
        )
        self._apply_live_dsp()

    @Slot()
    def resetSpeedNudge(self) -> None:
        self._manual_offset_pct = 0.0
        self._apply_live_dsp()

    # --- 网易云搜歌与加入歌单 ---
    @Slot(str)
    def searchNetEase(self, keyword: str) -> None:
        tid = self.net_runner.submit(lambda: self.pm.search("netease", keyword))
        self._pending_tasks[tid] = ("search", ("netease", keyword))

    @Slot()
    def loadNetEaseHot(self) -> None:
        tid = self.net_runner.submit(lambda: self.pm.get_featured("netease"))
        self._pending_tasks[tid] = ("search", ("netease", ""))

    @Slot(str, str)
    def searchOnline(self, source_id: str, keyword: str) -> None:
        self.searchNetEase(keyword)

    @Slot(str)
    def loadFeatured(self, source_id: str) -> None:
        self.loadNetEaseHot()

    # --- 网易云首页发现推荐 ---
    @Slot(str)
    def loadNetEaseDiscover(self, category: str = "全部") -> None:
        cat = (category or "全部").strip() or "全部"
        tid = self.net_runner.submit(
            lambda: self.pm.get_home_recommendations(
                "netease", playlist_limit=18, song_limit=20, category=cat
            )
        )
        self._pending_tasks[tid] = ("discover", cat)

    # --- 本地缓存与存储设置 ---
    @Slot(result=str)
    def getCacheInfo(self) -> str:
        raw = json.dumps(self.build_cache_info_dict(), ensure_ascii=False)
        self.cacheInfoChanged.emit(raw)
        return raw

    @Slot()
    def chooseCacheDir(self) -> None:
        folder = QFileDialog.getExistingDirectory(
            self._parent_widget,
            "选择本地缓存存放目录",
            str(self._cache_dir),
        )
        if not folder:
            return
        self.setCacheDirPath(folder)

    @Slot(str)
    def setCacheDirPath(self, dir_path: str) -> None:
        raw = str(dir_path or "").strip()
        if not raw:
            self.toastEmitted.emit("error", "缓存目录路径不能为空")
            return
        ok, msg = self._switch_cache_dir(Path(raw), str(Path(raw).expanduser().resolve()))
        self.toastEmitted.emit("success" if ok else "error", msg)

    @Slot()
    def resetCacheDir(self) -> None:
        ok, msg = self._switch_cache_dir(self._default_cache_dir, "")
        self.toastEmitted.emit("success" if ok else "error", msg)

    @Slot()
    def openCacheDir(self) -> None:
        self._cache_dir.mkdir(parents=True, exist_ok=True)
        QDesktopServices.openUrl(QUrl.fromLocalFile(str(self._cache_dir)))

    @Slot(int, bool)
    def setCachePolicy(self, max_mb: int, auto_clean: bool) -> None:
        val = int(max_mb)
        clamped = 0 if val <= 0 else max(50, min(4096, val))
        self.dm.set_setting("cache_max_mb", str(clamped))
        self.dm.set_setting("cache_auto_clean", "1" if auto_clean else "0")
        pruned = self._enforce_cache_limit()
        self._emit_cache_info()
        if pruned > 0:
            self.toastEmitted.emit(
                "info", f"已按容量上限自动清理 {pruned} 个最旧音频缓存文件"
            )

    @Slot(str)
    def deleteCacheFiles(self, names_json: str) -> None:
        try:
            names = json.loads(names_json)
        except json.JSONDecodeError:
            self.toastEmitted.emit("error", "删除参数格式无效")
            return
        if not isinstance(names, list):
            return
        removed = 0
        for name in names:
            fp = self._safe_cache_file(str(name))
            if fp is not None and fp.is_file():
                try:
                    fp.unlink()
                    removed += 1
                except OSError:
                    continue
        self._emit_cache_info()
        if removed:
            self.toastEmitted.emit("success", f"已删除 {removed} 个缓存文件")
        else:
            self.toastEmitted.emit("info", "没有可删除的缓存文件")

    @Slot(str)
    def keepOnlyCacheFiles(self, names_json: str) -> None:
        try:
            names = json.loads(names_json)
        except json.JSONDecodeError:
            self.toastEmitted.emit("error", "保留参数格式无效")
            return
        if not isinstance(names, list):
            return
        keep_set = {
            fp.name
            for name in names
            if (fp := self._safe_cache_file(str(name))) is not None
        }
        removed = 0
        for entry in self._list_cache_files(self._cache_dir):
            if entry["name"] in keep_set:
                continue
            fp = self._safe_cache_file(entry["name"])
            if fp is not None and fp.is_file():
                try:
                    fp.unlink()
                    removed += 1
                except OSError:
                    continue
        self._emit_cache_info()
        self.toastEmitted.emit(
            "success",
            f"已保留 {len(keep_set)} 个指定文件，清理其余 {removed} 个缓存文件",
        )

    @Slot()
    def clearAllAudioCache(self) -> None:
        removed = 0
        for entry in self._list_cache_files(self._cache_dir):
            fp = self._safe_cache_file(entry["name"])
            if fp is not None and fp.is_file():
                try:
                    fp.unlink()
                    removed += 1
                except OSError:
                    continue
        self._emit_cache_info()
        self.toastEmitted.emit(
            "success" if removed else "info",
            f"已清空全部 {removed} 个本地音频缓存文件" if removed else "音频缓存目录已为空",
        )

    @Slot()
    def clearBpmCache(self) -> None:
        removed = self.dm.clear_bpm_cache()
        self._emit_cache_info()
        self.toastEmitted.emit(
            "success" if removed else "info",
            f"已清空 {removed} 条 BPM 缓存记录" if removed else "BPM 缓存已为空",
        )

    @Slot(str)
    def addOnlineTrackToPlaylist(self, track_json: str) -> None:
        t = json.loads(track_json)
        pid = (
            int(self._active_playlist_id)
            if self._active_playlist_type == "local"
            else self._first_local_playlist_id()
        )
        uri = str(t.get("path") or "")
        cached = self.dm.get_cached_bpm(uri) if uri else None
        if cached is not None:
            t["bpm"] = cached
            t["detected_bpm"] = cached
            t["status"] = STATUS_READY
        new_ids = self.dm.add_songs(pid, [t])
        if self._active_playlist_type == "local":
            self._reload_local_tracks(emit=True)
        for sid in new_ids:
            s = self.dm.get_song(sid)
            if s is not None and s.get("bpm") is None:
                self.analysis_queue.enqueue(
                    sid, str(s.get("source_id") or "local"), str(s["path"]), s.get("remote_id")
                )
        self.toastEmitted.emit(
            "success" if new_ids else "info",
            "已加入本地歌单" if new_ids else "该曲目已在本地歌单中",
        )

    # ------------------------------------------------------------------
    # 内部回调
    # ------------------------------------------------------------------
    def _on_wiki_bpm_resolved(self, uri: str, bpm: float) -> None:
        self.dm.set_cached_bpm(uri, bpm, source="wiki")
        changed = False
        for t in self._active_tracks:
            if str(t.get("path") or "") == uri:
                t["bpm"] = bpm
                t["detected_bpm"] = bpm
                t["status"] = STATUS_READY
                changed = True
        if self._current_track and str(self._current_track.get("path") or "") == uri:
            self._current_track["bpm"] = bpm
            self._current_track["status"] = STATUS_READY
            self._apply_live_dsp()
        if changed and not self._tracks_flush_timer.isActive():
            self._tracks_flush_timer.start()

    def _on_wiki_bpm_missing(self, uri: str) -> None:
        changed = False
        for t in self._active_tracks:
            if str(t.get("path") or "") == uri and t.get("bpm") is None:
                t["status"] = STATUS_PENDING
                changed = True
        if changed and not self._tracks_flush_timer.isActive():
            self._tracks_flush_timer.start()

    def _on_net_finished(self, task_id: int, result: object) -> None:
        meta = self._pending_tasks.pop(task_id, None)
        if meta is None:
            return
        kind, payload = meta

        if kind == "init_account":
            info, pls = result  # type: ignore[misc]
            self._account_info = info
            self._netease_playlists = pls
            self.accountChanged.emit(json.dumps(info, ensure_ascii=False))
            self._emit_playlists()
        elif kind == "qr_begin":
            data: dict[str, str] = result  # type: ignore[assignment]
            self._qr_unikey = data["unikey"]
            self._qr_png_b64 = qr_to_base64_png(data["qr_url"])
            self.qrStatusChanged.emit(
                json.dumps(
                    {
                        "status": "waiting",
                        "message": "请使用网易云音乐 App 扫码登录",
                        "qr_png_base64": self._qr_png_b64,
                        "nickname": "",
                        "avatar_url": "",
                    },
                    ensure_ascii=False,
                )
            )
            self._qr_timer.start()
        elif kind == "qr_poll":
            if payload != self._qr_unikey:
                return
            res: dict[str, Any] = result  # type: ignore[assignment]
            status = res.get("status")
            self.qrStatusChanged.emit(
                json.dumps(
                    {
                        "status": status,
                        "message": res.get("message", ""),
                        "qr_png_base64": self._qr_png_b64,
                        "nickname": res.get("nickname", ""),
                        "avatar_url": res.get("avatar_url", ""),
                    },
                    ensure_ascii=False,
                )
            )
            if status == "expired":
                self._qr_timer.stop()
            elif status == "success":
                self._qr_timer.stop()
                self._qr_unikey = None
                self.pm.save_credentials("netease", {"cookie": res.get("cookie", "")})
                self.refreshNetEasePlaylists()
                self.toastEmitted.emit(
                    "success", f"已登录网易云账号：{res.get('nickname') or '成功'}"
                )
        elif kind == "load_ne_pl":
            pl_name, tracks = result  # type: ignore[misc]
            self._active_playlist_type = "netease"
            self._active_playlist_id = str(payload)
            self._active_playlist_name = pl_name
            self._active_tracks = [t.to_song_dict() for t in tracks]
            self._hydrate_tracks_with_wiki_bpm(self._active_tracks)
            self._emit_playlists()
            self._emit_tracks()
        elif kind == "save_ne_pl":
            pl_name, tracks = result  # type: ignore[misc]
            target_name = str(payload or pl_name).strip() or pl_name
            try:
                local_pid = self.dm.create_playlist(target_name)
            except ValueError:
                local_pid = self._first_local_playlist_id()
            items = [t.to_song_dict() for t in tracks]
            cached = self.dm.get_cached_bpms([str(x["path"]) for x in items])
            for x in items:
                if str(x["path"]) in cached:
                    x["bpm"] = cached[str(x["path"])]
                    x["detected_bpm"] = cached[str(x["path"])]
                    x["status"] = STATUS_READY
            new_ids = self.dm.add_songs(local_pid, items)
            for sid in new_ids:
                s = self.dm.get_song(sid)
                if s is not None and s.get("bpm") is None:
                    self.analysis_queue.enqueue(
                        sid, str(s.get("source_id") or "local"), str(s["path"]), s.get("remote_id")
                    )
            self.selectLocalPlaylist(local_pid)
            self.toastEmitted.emit("success", f"已保存 {len(tracks)} 首曲目到本地歌单")
        elif kind == "search":
            source_id, kw = payload
            tracks: list[TrackItem] = list(result)  # type: ignore[arg-type]
            dicts = [t.to_song_dict() for t in tracks]
            cached = self.dm.get_cached_bpms([str(d["path"]) for d in dicts])
            for d in dicts:
                if str(d["path"]) in cached:
                    d["bpm"] = cached[str(d["path"])]
            self.searchResultsChanged.emit(
                json.dumps(
                    {
                        "source_id": source_id,
                        "keyword": kw,
                        "tracks": dicts,
                    },
                    ensure_ascii=False,
                )
            )
        elif kind == "discover":
            data: dict[str, Any] = dict(result)  # type: ignore[arg-type]
            songs = list(data.get("songs") or [])
            cached = self.dm.get_cached_bpms(
                [str(s.get("path") or "") for s in songs if s.get("path")]
            )
            for s in songs:
                uri = str(s.get("path") or "")
                if uri in cached:
                    s["bpm"] = cached[uri]
                    s["detected_bpm"] = cached[uri]
                    s["status"] = STATUS_READY
            data["songs"] = songs
            self.discoverChanged.emit(json.dumps(data, ensure_ascii=False))
        elif kind == "resolve_play":
            playback: PlaybackInfo = result  # type: ignore[assignment]
            track: dict[str, Any] = payload
            if not self._current_track or self._current_track.get("path") != track.get("path"):
                return
            proxy_url = self.proxy.register(playback)
            if playback.is_trial:
                self.toastEmitted.emit(
                    "info", "当前歌曲为 30 秒试听片段（未登录或无对应数字专辑/会员权限）"
                )
            self._start_player_url(proxy_url)

    def _on_net_failed(self, task_id: int, msg: str) -> None:
        meta = self._pending_tasks.pop(task_id, None)
        if meta is None:
            return
        self.toastEmitted.emit("error", msg)

    def _on_analysis_started(self, song_id: int) -> None:
        self.dm.update_song(song_id, status=STATUS_ANALYZING)
        if self._active_playlist_type == "local":
            self._reload_local_tracks(emit=True)

    def _on_analysis_finished(self, song_id: int, bpm: float) -> None:
        self._error_messages.pop(song_id, None)
        safe_bpm = round(max(40.0, min(250.0, float(bpm))), 1)
        self.dm.update_song(song_id, detected_bpm=safe_bpm, bpm=safe_bpm, status=STATUS_READY)
        s = self.dm.get_song(song_id)
        if s is not None and str(s.get("source_id") or "") == "netease":
            self.dm.set_cached_bpm(str(s["path"]), safe_bpm, source="wiki")
        if self._current_track and self._current_track.get("id") == song_id:
            self._current_track["bpm"] = safe_bpm
            self._apply_live_dsp()
        if self._active_playlist_type == "local":
            self._reload_local_tracks(emit=True)

    def _on_analysis_failed(self, song_id: int, msg: str) -> None:
        self._error_messages[song_id] = msg
        self.dm.update_song(song_id, status=STATUS_ERROR)
        if self._active_playlist_type == "local":
            self._reload_local_tracks(emit=True)

    def _on_pos_changed(self, pos: int) -> None:
        self._position_ms = int(pos)
        self._emit_state()

    def _on_dur_changed(self, dur: int) -> None:
        self._duration_ms = int(dur)
        self._emit_state()

    def _on_playback_state_changed(self, state: QMediaPlayer.PlaybackState) -> None:
        self._playing = state == QMediaPlayer.PlayingState
        self._emit_state()

    def _on_media_status_changed(self, status: QMediaPlayer.MediaStatus) -> None:
        if status in (
            QMediaPlayer.LoadedMedia,
            QMediaPlayer.BufferedMedia,
            QMediaPlayer.BufferingMedia,
        ):
            self._apply_pitch_comp(self._pitch_comp())
            self.player.setPlaybackRate(self._desired_rate)
        elif status == QMediaPlayer.EndOfMedia:
            if self._play_mode() == "single_loop":
                self.player.setPosition(0)
                self.player.play()
            elif self._play_mode() == "list_loop":
                self._play_adjacent(1)

    def _on_player_error(self, _err: QMediaPlayer.Error, msg: str) -> None:
        if msg:
            self.toastEmitted.emit("error", f"播放错误: {msg}")

    def shutdown(self) -> None:
        self._qr_timer.stop()
        self._tracks_flush_timer.stop()
        self.wiki_fetcher.stop()
        self.analysis_queue.stop()
        self.player.stop()
        self.player.setSource(QUrl())
        self.proxy.stop()
