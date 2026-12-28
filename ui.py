"""RunTempo v2 主界面模块：The Division 战术界面、实时保调变速播放器与多音源整合。"""

from __future__ import annotations

import os
import subprocess
from pathlib import Path
from typing import Any

import requests
from PySide6.QtCore import (
    QAbstractTableModel,
    QModelIndex,
    QSize,
    QSortFilterProxyModel,
    Qt,
    QTimer,
    QUrl,
    Signal,
)
from PySide6.QtGui import (
    QColor,
    QDragEnterEvent,
    QDropEvent,
    QKeyEvent,
    QPixmap,
)
from PySide6.QtMultimedia import QAudioOutput, QMediaPlayer
from PySide6.QtWidgets import (
    QAbstractItemView,
    QApplication,
    QButtonGroup,
    QCheckBox,
    QDialog,
    QDialogButtonBox,
    QFileDialog,
    QFormLayout,
    QFrame,
    QGridLayout,
    QHBoxLayout,
    QHeaderView,
    QInputDialog,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMainWindow,
    QMenu,
    QMessageBox,
    QPushButton,
    QSlider,
    QStackedWidget,
    QTableView,
    QTableWidget,
    QTableWidgetItem,
    QVBoxLayout,
    QWidget,
)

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
from ui_theme import (
    ALLIES_TEAL,
    BORDER,
    HEALING_GREEN,
    HOSTILE_RED,
    MUTED,
    SHD_ORANGE,
    TEXT,
    TEXT_2,
    asset_icon,
    enable_dark_title_bar,
    num_font,
)
from ui_widgets import (
    DivisionDropZoneFrame,
    SHDCadenceRingWidget,
    SectionTitleWidget,
)
from web_bridge import render_qr_qimage
from workers import AnalysisQueue, OnlineTaskRunner, WikiBpmBatchFetcher

COL_INDEX = 0
COL_TITLE = 1
COL_ARTIST = 2
COL_SOURCE = 3
COL_DURATION = 4
COL_BPM = 5
COL_RATE = 6
COL_STATUS = 7

HEADERS = ["#", "歌曲", "艺术家", "来源", "时长", "BPM", "实时倍率", "状态"]

SOURCE_BADGES = {
    "local": "LOCAL",
    "netease": "NETEASE",
}


def format_duration(seconds: float | None) -> str:
    if not seconds or seconds <= 0:
        return "--:--"
    total = int(round(seconds))
    mins, secs = divmod(total, 60)
    return f"{mins}:{secs:02d}"


def format_duration_ms(ms: int) -> str:
    if ms <= 0:
        return "0:00"
    total = int(round(ms / 1000.0))
    mins, secs = divmod(total, 60)
    return f"{mins}:{secs:02d}"


def format_rate_cell(mult: float, rate: float, sync_lock: bool) -> str:
    if not sync_lock:
        return "1.000"
    pct = audio_engine.stretch_percent(rate)
    if abs(pct) < 0.05:
        pct_str = "0.0%"
    elif pct > 0:
        pct_str = f"+{pct:.1f}%"
    else:
        pct_str = f"−{abs(pct):.1f}%"
    if mult == 2:
        return f"×2 {pct_str}"
    if mult == 0.5:
        return f"×½ {pct_str}"
    return f"×{rate:.3f} ({pct_str})"


class SongEditDialog(QDialog):
    """曲目信息编辑对话框（支持歌名、艺术家、BPM 修改）。"""

    def __init__(self, song: dict[str, Any], parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setWindowTitle("编辑曲目信息")
        self.setMinimumWidth(380)
        enable_dark_title_bar(self)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 18)
        layout.setSpacing(14)

        form = QFormLayout()
        form.setSpacing(10)

        self.title_edit = QLineEdit(str(song.get("title") or ""))
        self.artist_edit = QLineEdit(str(song.get("artist") or ""))
        bpm_val = song.get("bpm")
        self.bpm_edit = QLineEdit(f"{float(bpm_val):.1f}" if bpm_val is not None else "")
        self.bpm_edit.setPlaceholderText("40 ~ 250（留空不改）")

        form.addRow("歌曲名称", self.title_edit)
        form.addRow("艺术家", self.artist_edit)
        form.addRow("曲目 BPM", self.bpm_edit)
        layout.addLayout(form)

        buttons = QDialogButtonBox(QDialogButtonBox.Ok | QDialogButtonBox.Cancel)
        buttons.button(QDialogButtonBox.Ok).setText("保存")
        buttons.button(QDialogButtonBox.Ok).setObjectName("Primary")
        buttons.button(QDialogButtonBox.Cancel).setText("取消")
        buttons.accepted.connect(self.accept)
        buttons.rejected.connect(self.reject)
        layout.addWidget(buttons)

    def values(self) -> dict[str, Any]:
        res: dict[str, Any] = {
            "title": self.title_edit.text().strip(),
            "artist": self.artist_edit.text().strip() or "未知艺术家",
        }
        raw_bpm = self.bpm_edit.text().strip()
        if raw_bpm:
            res["bpm"] = float(raw_bpm)
        return res


class NetEaseQrLoginDialog(QDialog):
    """网易云音乐扫码登录弹窗，自动轮询登录状态并保存会话 Cookie。"""

    def __init__(
        self,
        pm: PluginManager,
        parent: QWidget | None = None,
    ) -> None:
        super().__init__(parent)
        self.pm = pm
        self.setWindowTitle("网易云音乐 // 扫码登录")
        self.setFixedSize(360, 420)
        enable_dark_title_bar(self)

        self._unikey: str | None = None
        self._pending: dict[int, str] = {}
        self.runner = OnlineTaskRunner(self)
        self.runner.taskFinished.connect(self._on_task_done)
        self.runner.taskFailed.connect(self._on_task_err)

        self._poll_timer = QTimer(self)
        self._poll_timer.setInterval(1500)
        self._poll_timer.timeout.connect(self._poll_once)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(24, 22, 24, 20)
        layout.setSpacing(12)

        title = QLabel("使用网易云音乐 App 扫码登录")
        title.setStyleSheet("font-size: 15px; font-weight: 700;")
        title.setAlignment(Qt.AlignCenter)
        layout.addWidget(title)

        hint = QLabel("登录后可直接加载您的全部个人歌单，并使用您的会员资格播放歌曲")
        hint.setObjectName("Hint")
        hint.setWordWrap(True)
        hint.setAlignment(Qt.AlignCenter)
        layout.addWidget(hint)

        self.qr_label = QLabel("正在获取二维码...")
        self.qr_label.setAlignment(Qt.AlignCenter)
        self.qr_label.setFixedSize(216, 216)
        self.qr_label.setStyleSheet(
            f"background: #FFFFFF; color: #111; border: 2px solid {BORDER}; border-radius: 2px;"
        )
        layout.addWidget(self.qr_label, 0, Qt.AlignCenter)

        self.status_label = QLabel("请稍候...")
        self.status_label.setAlignment(Qt.AlignCenter)
        self.status_label.setWordWrap(True)
        self.status_label.setStyleSheet(f"color: {ALLIES_TEAL};")
        layout.addWidget(self.status_label)

        btn_row = QHBoxLayout()
        self.refresh_btn = QPushButton("刷新二维码")
        self.refresh_btn.setObjectName("Ghost")
        self.refresh_btn.clicked.connect(self._begin_qr)
        close_btn = QPushButton("取消")
        close_btn.setObjectName("Ghost")
        close_btn.clicked.connect(self.reject)
        btn_row.addWidget(self.refresh_btn)
        btn_row.addWidget(close_btn)
        layout.addLayout(btn_row)

        self._begin_qr()

    def _begin_qr(self) -> None:
        self._poll_timer.stop()
        self._unikey = None
        self.status_label.setText("正在请求网易云登录二维码...")
        tid = self.runner.submit(lambda: self.pm.qr_login_begin("netease"))
        self._pending[tid] = "begin"

    def _poll_once(self) -> None:
        if not self._unikey:
            return
        key = self._unikey
        tid = self.runner.submit(lambda: self.pm.qr_login_poll("netease", key))
        self._pending[tid] = "poll"

    def _on_task_done(self, tid: int, result: object) -> None:
        kind = self._pending.pop(tid, None)
        if kind == "begin":
            data: dict[str, str] = result  # type: ignore[assignment]
            self._unikey = data["unikey"]
            img = render_qr_qimage(data["qr_url"], box_size=6)
            pm = QPixmap.fromImage(img).scaled(
                208, 208, Qt.KeepAspectRatio, Qt.FastTransformation
            )
            self.qr_label.setPixmap(pm)
            self.status_label.setText("等待网易云音乐 App 扫码...")
            self.status_label.setStyleSheet(f"color: {TEXT_2};")
            self._poll_timer.start()
        elif kind == "poll":
            res: dict[str, Any] = result  # type: ignore[assignment]
            st = res.get("status")
            self.status_label.setText(str(res.get("message") or ""))
            if st == "confirming":
                self.status_label.setStyleSheet(f"color: {SHD_ORANGE};")
            elif st == "expired":
                self._poll_timer.stop()
                self.status_label.setStyleSheet(f"color: {HOSTILE_RED};")
            elif st == "success":
                self._poll_timer.stop()
                self.pm.save_credentials("netease", {"cookie": str(res.get("cookie") or "")})
                self.accept()

    def _on_task_err(self, tid: int, msg: str) -> None:
        self._pending.pop(tid, None)
        self.status_label.setText(f"请求失败：{msg}")
        self.status_label.setStyleSheet(f"color: {HOSTILE_RED};")

    def closeEvent(self, event: Any) -> None:
        self._poll_timer.stop()
        super().closeEvent(event)

    def reject(self) -> None:
        self._poll_timer.stop()
        super().reject()


class SongTableModel(QAbstractTableModel):
    """歌单曲目模型：显示来源标识、实时变速倍率、同步状态与内联 BPM 编辑。"""

    editError = Signal(str)
    songEdited = Signal(int)

    def __init__(
        self,
        dm: DataManager,
        error_messages: dict[int, str],
        parent: QWidget | None = None,
    ) -> None:
        super().__init__(parent)
        self._dm = dm
        self._error_messages = error_messages
        self._songs: list[dict[str, Any]] = []
        self._target_bpm = 180
        self._max_stretch = 25
        self._smart_octave = True
        self._sync_lock = True
        self._playing_song_id: int | None = None
        self._playing_path: str | None = None

    def set_songs(self, songs: list[dict[str, Any]]) -> None:
        self.beginResetModel()
        self._songs = [dict(s) for s in songs]
        self.endResetModel()

    def songs(self) -> list[dict[str, Any]]:
        return self._songs

    def song_at(self, row: int) -> dict[str, Any] | None:
        if 0 <= row < len(self._songs):
            return self._songs[row]
        return None

    def find_row_by_id(self, song_id: int) -> int:
        for i, s in enumerate(self._songs):
            if s.get("id") is not None and int(s["id"]) == int(song_id):
                return i
        return -1

    def find_row_by_path(self, path: str) -> int:
        for i, s in enumerate(self._songs):
            if str(s.get("path") or "") == path:
                return i
        return -1

    def _is_playing_song(self, song: dict[str, Any]) -> bool:
        sid = song.get("id")
        if self._playing_song_id is not None and sid is not None and int(sid) == self._playing_song_id:
            return True
        if self._playing_path and str(song.get("path") or "") == self._playing_path:
            return True
        return False

    def set_playing_song_id(self, song_id: int | None, path: str | None = None) -> None:
        old_id, old_path = self._playing_song_id, self._playing_path
        self._playing_song_id = song_id
        self._playing_path = path
        rows_to_refresh: set[int] = set()
        for sid in (old_id, song_id):
            if sid is not None:
                r = self.find_row_by_id(sid)
                if r >= 0:
                    rows_to_refresh.add(r)
        for p in (old_path, path):
            if p:
                r = self.find_row_by_path(p)
                if r >= 0:
                    rows_to_refresh.add(r)
        for row in rows_to_refresh:
            self.dataChanged.emit(
                self.index(row, 0), self.index(row, COL_STATUS)
            )

    def refresh_song(self, song: dict[str, Any]) -> None:
        if song.get("id") is None:
            return
        row = self.find_row_by_id(int(song["id"]))
        if row < 0:
            return
        self._songs[row] = dict(song)
        self.dataChanged.emit(self.index(row, 0), self.index(row, COL_STATUS))

    def update_params(
        self,
        target_bpm: int,
        max_stretch: int,
        smart_octave: bool,
        sync_lock: bool,
    ) -> None:
        self._target_bpm = int(target_bpm)
        self._max_stretch = int(max_stretch)
        self._smart_octave = bool(smart_octave)
        self._sync_lock = bool(sync_lock)
        if self._songs:
            self.dataChanged.emit(
                self.index(0, COL_RATE),
                self.index(len(self._songs) - 1, COL_STATUS),
            )

    def rowCount(self, parent: QModelIndex = QModelIndex()) -> int:
        return 0 if parent.isValid() else len(self._songs)

    def columnCount(self, parent: QModelIndex = QModelIndex()) -> int:
        return 0 if parent.isValid() else len(HEADERS)

    def headerData(
        self, section: int, orientation: Qt.Orientation, role: int = Qt.DisplayRole
    ) -> Any:
        if orientation == Qt.Horizontal and role == Qt.DisplayRole:
            return HEADERS[section]
        if orientation == Qt.Horizontal and role == Qt.TextAlignmentRole:
            return int(Qt.AlignLeft | Qt.AlignVCenter)
        return None

    def flags(self, index: QModelIndex) -> Qt.ItemFlags:
        base = super().flags(index)
        if not index.isValid():
            return base
        if index.column() == COL_BPM:
            return base | Qt.ItemIsEditable
        return base

    def _derived_status(self, song: dict[str, Any]) -> tuple[str, str, str]:
        song_id = song.get("id")
        status = song.get("status") or STATUS_PENDING
        bpm = song.get("bpm")

        if self._is_playing_song(song):
            return "▪ 播放中", SHD_ORANGE, "当前正在实时播放"
        if status == STATUS_ANALYZING:
            return "▪ 检测中", ALLIES_TEAL, ""
        if status == STATUS_ERROR:
            msg = (
                self._error_messages.get(int(song_id), "音频检测失败，可双击 BPM 手动填写")
                if song_id is not None
                else "音频检测失败，可双击 BPM 手动填写"
            )
            label = "▪ 需手动BPM" if "手动" in msg or "TAP" in msg else "▪ 失败"
            return label, HOSTILE_RED, msg
        if bpm is None and song_id is None:
            return "▪ 云端待放", ALLIES_TEAL, "双击行直接实时播放；可保存到本地库自动测速"
        if status == STATUS_PENDING or bpm is None:
            return "▪ 待检测", MUTED, ""

        _, rate = audio_engine.plan_stretch(
            float(bpm), self._target_bpm, smart=self._smart_octave
        )
        if not audio_engine.within_limit(rate, self._max_stretch):
            pct = abs(audio_engine.stretch_percent(rate))
            return (
                "▪ 超出范围",
                HOSTILE_RED,
                f"需要变速 {pct:.1f}%，已超过当前上限 {self._max_stretch}%",
            )
        if not self._sync_lock:
            return "▪ 原速待命", TEXT_2, "步频同步已关闭，按 1.0x 原速播放"
        return "▪ 已同步", HEALING_GREEN, "已按目标步频准备实时变速播放"

    def data(self, index: QModelIndex, role: int = Qt.DisplayRole) -> Any:
        if not index.isValid():
            return None
        row = index.row()
        col = index.column()
        song = self._songs[row]
        bpm = song.get("bpm")
        src_id = str(song.get("source_id") or "local")

        if role == Qt.TextAlignmentRole:
            return int(Qt.AlignLeft | Qt.AlignVCenter)

        if role == Qt.DisplayRole:
            if col == COL_INDEX:
                return f"{row + 1:02d}"
            if col == COL_TITLE:
                return song.get("title") or ""
            if col == COL_ARTIST:
                return song.get("artist") or "未知艺术家"
            if col == COL_SOURCE:
                return SOURCE_BADGES.get(src_id, src_id.upper())
            if col == COL_DURATION:
                return format_duration(song.get("duration"))
            if col == COL_BPM:
                return f"{float(bpm):.0f}" if bpm is not None else "—"
            if col == COL_RATE:
                if bpm is None:
                    return "—"
                mult, rate = audio_engine.plan_stretch(
                    float(bpm), self._target_bpm, smart=self._smart_octave
                )
                return format_rate_cell(mult, rate, self._sync_lock)
            if col == COL_STATUS:
                text, _, _ = self._derived_status(song)
                return text

        if role == Qt.EditRole and col == COL_BPM:
            return f"{float(bpm):.0f}" if bpm is not None else ""

        if role == Qt.FontRole:
            if col == COL_BPM:
                return num_font(14)
            if col in (COL_INDEX, COL_SOURCE, COL_DURATION, COL_RATE):
                return num_font(12, weight=num_font(12).weight())

        if role == Qt.ForegroundRole:
            if col == COL_INDEX:
                return QColor(
                    SHD_ORANGE if self._is_playing_song(song) else MUTED
                )
            if col == COL_TITLE:
                return QColor(
                    SHD_ORANGE if self._is_playing_song(song) else TEXT
                )
            if col in (COL_ARTIST, COL_DURATION):
                return QColor(TEXT_2)
            if col == COL_SOURCE:
                return QColor(TEXT_2 if src_id == "local" else ALLIES_TEAL)
            if col == COL_BPM:
                return QColor(MUTED if bpm is None else TEXT)
            if col == COL_RATE:
                if bpm is None:
                    return QColor(MUTED)
                if not self._sync_lock:
                    return QColor(TEXT_2)
                _, rate = audio_engine.plan_stretch(
                    float(bpm), self._target_bpm, smart=self._smart_octave
                )
                pct = abs(audio_engine.stretch_percent(rate))
                if pct <= 10.0:
                    return QColor(HEALING_GREEN)
                if pct <= self._max_stretch + 1e-6:
                    return QColor(SHD_ORANGE)
                return QColor(HOSTILE_RED)
            if col == COL_STATUS:
                _, color_hex, _ = self._derived_status(song)
                return QColor(color_hex)

        if role == Qt.ToolTipRole:
            if col == COL_STATUS:
                _, _, tip = self._derived_status(song)
                return tip or None
            if col == COL_TITLE:
                return song.get("title")
            if col == COL_ARTIST:
                return song.get("artist")

        return None

    def setData(
        self, index: QModelIndex, value: Any, role: int = Qt.EditRole
    ) -> bool:
        if not index.isValid() or role != Qt.EditRole or index.column() != COL_BPM:
            return False
        row = index.row()
        song = self._songs[row]
        song_id = song.get("id")

        try:
            raw = str(value).strip()
            if not raw:
                raise ValueError("请输入 40 到 250 之间的 BPM 数值")
            bpm_val = float(raw)
            if not (40.0 <= bpm_val <= 250.0):
                raise ValueError("BPM 必须在 40 到 250 之间")
            rounded = round(bpm_val, 1)
            if song_id is not None:
                updates: dict[str, Any] = {"bpm": rounded}
                if song.get("status") in (STATUS_PENDING, STATUS_ERROR):
                    updates["status"] = STATUS_READY
                    song["status"] = STATUS_READY
                self._dm.update_song(int(song_id), **updates)
                self._error_messages.pop(int(song_id), None)
            else:
                song["status"] = STATUS_READY
            song["bpm"] = rounded
        except ValueError as exc:
            self.editError.emit(str(exc))
            return False

        self.dataChanged.emit(self.index(row, 0), self.index(row, COL_STATUS))
        self.songEdited.emit(int(song_id) if song_id is not None else -1)
        return True


class SongFilterProxyModel(QSortFilterProxyModel):
    """同时支持关键词（歌名/艺术家/专辑）与音源过滤的代理模型。"""

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self._keyword = ""
        self._source_filter = ""

    def set_keyword(self, keyword: str) -> None:
        self._keyword = (keyword or "").strip().lower()
        self.invalidateFilter()

    def set_source_filter(self, source_id: str) -> None:
        self._source_filter = (source_id or "").strip().lower()
        self.invalidateFilter()

    def filterAcceptsRow(self, source_row: int, source_parent: QModelIndex) -> bool:
        model: SongTableModel = self.sourceModel()  # type: ignore[assignment]
        song = model.song_at(source_row)
        if song is None:
            return False
        if self._source_filter and str(song.get("source_id") or "local").lower() != self._source_filter:
            return False
        if not self._keyword:
            return True
        haystack = " ".join(
            [
                str(song.get("title") or ""),
                str(song.get("artist") or ""),
                str(song.get("album") or ""),
            ]
        ).lower()
        return self._keyword in haystack


class TopBarWidget(QFrame):
    """顶部战术状态栏：MYSTECH OS 徽标、三视图导航标签、实时遥测状态。"""

    tabSelected = Signal(int)

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setObjectName("TopBar")
        self.setFixedHeight(44)

        layout = QHBoxLayout(self)
        layout.setContentsMargins(20, 0, 20, 0)
        layout.setSpacing(18)

        # Brand motif [▪—▪] + RUNTEMPO // SHD CADENCE OS
        brand_row = QHBoxLayout()
        brand_row.setSpacing(0)
        sq_w = QLabel()
        sq_w.setFixedSize(6, 6)
        sq_w.setStyleSheet(f"background: {TEXT};")
        line = QLabel()
        line.setFixedSize(10, 1)
        line.setStyleSheet(f"background: {MUTED};")
        sq_o = QLabel()
        sq_o.setFixedSize(6, 6)
        sq_o.setStyleSheet(f"background: {SHD_ORANGE};")

        wordmark = QLabel("  RUNTEMPO")
        wordmark.setFont(num_font(16, spacing=3.5))
        sub = QLabel("  // SHD CADENCE OS")
        sub.setFont(num_font(11, spacing=1.0))
        sub.setStyleSheet(f"color: {MUTED};")

        brand_row.addWidget(sq_w, 0, Qt.AlignVCenter)
        brand_row.addWidget(line, 0, Qt.AlignVCenter)
        brand_row.addWidget(sq_o, 0, Qt.AlignVCenter)
        brand_row.addWidget(wordmark, 0, Qt.AlignVCenter)
        brand_row.addWidget(sub, 0, Qt.AlignVCenter)
        layout.addLayout(brand_row)

        layout.addSpacing(12)

        # Navigation tabs
        self._tab_group = QButtonGroup(self)
        self._tab_group.setExclusive(True)
        self._tabs: list[QPushButton] = []
        for idx, text in enumerate(["01  我的歌单", "02  网易云搜歌"]):
            btn = QPushButton(text)
            btn.setObjectName("NavTab")
            btn.setCheckable(True)
            btn.setCursor(Qt.PointingHandCursor)
            btn.clicked.connect(lambda _c=False, i=idx: self.tabSelected.emit(i))
            self._tab_group.addButton(btn, idx)
            self._tabs.append(btn)
            layout.addWidget(btn)
        self._tabs[0].setChecked(True)

        layout.addStretch(1)

        # Right telemetry status
        self.pitch_badge = QLabel("▪ PITCH LOCK")
        self.pitch_badge.setFont(num_font(11, spacing=1.0))
        self.pitch_badge.setStyleSheet(f"color: {HEALING_GREEN};")

        self.netease_badge = QLabel("▪ NETEASE: 未登录")
        self.netease_badge.setFont(num_font(11, spacing=1.0))
        self.netease_badge.setStyleSheet(f"color: {MUTED};")

        layout.addWidget(self.pitch_badge)
        layout.addWidget(self.netease_badge)

    def set_current_tab(self, idx: int) -> None:
        if 0 <= idx < len(self._tabs):
            self._tabs[idx].setChecked(True)

    def update_telemetry(self, pitch_on: bool, netease_logged_in: bool = False) -> None:
        self.pitch_badge.setText("▪ PITCH LOCK" if pitch_on else "▪ PITCH FREE")
        self.pitch_badge.setStyleSheet(
            f"color: {HEALING_GREEN if pitch_on else MUTED};"
        )
        self.netease_badge.setText(
            "▪ NETEASE: 已登录" if netease_logged_in else "▪ NETEASE: 未登录"
        )
        self.netease_badge.setStyleSheet(
            f"color: {ALLIES_TEAL if netease_logged_in else MUTED};"
        )


class SidebarWidget(QFrame):
    """左侧栏：本地歌单 + 网易云登录与我的全部歌单。"""

    playlistSelected = Signal(int)
    cloudPlaylistSelected = Signal(str, str)
    createPlaylistRequested = Signal()
    renamePlaylistRequested = Signal(int)
    deletePlaylistRequested = Signal(int)
    neteaseLoginRequested = Signal()
    neteaseLogoutRequested = Signal()

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setObjectName("Sidebar")
        self.setFixedWidth(236)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(18, 16, 18, 14)
        layout.setSpacing(0)

        add_btn = QPushButton("+")
        add_btn.setObjectName("SmallIconBtn")
        add_btn.setFixedSize(24, 24)
        add_btn.setToolTip("新建本地歌单")
        add_btn.setCursor(Qt.PointingHandCursor)
        add_btn.clicked.connect(self.createPlaylistRequested.emit)

        layout.addWidget(SectionTitleWidget("PLAYLISTS // 本地歌单", right_widget=add_btn))
        layout.addSpacing(8)

        self.list_widget = QListWidget()
        self.list_widget.setObjectName("PlaylistList")
        self.list_widget.setMaximumHeight(165)
        self.list_widget.setContextMenuPolicy(Qt.CustomContextMenu)
        self.list_widget.itemSelectionChanged.connect(self._on_selection_changed)
        self.list_widget.itemDoubleClicked.connect(self._on_double_click)
        self.list_widget.customContextMenuRequested.connect(self._on_context_menu)
        layout.addWidget(self.list_widget)

        layout.addSpacing(14)

        self.ne_login_btn = QPushButton("扫码登录")
        self.ne_login_btn.setObjectName("RowPrimaryBtn")
        self.ne_login_btn.setCursor(Qt.PointingHandCursor)
        self.ne_login_btn.clicked.connect(self._on_ne_btn_clicked)
        self._ne_logged_in = False

        layout.addWidget(
            SectionTitleWidget("NETEASE // 网易云歌单", right_widget=self.ne_login_btn)
        )
        layout.addSpacing(6)

        self.ne_account_lbl = QLabel("未登录（仅匿名公开）")
        self.ne_account_lbl.setObjectName("Hint")
        layout.addWidget(self.ne_account_lbl)
        layout.addSpacing(6)

        self.cloud_list_widget = QListWidget()
        self.cloud_list_widget.setObjectName("PlaylistList")
        self.cloud_list_widget.itemClicked.connect(self._on_cloud_clicked)
        layout.addWidget(self.cloud_list_widget, 1)

        layout.addSpacing(10)
        hint = QLabel("拖拽本地音频文件到列表即可导入")
        hint.setObjectName("Hint")
        hint.setWordWrap(True)
        layout.addWidget(hint)

    def _on_ne_btn_clicked(self) -> None:
        if self._ne_logged_in:
            self.neteaseLogoutRequested.emit()
        else:
            self.neteaseLoginRequested.emit()

    def set_netease_account(
        self, account: dict[str, Any], playlists: list[dict[str, Any]]
    ) -> None:
        logged_in = bool(account.get("logged_in"))
        self._ne_logged_in = logged_in
        if logged_in:
            vip = int(account.get("vip_type") or 0)
            vip_tag = " · VIP" if vip > 0 else ""
            self.ne_account_lbl.setText(f"{account.get('nickname')}{vip_tag}")
            self.ne_account_lbl.setStyleSheet(f"color: {ALLIES_TEAL};")
            self.ne_login_btn.setText("退出")
            self.ne_login_btn.setObjectName("RowActionBtn")
        else:
            self.ne_account_lbl.setText("未登录（仅匿名公开）")
            self.ne_account_lbl.setStyleSheet(f"color: {MUTED};")
            self.ne_login_btn.setText("扫码登录")
            self.ne_login_btn.setObjectName("RowPrimaryBtn")
        self.ne_login_btn.style().unpolish(self.ne_login_btn)
        self.ne_login_btn.style().polish(self.ne_login_btn)

        self.cloud_list_widget.blockSignals(True)
        self.cloud_list_widget.clear()
        for pl in playlists:
            item = QListWidgetItem(f"{pl['name']}  ·  {pl.get('track_count', 0)}")
            item.setData(Qt.UserRole, str(pl["id"]))
            item.setData(Qt.UserRole + 1, str(pl["name"]))
            item.setToolTip(f"{pl['name']}（{pl.get('track_count', 0)} 首）")
            self.cloud_list_widget.addItem(item)
        self.cloud_list_widget.blockSignals(False)

    def clear_cloud_selection(self) -> None:
        self.cloud_list_widget.blockSignals(True)
        self.cloud_list_widget.clearSelection()
        self.cloud_list_widget.blockSignals(False)

    def clear_local_selection(self) -> None:
        self.list_widget.blockSignals(True)
        self.list_widget.clearSelection()
        self.list_widget.blockSignals(False)

    def _on_cloud_clicked(self, item: QListWidgetItem) -> None:
        pid = item.data(Qt.UserRole)
        name = item.data(Qt.UserRole + 1)
        if pid is not None:
            self.clear_local_selection()
            self.cloudPlaylistSelected.emit(str(pid), str(name or ""))

    def set_playlists(
        self, playlists: list[dict[str, Any]], selected_id: int | None
    ) -> None:
        self.list_widget.blockSignals(True)
        self.list_widget.clear()
        selected_row = 0
        for idx, pl in enumerate(playlists):
            pid = int(pl["id"])
            name = str(pl["name"])
            cnt = int(pl.get("song_count", 0))
            item = QListWidgetItem(f"{name}  ·  {cnt}")
            item.setData(Qt.UserRole, pid)
            item.setData(Qt.UserRole + 1, name)
            item.setToolTip(f"{name}（{cnt} 首）")
            self.list_widget.addItem(item)
            if selected_id is not None and pid == int(selected_id):
                selected_row = idx
        if self.list_widget.count() > 0:
            self.list_widget.setCurrentRow(selected_row)
        self.list_widget.blockSignals(False)

    def _on_selection_changed(self) -> None:
        item = self.list_widget.currentItem()
        if item is not None:
            pid = item.data(Qt.UserRole)
            if pid is not None:
                self.playlistSelected.emit(int(pid))

    def _on_double_click(self, item: QListWidgetItem) -> None:
        pid = item.data(Qt.UserRole)
        if pid is not None:
            self.renamePlaylistRequested.emit(int(pid))

    def _on_context_menu(self, pos: Any) -> None:
        item = self.list_widget.itemAt(pos)
        if item is None:
            return
        pid = int(item.data(Qt.UserRole))
        menu = QMenu(self)
        rename_act = menu.addAction("重命名")
        delete_act = menu.addAction("删除歌单")
        action = menu.exec(self.list_widget.mapToGlobal(pos))
        if action == rename_act:
            self.renamePlaylistRequested.emit(pid)
        elif action == delete_act:
            self.deletePlaylistRequested.emit(pid)


class ControlPanelWidget(QFrame):
    """右侧战术步频与实时变速控制面板。"""

    targetBpmChanged = Signal(int)
    addPresetRequested = Signal(int)
    deletePresetRequested = Signal(int)
    syncLockChanged = Signal(bool)
    pitchCompChanged = Signal(bool)
    smartOctaveChanged = Signal(bool)
    maxStretchChanged = Signal(int)
    clampOverLimitChanged = Signal(bool)
    manualOffsetChanged = Signal(float)

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setObjectName("ControlPanel")
        self.setFixedWidth(310)
        self._presets: list[int] = []
        self._preset_buttons: list[QPushButton] = []
        self._manual_offset_pct = 0.0

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 16, 20, 14)
        layout.setSpacing(0)

        layout.addWidget(SectionTitleWidget("CADENCE // 目标步频"))
        layout.addSpacing(8)

        self.cadence_ring = SHDCadenceRingWidget()
        self.cadence_ring.targetBpmChanged.connect(self._on_ring_bpm_changed)
        layout.addWidget(self.cadence_ring)

        # Clean stepper row (-5 / -1 / +1 / +5)
        step_row = QHBoxLayout()
        step_row.setSpacing(6)
        for label, delta in [("−5", -5), ("−1", -1), ("+1", 1), ("+5", 5)]:
            btn = QPushButton(label)
            btn.setObjectName("StepBtn")
            btn.setCursor(Qt.PointingHandCursor)
            btn.clicked.connect(lambda _c=False, d=delta: self.step_bpm(d))
            step_row.addWidget(btn, 1)
        layout.addLayout(step_row)

        layout.addSpacing(12)

        self.preset_grid = QGridLayout()
        self.preset_grid.setSpacing(6)
        layout.addLayout(self.preset_grid)

        layout.addSpacing(14)
        layout.addWidget(SectionTitleWidget("REALTIME DSP // 实时变速引擎"))
        layout.addSpacing(12)

        self.sync_check = QCheckBox("步频自动锁定 (Sync Lock)")
        self.sync_check.toggled.connect(self.syncLockChanged.emit)
        layout.addWidget(self.sync_check)
        layout.addSpacing(8)

        self.pitch_check = QCheckBox("保调补偿 (Pitch Lock · 不变调)")
        self.pitch_check.toggled.connect(self.pitchCompChanged.emit)
        layout.addWidget(self.pitch_check)
        layout.addSpacing(8)

        self.smart_check = QCheckBox("智能半拍 / 倍拍匹配 (90 → 180)")
        self.smart_check.toggled.connect(self.smartOctaveChanged.emit)
        layout.addWidget(self.smart_check)
        layout.addSpacing(12)

        stretch_row = QHBoxLayout()
        stretch_lbl = QLabel("最大变速幅度")
        self.stretch_val_lbl = QLabel("25%")
        self.stretch_val_lbl.setFont(num_font(13))
        self.stretch_val_lbl.setStyleSheet(f"color: {SHD_ORANGE};")
        stretch_row.addWidget(stretch_lbl)
        stretch_row.addStretch(1)
        stretch_row.addWidget(self.stretch_val_lbl)
        layout.addLayout(stretch_row)
        layout.addSpacing(6)

        self.stretch_slider = QSlider(Qt.Horizontal)
        self.stretch_slider.setRange(10, 40)
        self.stretch_slider.valueChanged.connect(self._on_stretch_changed)
        layout.addWidget(self.stretch_slider)
        layout.addSpacing(10)

        self.clamp_check = QCheckBox("超限时钳制在上限继续播放")
        self.clamp_check.toggled.connect(self.clampOverLimitChanged.emit)
        layout.addWidget(self.clamp_check)

        layout.addSpacing(14)
        layout.addWidget(SectionTitleWidget("MANUAL NUDGE // 实时微调"))
        layout.addSpacing(10)

        rate_row = QHBoxLayout()
        rate_lbl = QLabel("微调偏移 / 实时倍率")
        self.nudge_rate_lbl = QLabel("0%  ·  ×1.000")
        self.nudge_rate_lbl.setFont(num_font(12))
        self.nudge_rate_lbl.setStyleSheet(f"color: {TEXT_2};")
        rate_row.addWidget(rate_lbl)
        rate_row.addStretch(1)
        rate_row.addWidget(self.nudge_rate_lbl)
        layout.addLayout(rate_row)
        layout.addSpacing(8)

        nudge_row = QHBoxLayout()
        nudge_row.setSpacing(6)
        btn_dec = QPushButton("−5% (X)")
        btn_dec.setObjectName("StepBtn")
        btn_dec.setCursor(Qt.PointingHandCursor)
        btn_dec.clicked.connect(lambda: self.nudge_offset(-5.0))

        btn_reset = QPushButton("重置 (Z)")
        btn_reset.setObjectName("StepBtn")
        btn_reset.setCursor(Qt.PointingHandCursor)
        btn_reset.clicked.connect(self.reset_offset)

        btn_inc = QPushButton("+5% (C)")
        btn_inc.setObjectName("StepBtn")
        btn_inc.setCursor(Qt.PointingHandCursor)
        btn_inc.clicked.connect(lambda: self.nudge_offset(5.0))

        nudge_row.addWidget(btn_dec, 1)
        nudge_row.addWidget(btn_reset, 1)
        nudge_row.addWidget(btn_inc, 1)
        layout.addLayout(nudge_row)

        layout.addSpacing(8)
        layout.addStretch(1)
        self.summary_label = QLabel("0 首已同步")
        self.summary_label.setObjectName("Hint")
        self.summary_label.setWordWrap(True)
        layout.addWidget(self.summary_label)

    def step_bpm(self, delta: int) -> None:
        self.cadence_ring.bpm_spin.setValue(self.cadence_ring.target_bpm() + delta)

    def nudge_offset(self, delta_pct: float) -> None:
        self._manual_offset_pct = max(-30.0, min(30.0, self._manual_offset_pct + delta_pct))
        self.manualOffsetChanged.emit(self._manual_offset_pct)

    def reset_offset(self) -> None:
        self._manual_offset_pct = 0.0
        self.manualOffsetChanged.emit(0.0)

    def manual_offset_pct(self) -> float:
        return self._manual_offset_pct

    def _on_ring_bpm_changed(self, value: int) -> None:
        self._sync_preset_checks(value)
        self.targetBpmChanged.emit(value)

    def _on_stretch_changed(self, value: int) -> None:
        self.stretch_val_lbl.setText(f"{value}%")
        self.maxStretchChanged.emit(value)

    def set_values(
        self,
        target_bpm: int,
        max_stretch: int,
        smart_octave: bool,
        sync_lock: bool,
        pitch_comp: bool,
        clamp_over_limit: bool,
        presets: list[int],
    ) -> None:
        self.cadence_ring.set_target_bpm(target_bpm)

        for widget, val in (
            (self.sync_check, sync_lock),
            (self.pitch_check, pitch_comp),
            (self.smart_check, smart_octave),
            (self.clamp_check, clamp_over_limit),
        ):
            widget.blockSignals(True)
            widget.setChecked(val)
            widget.blockSignals(False)

        self.stretch_slider.blockSignals(True)
        self.stretch_slider.setValue(max_stretch)
        self.stretch_slider.blockSignals(False)
        self.stretch_val_lbl.setText(f"{max_stretch}%")
        self.set_presets(presets)

    def set_presets(self, presets: list[int]) -> None:
        self._presets = list(presets)
        while self.preset_grid.count():
            item = self.preset_grid.takeAt(0)
            w = item.widget()
            if w is not None:
                w.deleteLater()
        self._preset_buttons.clear()

        current = self.cadence_ring.target_bpm()
        items: list[tuple[str, int | None]] = [(str(p), p) for p in self._presets]
        items.append(("+", None))

        for i, (text, bpm_val) in enumerate(items):
            btn = QPushButton(text)
            btn.setObjectName("PresetChip")
            btn.setFont(num_font(12))
            btn.setCursor(Qt.PointingHandCursor)
            if bpm_val is not None:
                btn.setCheckable(True)
                btn.setChecked(bpm_val == current)
                btn.clicked.connect(
                    lambda _c=False, b=bpm_val: self.cadence_ring.bpm_spin.setValue(b)
                )
                btn.setContextMenuPolicy(Qt.CustomContextMenu)
                btn.customContextMenuRequested.connect(
                    lambda pos, b=bpm_val, w=btn: self._show_preset_menu(w, pos, b)
                )
                self._preset_buttons.append(btn)
            else:
                btn.setToolTip("将当前步频存为预设")
                btn.clicked.connect(
                    lambda: self.addPresetRequested.emit(self.cadence_ring.target_bpm())
                )
            self.preset_grid.addWidget(btn, i // 3, i % 3)

    def _sync_preset_checks(self, target_bpm: int) -> None:
        for btn in self._preset_buttons:
            btn.setChecked(btn.text() == str(target_bpm))

    def _show_preset_menu(self, widget: QPushButton, pos: Any, bpm: int) -> None:
        menu = QMenu(self)
        del_act = menu.addAction(f"删除预设 {bpm}")
        if menu.exec(widget.mapToGlobal(pos)) == del_act:
            self.deletePresetRequested.emit(bpm)

    def update_live_rate_display(
        self, rate: float, sync_lock: bool, over_limit: bool, has_song: bool
    ) -> None:
        self.cadence_ring.set_rate_status(rate, sync_lock, over_limit, has_song)
        off_str = (
            f"+{self._manual_offset_pct:.0f}%"
            if self._manual_offset_pct > 0
            else f"{self._manual_offset_pct:.0f}%"
        )
        color = SHD_ORANGE if abs(self._manual_offset_pct) > 0.1 else TEXT_2
        self.nudge_rate_lbl.setText(f"{off_str}  ·  ×{rate:.3f}")
        self.nudge_rate_lbl.setStyleSheet(f"color: {color};")

    def set_summary(self, synced: int, out_of_range: int, pending: int) -> None:
        parts = [f"{synced} 首可同步"]
        if out_of_range > 0:
            parts.append(f"{out_of_range} 首超出范围")
        if pending > 0:
            parts.append(f"{pending} 首待检测")
        self.summary_label.setText(" · ".join(parts))


class PlayerBarWidget(QFrame):
    """底部实时保调变速传输控制栏：封面、曲目遥测、上一曲/播放/下一曲、循环模式、音量。"""

    prevRequested = Signal()
    nextRequested = Signal()
    playModeChanged = Signal(str)
    volumeChanged = Signal(int)
    trackEnded = Signal()
    playbackError = Signal(str)

    PLAY_MODES = ["list_loop", "single_loop", "sequential"]
    PLAY_MODE_LABELS = {
        "list_loop": ("loop_all.svg", "列表循环"),
        "single_loop": ("loop_one.svg", "单曲循环"),
        "sequential": ("seq.svg", "顺序播放"),
    }

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setObjectName("PlayerBar")
        self.setFixedHeight(78)

        self._song: dict[str, Any] | None = None
        self._slider_dragging = False
        self._desired_rate = 1.0
        self._desired_pitch_comp = True
        self._play_mode = "list_loop"
        self._muted = False
        self._last_volume = 85

        self.audio_output = QAudioOutput(self)
        self.audio_output.setVolume(0.85)
        self.player = QMediaPlayer(self)
        self.player.setAudioOutput(self.audio_output)
        self.player.setPitchCompensation(True)

        self.player.positionChanged.connect(self._on_position_changed)
        self.player.durationChanged.connect(self._on_duration_changed)
        self.player.playbackStateChanged.connect(self._on_state_changed)
        self.player.mediaStatusChanged.connect(self._on_media_status_changed)
        self.player.errorOccurred.connect(self._on_error)

        layout = QHBoxLayout(self)
        layout.setContentsMargins(20, 0, 20, 0)
        layout.setSpacing(14)

        # Cover thumb + song info
        self.cover_lbl = QLabel()
        self.cover_lbl.setObjectName("CoverThumb")
        self.cover_lbl.setFixedSize(46, 46)
        self.cover_lbl.setAlignment(Qt.AlignCenter)
        self._set_default_cover()
        layout.addWidget(self.cover_lbl)

        info_box = QVBoxLayout()
        info_box.setContentsMargins(0, 4, 0, 4)
        info_box.setSpacing(1)
        self.title_lbl = QLabel("未选择曲目")
        self.title_lbl.setFixedWidth(210)
        self.title_lbl.setStyleSheet("font-size: 13px; font-weight: 600;")
        self.artist_lbl = QLabel("双击曲目行即可实时变速播放")
        self.artist_lbl.setObjectName("Hint")
        self.artist_lbl.setFixedWidth(210)
        self.telemetry_lbl = QLabel("STANDBY")
        self.telemetry_lbl.setFont(num_font(11))
        self.telemetry_lbl.setStyleSheet(f"color: {MUTED};")
        self.telemetry_lbl.setFixedWidth(210)
        info_box.addStretch(1)
        info_box.addWidget(self.title_lbl)
        info_box.addWidget(self.artist_lbl)
        info_box.addWidget(self.telemetry_lbl)
        info_box.addStretch(1)
        layout.addLayout(info_box)

        # Transport controls + seek
        self.prev_btn = QPushButton()
        self.prev_btn.setObjectName("TransportIconBtn")
        self.prev_btn.setIcon(asset_icon("prev.svg"))
        self.prev_btn.setIconSize(QSize(14, 14))
        self.prev_btn.setToolTip("上一首")
        self.prev_btn.setCursor(Qt.PointingHandCursor)
        self.prev_btn.clicked.connect(self.prevRequested.emit)

        self.play_btn = QPushButton()
        self.play_btn.setObjectName("PlayButton")
        self.play_btn.setIcon(asset_icon("play.svg"))
        self.play_btn.setIconSize(QSize(16, 16))
        self.play_btn.setEnabled(False)
        self.play_btn.setCursor(Qt.PointingHandCursor)
        self.play_btn.clicked.connect(self.toggle_play)

        self.next_btn = QPushButton()
        self.next_btn.setObjectName("TransportIconBtn")
        self.next_btn.setIcon(asset_icon("next.svg"))
        self.next_btn.setIconSize(QSize(14, 14))
        self.next_btn.setToolTip("下一首")
        self.next_btn.setCursor(Qt.PointingHandCursor)
        self.next_btn.clicked.connect(self.nextRequested.emit)

        self.mode_btn = QPushButton()
        self.mode_btn.setObjectName("TransportIconBtn")
        self.mode_btn.setIconSize(QSize(15, 15))
        self.mode_btn.setCursor(Qt.PointingHandCursor)
        self.mode_btn.clicked.connect(self._cycle_play_mode)
        self.set_play_mode("list_loop")

        layout.addWidget(self.prev_btn)
        layout.addWidget(self.play_btn)
        layout.addWidget(self.next_btn)
        layout.addWidget(self.mode_btn)

        # Progress bar
        self.pos_lbl = QLabel("0:00")
        self.pos_lbl.setFont(num_font(12))
        self.pos_lbl.setStyleSheet(f"color: {TEXT_2};")
        self.pos_lbl.setFixedWidth(36)

        self.seek_slider = QSlider(Qt.Horizontal)
        self.seek_slider.setRange(0, 0)
        self.seek_slider.setEnabled(False)
        self.seek_slider.sliderPressed.connect(self._on_slider_pressed)
        self.seek_slider.sliderReleased.connect(self._on_slider_released)
        self.seek_slider.sliderMoved.connect(
            lambda ms: self.pos_lbl.setText(format_duration_ms(ms))
        )

        self.dur_lbl = QLabel("0:00")
        self.dur_lbl.setFont(num_font(12))
        self.dur_lbl.setStyleSheet(f"color: {MUTED};")
        self.dur_lbl.setFixedWidth(36)

        layout.addWidget(self.pos_lbl)
        layout.addWidget(self.seek_slider, 1)
        layout.addWidget(self.dur_lbl)

        # Live rate badge + Volume
        self.rate_chip = QLabel("×1.000")
        self.rate_chip.setFont(num_font(13))
        self.rate_chip.setAlignment(Qt.AlignCenter)
        self.rate_chip.setFixedSize(64, 28)
        self.rate_chip.setStyleSheet(
            f"background: {BORDER}; color: {TEXT}; border-radius: 2px;"
        )
        layout.addWidget(self.rate_chip)

        self.mute_btn = QPushButton()
        self.mute_btn.setObjectName("TransportIconBtn")
        self.mute_btn.setIcon(asset_icon("volume.svg"))
        self.mute_btn.setIconSize(QSize(15, 15))
        self.mute_btn.setCursor(Qt.PointingHandCursor)
        self.mute_btn.clicked.connect(self._toggle_mute)
        layout.addWidget(self.mute_btn)

        self.vol_slider = QSlider(Qt.Horizontal)
        self.vol_slider.setRange(0, 100)
        self.vol_slider.setValue(85)
        self.vol_slider.setFixedWidth(84)
        self.vol_slider.valueChanged.connect(self._on_volume_changed)
        layout.addWidget(self.vol_slider)

    def _set_default_cover(self) -> None:
        self.cover_lbl.setPixmap(asset_icon("plug.svg").pixmap(20, 20))

    def set_cover_pixmap(self, pixmap: QPixmap | None) -> None:
        if pixmap is None or pixmap.isNull():
            self._set_default_cover()
            return
        scaled = pixmap.scaled(
            44, 44, Qt.KeepAspectRatioByExpanding, Qt.SmoothTransformation
        )
        self.cover_lbl.setPixmap(scaled)

    def set_play_mode(self, mode: str) -> None:
        if mode not in self.PLAY_MODES:
            mode = "list_loop"
        self._play_mode = mode
        icon_name, tip = self.PLAY_MODE_LABELS[mode]
        self.mode_btn.setIcon(asset_icon(icon_name))
        self.mode_btn.setToolTip(f"播放模式：{tip}（点击切换）")

    def play_mode(self) -> str:
        return self._play_mode

    def _cycle_play_mode(self) -> None:
        idx = (self.PLAY_MODES.index(self._play_mode) + 1) % len(self.PLAY_MODES)
        new_mode = self.PLAY_MODES[idx]
        self.set_play_mode(new_mode)
        self.playModeChanged.emit(new_mode)

    def set_volume(self, vol: int) -> None:
        vol = max(0, min(100, int(vol)))
        self.vol_slider.blockSignals(True)
        self.vol_slider.setValue(vol)
        self.vol_slider.blockSignals(False)
        self.audio_output.setVolume(vol / 100.0)
        self._muted = vol == 0
        self.mute_btn.setIcon(asset_icon("mute.svg" if self._muted else "volume.svg"))

    def _on_volume_changed(self, vol: int) -> None:
        if vol > 0:
            self._last_volume = vol
        self._muted = vol == 0
        self.audio_output.setVolume(vol / 100.0)
        self.mute_btn.setIcon(asset_icon("mute.svg" if self._muted else "volume.svg"))
        self.volumeChanged.emit(vol)

    def _toggle_mute(self) -> None:
        if self._muted:
            self.vol_slider.setValue(self._last_volume or 85)
        else:
            self._last_volume = self.vol_slider.value() or 85
            self.vol_slider.setValue(0)

    def apply_realtime_dsp(
        self,
        rate: float,
        pitch_comp: bool,
        target_bpm: int,
        song: dict[str, Any] | None = None,
    ) -> None:
        self._desired_rate = float(rate)
        self._desired_pitch_comp = bool(pitch_comp)
        if song is not None:
            self._song = dict(song)

        self.player.setPitchCompensation(self._desired_pitch_comp)
        self.player.setPlaybackRate(self._desired_rate)

        self.rate_chip.setText(f"×{self._desired_rate:.3f}")
        if abs(self._desired_rate - 1.0) >= 0.002:
            self.rate_chip.setStyleSheet(
                f"background: rgba(255, 127, 0, 0.16); border: 1px solid {SHD_ORANGE}; "
                f"color: {SHD_ORANGE}; border-radius: 2px;"
            )
        else:
            self.rate_chip.setStyleSheet(
                f"background: {BORDER}; border: 1px solid {BORDER}; "
                f"color: {TEXT_2}; border-radius: 2px;"
            )

        self._update_telemetry(target_bpm)

    def _update_telemetry(self, target_bpm: int) -> None:
        if self._song is None:
            self.telemetry_lbl.setText("STANDBY")
            self.telemetry_lbl.setStyleSheet(f"color: {MUTED};")
            return
        src_id = str(self._song.get("source_id") or "local")
        badge = SOURCE_BADGES.get(src_id, src_id.upper())
        bpm = self._song.get("bpm")
        bpm_part = f"{float(bpm):.0f} → {target_bpm} BPM" if bpm else "未测速"
        self.telemetry_lbl.setText(f"{badge} · {bpm_part} · ×{self._desired_rate:.3f}")
        self.telemetry_lbl.setStyleSheet(
            f"color: {ALLIES_TEAL if src_id != 'local' else SHD_ORANGE};"
        )

    def load_media(
        self,
        song: dict[str, Any],
        media_url: str,
        rate: float,
        pitch_comp: bool,
        target_bpm: int,
        auto_play: bool = True,
    ) -> None:
        self._song = dict(song)
        self._update_labels()
        self.apply_realtime_dsp(rate, pitch_comp, target_bpm, song=song)

        self.play_btn.setEnabled(True)
        self.seek_slider.setEnabled(True)
        qurl = (
            QUrl(media_url)
            if media_url.startswith(("http://", "https://"))
            else QUrl.fromLocalFile(media_url)
        )
        self.player.setSource(qurl)
        self.player.setPitchCompensation(self._desired_pitch_comp)
        self.player.setPlaybackRate(self._desired_rate)
        if auto_play:
            self.player.play()

    def set_loading_song(self, song: dict[str, Any], target_bpm: int) -> None:
        self._song = dict(song)
        self._update_labels()
        self.telemetry_lbl.setText("正在解析流媒体音频地址...")
        self.telemetry_lbl.setStyleSheet(f"color: {ALLIES_TEAL};")
        self._set_default_cover()

    def current_song(self) -> dict[str, Any] | None:
        return self._song

    def current_song_id(self) -> int | None:
        return int(self._song["id"]) if self._song and "id" in self._song else None

    def _update_labels(self) -> None:
        if self._song is None:
            return
        title = str(self._song.get("title") or "未知曲目")
        artist = str(self._song.get("artist") or "未知艺术家")
        fm = self.title_lbl.fontMetrics()
        self.title_lbl.setText(fm.elidedText(title, Qt.ElideRight, 210))
        self.title_lbl.setToolTip(title)
        fm_a = self.artist_lbl.fontMetrics()
        self.artist_lbl.setText(fm_a.elidedText(artist, Qt.ElideRight, 210))

    def toggle_play(self) -> None:
        if not self.play_btn.isEnabled():
            return
        if self.player.playbackState() == QMediaPlayer.PlayingState:
            self.player.pause()
        else:
            self.player.play()

    def stop(self) -> None:
        self.player.stop()
        self.player.setSource(QUrl())

    def _on_position_changed(self, pos: int) -> None:
        if not self._slider_dragging:
            self.seek_slider.setValue(pos)
            self.pos_lbl.setText(format_duration_ms(pos))

    def _on_duration_changed(self, dur: int) -> None:
        self.seek_slider.setRange(0, max(0, dur))
        self.dur_lbl.setText(format_duration_ms(dur))

    def _on_state_changed(self, state: QMediaPlayer.PlaybackState) -> None:
        icon = "pause.svg" if state == QMediaPlayer.PlayingState else "play.svg"
        self.play_btn.setIcon(asset_icon(icon))

    def _on_media_status_changed(self, status: QMediaPlayer.MediaStatus) -> None:
        if status in (
            QMediaPlayer.LoadedMedia,
            QMediaPlayer.BufferedMedia,
            QMediaPlayer.BufferingMedia,
        ):
            self.player.setPitchCompensation(self._desired_pitch_comp)
            self.player.setPlaybackRate(self._desired_rate)
        elif status == QMediaPlayer.EndOfMedia:
            if self._play_mode == "single_loop":
                self.player.setPosition(0)
                self.player.play()
            else:
                self.trackEnded.emit()

    def _on_error(self, _err: QMediaPlayer.Error, msg: str) -> None:
        if msg:
            self.playbackError.emit(msg)

    def _on_slider_pressed(self) -> None:
        self._slider_dragging = True

    def _on_slider_released(self) -> None:
        self._slider_dragging = False
        self.player.setPosition(self.seek_slider.value())


class MainWindow(QMainWindow):
    """RunTempo v2 主窗口：三栏战术布局 + 多音源流媒体 + 实时保调变速引擎。"""

    def __init__(
        self,
        data_manager: DataManager,
        plugin_manager: PluginManager | None = None,
        stream_proxy: LocalStreamProxy | None = None,
        auto_fetch_featured: bool = True,
        parent: QWidget | None = None,
    ) -> None:
        super().__init__(parent)
        self.dm = data_manager
        base_dir = Path(__file__).resolve().parent
        self.pm = plugin_manager or PluginManager(self.dm, base_dir / "plugins")
        self.proxy = stream_proxy or LocalStreamProxy()
        self._auto_fetch_featured = auto_fetch_featured

        self._error_messages: dict[int, str] = {}
        self._current_playlist_id: int | None = None
        self._viewing_cloud_playlist: tuple[str, str] | None = None
        self._current_online_tracks: list[TrackItem] = []
        self._online_featured_loaded = False
        self._pending_tasks: dict[int, tuple[str, Any]] = {}
        self._active_stream_track: dict[str, Any] | None = None
        self._netease_logged_in = False

        self.setWindowTitle("RunTempo // SHD CADENCE OS")
        self.resize(1320, 820)
        self.setMinimumSize(1140, 700)
        self.setAcceptDrops(True)
        enable_dark_title_bar(self)

        # Root container
        root = QWidget()
        root_layout = QVBoxLayout(root)
        root_layout.setContentsMargins(0, 0, 0, 0)
        root_layout.setSpacing(0)

        self.top_bar = TopBarWidget()
        self.top_bar.tabSelected.connect(self._switch_main_view)
        root_layout.addWidget(self.top_bar)

        body = QHBoxLayout()
        body.setContentsMargins(0, 0, 0, 0)
        body.setSpacing(0)

        self.sidebar = SidebarWidget()
        body.addWidget(self.sidebar)

        # Center 2-view stack
        self.center_stack = QStackedWidget()
        self.center_stack.addWidget(self._build_playlist_view())
        self.center_stack.addWidget(self._build_streaming_view())
        body.addWidget(self.center_stack, 1)

        self.control_panel = ControlPanelWidget()
        body.addWidget(self.control_panel)

        root_layout.addLayout(body, 1)

        self.player_bar = PlayerBarWidget()
        root_layout.addWidget(self.player_bar)
        self.setCentralWidget(root)

        # Background workers
        cache_dir = base_dir / "data" / "stream_cache"
        self.analysis_queue = AnalysisQueue(self.pm, self.proxy, cache_dir, self)
        self.analysis_queue.started.connect(self._on_analysis_started)
        self.analysis_queue.analyzed.connect(self._on_analysis_finished)
        self.analysis_queue.failed.connect(self._on_analysis_failed)
        self.analysis_queue.idle.connect(self._refresh_summary_and_meta)

        self.wiki_fetcher = WikiBpmBatchFetcher(self.pm, max_workers=4, parent=self)
        self.wiki_fetcher.bpmResolved.connect(self._on_wiki_bpm_resolved)
        self.wiki_fetcher.bpmMissing.connect(self._on_wiki_bpm_missing)

        self._wiki_refresh_timer = QTimer(self)
        self._wiki_refresh_timer.setSingleShot(True)
        self._wiki_refresh_timer.setInterval(200)
        self._wiki_refresh_timer.timeout.connect(self._refresh_summary_and_meta)

        self.net_runner = OnlineTaskRunner(self)
        self.net_runner.taskFinished.connect(self._on_net_task_finished)
        self.net_runner.taskFailed.connect(self._on_net_task_failed)

        # Wire signals
        self.sidebar.playlistSelected.connect(self._select_playlist)
        self.sidebar.cloudPlaylistSelected.connect(self._load_cloud_playlist)
        self.sidebar.createPlaylistRequested.connect(self._create_playlist)
        self.sidebar.renamePlaylistRequested.connect(self._rename_playlist)
        self.sidebar.deletePlaylistRequested.connect(self._delete_playlist)
        self.sidebar.neteaseLoginRequested.connect(self._open_netease_qr_login)
        self.sidebar.neteaseLogoutRequested.connect(self._logout_netease)

        self.control_panel.targetBpmChanged.connect(self._on_target_bpm_changed)
        self.control_panel.addPresetRequested.connect(self._on_add_preset)
        self.control_panel.deletePresetRequested.connect(self._on_delete_preset)
        self.control_panel.syncLockChanged.connect(self._on_sync_lock_changed)
        self.control_panel.pitchCompChanged.connect(self._on_pitch_comp_changed)
        self.control_panel.smartOctaveChanged.connect(self._on_smart_octave_changed)
        self.control_panel.maxStretchChanged.connect(self._on_max_stretch_changed)
        self.control_panel.clampOverLimitChanged.connect(self._on_clamp_changed)
        self.control_panel.manualOffsetChanged.connect(self._on_manual_offset_changed)

        self.player_bar.prevRequested.connect(lambda: self._play_adjacent(-1))
        self.player_bar.nextRequested.connect(lambda: self._play_adjacent(1))
        self.player_bar.trackEnded.connect(self._on_track_ended)
        self.player_bar.playModeChanged.connect(
            lambda m: self.dm.set_setting("play_mode", m)
        )
        self.player_bar.volumeChanged.connect(
            lambda v: self.dm.set_setting("volume", str(v))
        )
        self.player_bar.playbackError.connect(self._on_playback_error)

        # Initial load
        self._load_settings_and_presets()
        self.top_bar.update_telemetry(self._current_pitch_comp(), False)
        self._reload_playlists()
        self._enqueue_pending_analysis()
        if self._auto_fetch_featured:
            self._refresh_netease_account()

    # ------------------------------------------------------------------
    # 构建三大主视图
    # ------------------------------------------------------------------
    def _build_playlist_view(self) -> QWidget:
        view = QWidget()
        view.setObjectName("MainArea")
        layout = QVBoxLayout(view)
        layout.setContentsMargins(24, 20, 24, 0)
        layout.setSpacing(0)

        # Header row 1
        row1 = QHBoxLayout()
        row1.setSpacing(10)
        title_box = QVBoxLayout()
        title_box.setSpacing(3)
        self.page_title = QLabel("我的跑步歌单")
        self.page_title.setObjectName("PageTitle")
        self.page_meta = QLabel("0 首 · 0 分钟 · 暂无 BPM")
        self.page_meta.setObjectName("PageMeta")
        title_box.addWidget(self.page_title)
        title_box.addWidget(self.page_meta)
        row1.addLayout(title_box, 1)

        btn_folder = QPushButton("导入文件夹")
        btn_folder.setObjectName("Ghost")
        btn_folder.setCursor(Qt.PointingHandCursor)
        btn_folder.clicked.connect(self._import_folder)

        btn_files = QPushButton("导入本地")
        btn_files.setObjectName("Ghost")
        btn_files.setCursor(Qt.PointingHandCursor)
        btn_files.clicked.connect(self._import_files)

        btn_online = QPushButton("+ 在线搜歌")
        btn_online.setObjectName("Primary")
        btn_online.setCursor(Qt.PointingHandCursor)
        btn_online.clicked.connect(lambda: self._switch_main_view(1))

        self.save_cloud_btn = QPushButton("保存到本地库")
        self.save_cloud_btn.setObjectName("Ghost")
        self.save_cloud_btn.setCursor(Qt.PointingHandCursor)
        self.save_cloud_btn.clicked.connect(self._save_current_cloud_playlist)
        self.save_cloud_btn.hide()

        row1.addWidget(self.save_cloud_btn, 0, Qt.AlignVCenter)
        row1.addWidget(btn_folder, 0, Qt.AlignVCenter)
        row1.addWidget(btn_files, 0, Qt.AlignVCenter)
        row1.addWidget(btn_online, 0, Qt.AlignVCenter)
        layout.addLayout(row1)
        layout.addSpacing(12)

        # Header row 2: search + source filter chips
        row2 = QHBoxLayout()
        row2.setSpacing(8)
        self.search_edit = QLineEdit()
        self.search_edit.setFixedWidth(250)
        self.search_edit.setPlaceholderText("搜索歌名、艺术家或专辑")
        self.search_edit.setClearButtonEnabled(True)
        self.search_edit.textChanged.connect(self._on_search_changed)
        row2.addWidget(self.search_edit)

        row2.addSpacing(6)
        self._src_filter_group = QButtonGroup(self)
        self._src_filter_group.setExclusive(True)
        for label, src_key in [
            ("全部", ""),
            ("本地", "local"),
            ("网易云", "netease"),
        ]:
            chip = QPushButton(label)
            chip.setObjectName("FilterChip")
            chip.setCheckable(True)
            chip.setCursor(Qt.PointingHandCursor)
            if src_key == "":
                chip.setChecked(True)
            chip.clicked.connect(
                lambda _c=False, k=src_key: self.proxy_model.set_source_filter(k)
            )
            self._src_filter_group.addButton(chip)
            row2.addWidget(chip)
        row2.addStretch(1)
        layout.addLayout(row2)
        layout.addSpacing(14)

        # Stack: Table vs Empty DropZone
        self.playlist_stack = QStackedWidget()

        self.song_model = SongTableModel(self.dm, self._error_messages, self)
        self.song_model.editError.connect(
            lambda msg: QMessageBox.warning(self, "修改失败", msg)
        )
        self.song_model.songEdited.connect(self._on_song_edited)

        self.proxy_model = SongFilterProxyModel(self)
        self.proxy_model.setSourceModel(self.song_model)

        self.table = QTableView()
        self.table.setModel(self.proxy_model)
        self.table.setShowGrid(False)
        self.table.setAlternatingRowColors(False)
        self.table.setWordWrap(False)
        self.table.setTextElideMode(Qt.ElideRight)
        self.table.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.table.setSelectionMode(QAbstractItemView.ExtendedSelection)
        self.table.setEditTriggers(QAbstractItemView.DoubleClicked)
        self.table.setContextMenuPolicy(Qt.CustomContextMenu)
        self.table.verticalHeader().hide()
        self.table.verticalHeader().setDefaultSectionSize(42)

        hdr = self.table.horizontalHeader()
        hdr.setDefaultAlignment(Qt.AlignLeft | Qt.AlignVCenter)
        hdr.setHighlightSections(False)
        hdr.setStretchLastSection(False)
        hdr.setSectionResizeMode(COL_INDEX, QHeaderView.Fixed)
        hdr.setSectionResizeMode(COL_TITLE, QHeaderView.Stretch)
        hdr.setSectionResizeMode(COL_ARTIST, QHeaderView.Fixed)
        hdr.setSectionResizeMode(COL_SOURCE, QHeaderView.Fixed)
        hdr.setSectionResizeMode(COL_DURATION, QHeaderView.Fixed)
        hdr.setSectionResizeMode(COL_BPM, QHeaderView.Fixed)
        hdr.setSectionResizeMode(COL_RATE, QHeaderView.Fixed)
        hdr.setSectionResizeMode(COL_STATUS, QHeaderView.Fixed)

        self.table.setColumnWidth(COL_INDEX, 38)
        self.table.setColumnWidth(COL_ARTIST, 120)
        self.table.setColumnWidth(COL_SOURCE, 66)
        self.table.setColumnWidth(COL_DURATION, 54)
        self.table.setColumnWidth(COL_BPM, 58)
        self.table.setColumnWidth(COL_RATE, 96)
        self.table.setColumnWidth(COL_STATUS, 88)

        self.table.doubleClicked.connect(self._on_table_double_clicked)
        self.table.customContextMenuRequested.connect(self._on_table_context_menu)

        # Empty state with DivisionDropZoneFrame
        self.empty_state = QWidget()
        self.empty_state.setObjectName("EmptyState")
        empty_outer = QVBoxLayout(self.empty_state)
        empty_outer.setContentsMargins(0, 0, 0, 22)

        drop_zone = DivisionDropZoneFrame()
        drop_layout = QVBoxLayout(drop_zone)
        drop_layout.setAlignment(Qt.AlignCenter)
        drop_layout.setSpacing(10)

        empty_title = QLabel("将音频文件拖入战术区")
        empty_title.setObjectName("EmptyTitle")
        empty_title.setAlignment(Qt.AlignCenter)

        empty_hint = QLabel(
            "支持本地 MP3 / WAV / FLAC / OGG / M4A，或扫码登录网易云直连全部歌单"
        )
        empty_hint.setObjectName("Hint")
        empty_hint.setAlignment(Qt.AlignCenter)

        btn_row = QHBoxLayout()
        btn_row.setSpacing(10)
        empty_local_btn = QPushButton("导入本地歌曲")
        empty_local_btn.setObjectName("Primary")
        empty_local_btn.setFixedWidth(148)
        empty_local_btn.setCursor(Qt.PointingHandCursor)
        empty_local_btn.clicked.connect(self._import_files)

        empty_online_btn = QPushButton("网易云搜歌")
        empty_online_btn.setObjectName("Ghost")
        empty_online_btn.setFixedWidth(148)
        empty_online_btn.setCursor(Qt.PointingHandCursor)
        empty_online_btn.clicked.connect(lambda: self._switch_main_view(1))

        btn_row.addStretch(1)
        btn_row.addWidget(empty_local_btn)
        btn_row.addWidget(empty_online_btn)
        btn_row.addStretch(1)

        drop_layout.addStretch(1)
        drop_layout.addWidget(empty_title)
        drop_layout.addWidget(empty_hint)
        drop_layout.addSpacing(8)
        drop_layout.addLayout(btn_row)
        drop_layout.addStretch(1)

        empty_outer.addWidget(drop_zone, 1)

        self.playlist_stack.addWidget(self.table)
        self.playlist_stack.addWidget(self.empty_state)
        layout.addWidget(self.playlist_stack, 1)
        return view

    def _build_streaming_view(self) -> QWidget:
        view = QWidget()
        view.setObjectName("StreamingView")
        layout = QVBoxLayout(view)
        layout.setContentsMargins(24, 20, 24, 16)
        layout.setSpacing(12)

        # Header
        title = QLabel("网易云音乐 // NETEASE CLOUD")
        title.setObjectName("PageTitle")
        sub = QLabel(
            "扫码登录后可直接播放您的全部歌单，并自动从网易云官方“音乐百科”获取每首歌的 BPM"
        )
        sub.setObjectName("PageMeta")
        layout.addWidget(title)
        layout.addWidget(sub)

        # Search & import bar
        action_row = QHBoxLayout()
        action_row.setSpacing(8)
        self.online_input = QLineEdit()
        self.online_input.setPlaceholderText(
            "搜索网易云歌曲 / 歌手，或粘贴歌单链接 / ID 点“导入歌单”"
        )
        self.online_input.setClearButtonEnabled(True)
        self.online_input.returnPressed.connect(self._on_online_search)

        self.online_search_btn = QPushButton("搜索")
        self.online_search_btn.setObjectName("Primary")
        self.online_search_btn.setCursor(Qt.PointingHandCursor)
        self.online_search_btn.clicked.connect(self._on_online_search)

        self.online_import_pl_btn = QPushButton("导入歌单")
        self.online_import_pl_btn.setObjectName("Ghost")
        self.online_import_pl_btn.setCursor(Qt.PointingHandCursor)
        self.online_import_pl_btn.clicked.connect(self._on_online_import_playlist)

        self.online_featured_btn = QPushButton("热歌榜")
        self.online_featured_btn.setObjectName("Ghost")
        self.online_featured_btn.setCursor(Qt.PointingHandCursor)
        self.online_featured_btn.clicked.connect(self._on_online_featured)

        self.online_qr_btn = QPushButton("扫码登录网易云")
        self.online_qr_btn.setObjectName("Ghost")
        self.online_qr_btn.setCursor(Qt.PointingHandCursor)
        self.online_qr_btn.clicked.connect(self._open_netease_qr_login)

        action_row.addWidget(self.online_input, 1)
        action_row.addWidget(self.online_search_btn)
        action_row.addWidget(self.online_import_pl_btn)
        action_row.addWidget(self.online_featured_btn)
        action_row.addWidget(self.online_qr_btn)
        layout.addLayout(action_row)

        self.online_error_banner = QLabel("")
        self.online_error_banner.setObjectName("ErrorBanner")
        self.online_error_banner.setWordWrap(True)
        self.online_error_banner.hide()
        layout.addWidget(self.online_error_banner)

        self.online_status_lbl = QLabel("输入歌名搜索或点“热歌榜”浏览，左侧可直接打开您的全部个人歌单")
        self.online_status_lbl.setObjectName("Hint")
        layout.addWidget(self.online_status_lbl)

        # Results table
        self.online_table = QTableWidget(0, 6)
        self.online_table.setHorizontalHeaderLabels(
            ["#", "歌曲", "艺术家", "专辑", "时长", "操作"]
        )
        self.online_table.setShowGrid(False)
        self.online_table.setAlternatingRowColors(False)
        self.online_table.setWordWrap(False)
        self.online_table.setTextElideMode(Qt.ElideRight)
        self.online_table.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.online_table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.online_table.setEditTriggers(QAbstractItemView.NoEditTriggers)
        self.online_table.verticalHeader().hide()
        self.online_table.verticalHeader().setDefaultSectionSize(42)

        ohdr = self.online_table.horizontalHeader()
        ohdr.setDefaultAlignment(Qt.AlignLeft | Qt.AlignVCenter)
        ohdr.setHighlightSections(False)
        ohdr.setSectionResizeMode(0, QHeaderView.Fixed)
        ohdr.setSectionResizeMode(1, QHeaderView.Stretch)
        ohdr.setSectionResizeMode(2, QHeaderView.Fixed)
        ohdr.setSectionResizeMode(3, QHeaderView.Fixed)
        ohdr.setSectionResizeMode(4, QHeaderView.Fixed)
        ohdr.setSectionResizeMode(5, QHeaderView.Fixed)
        self.online_table.setColumnWidth(0, 38)
        self.online_table.setColumnWidth(2, 130)
        self.online_table.setColumnWidth(3, 130)
        self.online_table.setColumnWidth(4, 56)
        self.online_table.setColumnWidth(5, 166)
        self.online_table.doubleClicked.connect(self._on_online_double_click)

        layout.addWidget(self.online_table, 1)
        return view

    # ------------------------------------------------------------------
    # 导航与视图刷新
    # ------------------------------------------------------------------
    def _switch_main_view(self, index: int) -> None:
        self.top_bar.set_current_tab(index)
        self.center_stack.setCurrentIndex(index)
        if index == 1 and not self._online_featured_loaded and self._auto_fetch_featured:
            self._online_featured_loaded = True
            self._on_online_featured()

    # ------------------------------------------------------------------
    # 设置与参数同步
    # ------------------------------------------------------------------
    def _current_target_bpm(self) -> int:
        return int(self.dm.get_setting("target_bpm", "180"))

    def _current_max_stretch(self) -> int:
        return int(self.dm.get_setting("max_stretch", "25"))

    def _current_smart_octave(self) -> bool:
        return self.dm.get_setting("smart_octave", "1") == "1"

    def _current_sync_lock(self) -> bool:
        return self.dm.get_setting("sync_lock", "1") == "1"

    def _current_pitch_comp(self) -> bool:
        return self.dm.get_setting("pitch_compensation", "1") == "1"

    def _current_clamp_over_limit(self) -> bool:
        return self.dm.get_setting("clamp_over_limit", "0") == "1"

    def _load_settings_and_presets(self) -> None:
        target = self._current_target_bpm()
        max_stretch = self._current_max_stretch()
        smart = self._current_smart_octave()
        sync_lock = self._current_sync_lock()
        pitch_comp = self._current_pitch_comp()
        clamp = self._current_clamp_over_limit()
        presets = self.dm.list_presets()

        self.control_panel.set_values(
            target_bpm=target,
            max_stretch=max_stretch,
            smart_octave=smart,
            sync_lock=sync_lock,
            pitch_comp=pitch_comp,
            clamp_over_limit=clamp,
            presets=presets,
        )
        self.song_model.update_params(target, max_stretch, smart, sync_lock)
        self.player_bar.set_volume(int(self.dm.get_setting("volume", "85")))
        self.player_bar.set_play_mode(self.dm.get_setting("play_mode", "list_loop"))

    def _compute_song_rate(self, song: dict[str, Any] | None) -> tuple[float, float, bool]:
        bpm = song.get("bpm") if song is not None else None
        return audio_engine.compute_playback_rate(
            song_bpm=float(bpm) if bpm is not None else None,
            target_bpm=self._current_target_bpm(),
            max_pct=self._current_max_stretch(),
            smart=self._current_smart_octave(),
            sync_lock=self._current_sync_lock(),
            clamp_over_limit=self._current_clamp_over_limit(),
            manual_offset_pct=self.control_panel.manual_offset_pct(),
        )

    def _recompute_live_playback(self) -> None:
        song = self.player_bar.current_song()
        _, rate, over_limit = self._compute_song_rate(song)
        pitch_comp = self._current_pitch_comp()
        sync_lock = self._current_sync_lock()
        target = self._current_target_bpm()

        self.control_panel.update_live_rate_display(
            rate, sync_lock, over_limit, song is not None
        )
        self.player_bar.apply_realtime_dsp(rate, pitch_comp, target)

    # ------------------------------------------------------------------
    # 歌单 CRUD 与表格刷新
    # ------------------------------------------------------------------
    def _reload_playlists(self, select_id: int | None = None) -> None:
        playlists = self.dm.list_playlists()
        if not playlists:
            return
        if select_id is None:
            select_id = self._current_playlist_id
        valid_ids = {int(p["id"]) for p in playlists}
        if select_id is None or int(select_id) not in valid_ids:
            select_id = int(playlists[0]["id"])
        self.sidebar.set_playlists(playlists, select_id)
        self._select_playlist(select_id)

    def _select_playlist(self, playlist_id: int) -> None:
        self.wiki_fetcher.clear()
        self._viewing_cloud_playlist = None
        self.save_cloud_btn.hide()
        self.sidebar.clear_cloud_selection()
        self._current_playlist_id = int(playlist_id)
        playlists = self.dm.list_playlists()
        pl_name = "我的跑步歌单"
        for p in playlists:
            if int(p["id"]) == self._current_playlist_id:
                pl_name = str(p["name"])
                break
        self.page_title.setText(pl_name)
        self._reload_songs()

    def _open_netease_qr_login(self) -> None:
        dlg = NetEaseQrLoginDialog(self.pm, self)
        if dlg.exec() == QDialog.Accepted:
            self._refresh_netease_account()

    def _logout_netease(self) -> None:
        self.pm.save_credentials("netease", {})
        self.pm.netease_plugin().logout()
        self._netease_logged_in = False
        self.top_bar.update_telemetry(self._current_pitch_comp(), False)
        self.sidebar.set_netease_account({"logged_in": False}, [])

    def _refresh_netease_account(self) -> None:
        def _job() -> tuple[dict[str, Any], list[dict[str, Any]]]:
            info = self.pm.get_account_info("netease")
            pls: list[dict[str, Any]] = []
            if info.get("logged_in"):
                pls = self.pm.list_user_playlists("netease", uid=info.get("uid"))
            return info, pls

        tid = self.net_runner.submit(_job)
        self._pending_tasks[tid] = ("ne_account", None)

    def _load_cloud_playlist(self, pid: str, name: str) -> None:
        self._viewing_cloud_playlist = (pid, name)
        self.save_cloud_btn.show()
        self.page_title.setText(name or "网易云歌单")
        self.page_meta.setText("正在加载歌单全部曲目...")
        self._switch_main_view(0)
        tid = self.net_runner.submit(lambda: self.pm.import_playlist("netease", pid))
        self._pending_tasks[tid] = ("load_cloud_pl", pid)

    def _save_current_cloud_playlist(self) -> None:
        if not self._viewing_cloud_playlist:
            return
        _, name = self._viewing_cloud_playlist
        songs = self.song_model.songs()
        if not songs:
            return
        try:
            target_pl = self.dm.create_playlist(name)
        except ValueError:
            target_pl = self._current_playlist_id or self.dm.list_playlists()[0]["id"]
        new_ids = self.dm.add_songs(target_pl, songs)
        self._reload_playlists(select_id=target_pl)
        for sid in new_ids:
            s = self.dm.get_song(sid)
            if s is not None:
                self.analysis_queue.enqueue(
                    sid,
                    str(s.get("source_id") or "local"),
                    str(s["path"]),
                    s.get("remote_id"),
                )
        QMessageBox.information(self, "已保存", f"已将 {len(songs)} 首歌曲保存到本地歌单“{name}”。")

    def _reload_songs(self) -> None:
        if self._current_playlist_id is None:
            return
        songs = self.dm.list_songs(self._current_playlist_id)
        self.song_model.set_songs(songs)
        self.playlist_stack.setCurrentWidget(
            self.table if songs else self.empty_state
        )
        self._refresh_summary_and_meta()
        self._fit_columns()

    def _fit_columns(self) -> None:
        fixed = 38 + 66 + 54 + 58 + 96 + 88
        avail = self.table.viewport().width() - fixed
        if avail > 0:
            self.table.setColumnWidth(COL_ARTIST, max(90, int(avail * 0.30)))

    def _refresh_summary_and_meta(self) -> None:
        songs = self.song_model.songs()
        count = len(songs)
        total_sec = sum(float(s.get("duration") or 0.0) for s in songs)
        total_min = int(round(total_sec / 60.0)) if total_sec > 0 else 0
        bpms = [float(s["bpm"]) for s in songs if s.get("bpm") is not None]
        bpm_text = (
            f"平均 {round(sum(bpms) / len(bpms))} BPM" if bpms else "暂无 BPM"
        )
        self.page_meta.setText(f"{count} 首 · {total_min} 分钟 · {bpm_text}")

        target = self._current_target_bpm()
        max_stretch = self._current_max_stretch()
        smart = self._current_smart_octave()

        synced = 0
        out_of_range = 0
        pending = 0
        for s in songs:
            bpm = s.get("bpm")
            status = s.get("status")
            if status in (STATUS_PENDING, STATUS_ANALYZING) or (
                bpm is None and status != STATUS_ERROR
            ):
                pending += 1
            elif status == STATUS_ERROR or bpm is None:
                continue
            else:
                _, rate = audio_engine.plan_stretch(float(bpm), target, smart=smart)
                if audio_engine.within_limit(rate, max_stretch):
                    synced += 1
                else:
                    out_of_range += 1

        self.control_panel.set_summary(synced, out_of_range, pending)
        self._recompute_live_playback()

    def _on_search_changed(self, text: str) -> None:
        self.proxy_model.set_keyword(text)

    def _create_playlist(self) -> None:
        name, ok = QInputDialog.getText(self, "新建歌单", "请输入歌单名称：")
        if not ok:
            return
        try:
            new_id = self.dm.create_playlist(name)
        except ValueError as exc:
            QMessageBox.warning(self, "新建歌单", str(exc))
            return
        self._reload_playlists(select_id=new_id)

    def _rename_playlist(self, playlist_id: int) -> None:
        playlists = self.dm.list_playlists()
        current_name = ""
        for p in playlists:
            if int(p["id"]) == playlist_id:
                current_name = str(p["name"])
                break
        name, ok = QInputDialog.getText(
            self, "重命名歌单", "请输入新的歌单名称：", text=current_name
        )
        if not ok:
            return
        try:
            self.dm.rename_playlist(playlist_id, name)
        except ValueError as exc:
            QMessageBox.warning(self, "重命名失败", str(exc))
            return
        self._reload_playlists(select_id=playlist_id)

    def _delete_playlist(self, playlist_id: int) -> None:
        playlists = self.dm.list_playlists()
        if len(playlists) <= 1:
            QMessageBox.information(self, "提示", "至少保留一个歌单，无法删除最后一个歌单。")
            return
        target_name = ""
        for p in playlists:
            if int(p["id"]) == playlist_id:
                target_name = str(p["name"])
                break
        reply = QMessageBox.question(
            self,
            "删除歌单",
            f"确定删除歌单“{target_name}”及其全部曲目记录？（不会删除本地文件）",
            QMessageBox.Yes | QMessageBox.No,
            QMessageBox.No,
        )
        if reply != QMessageBox.Yes:
            return
        self.dm.delete_playlist(playlist_id)
        self._reload_playlists()

    # ------------------------------------------------------------------
    # 本地导入与拖拽
    # ------------------------------------------------------------------
    def dragEnterEvent(self, event: QDragEnterEvent) -> None:
        if event.mimeData().hasUrls():
            event.acceptProposedAction()

    def dropEvent(self, event: QDropEvent) -> None:
        urls = event.mimeData().urls()
        paths = [Path(u.toLocalFile()) for u in urls if u.isLocalFile()]
        audio_files = self._collect_audio_files(paths)
        if audio_files:
            self._import_paths(audio_files)

    def _collect_audio_files(self, paths: list[Path]) -> list[Path]:
        collected: list[Path] = []
        for p in paths:
            if p.is_file():
                if p.suffix.lower() in audio_engine.SUPPORTED_EXT:
                    collected.append(p)
            elif p.is_dir():
                for child in sorted(p.rglob("*")):
                    if (
                        child.is_file()
                        and child.suffix.lower() in audio_engine.SUPPORTED_EXT
                    ):
                        collected.append(child)
        return collected

    def _import_files(self) -> None:
        files, _ = QFileDialog.getOpenFileNames(
            self,
            "导入本地音频",
            str(Path.home() / "Music"),
            "音频文件 (*.mp3 *.wav *.flac *.ogg *.m4a)",
        )
        if files:
            self._import_paths([Path(f) for f in files])

    def _import_folder(self) -> None:
        folder = QFileDialog.getExistingDirectory(
            self, "选择音乐文件夹", str(Path.home() / "Music")
        )
        if not folder:
            return
        files = self._collect_audio_files([Path(folder)])
        if not files:
            QMessageBox.information(
                self, "未找到音频", "该文件夹中没有支持的音频文件。"
            )
            return
        self._import_paths(files)

    def _import_paths(self, paths: list[Path]) -> None:
        if self._current_playlist_id is None or not paths:
            return
        items = [audio_engine.read_metadata(p) for p in paths]
        new_ids = self.dm.add_songs(self._current_playlist_id, items)
        if new_ids:
            self._reload_playlists(select_id=self._current_playlist_id)
            for sid in new_ids:
                song = self.dm.get_song(sid)
                if song is not None:
                    self.analysis_queue.enqueue(
                        sid,
                        str(song.get("source_id") or "local"),
                        str(song["path"]),
                        song.get("remote_id"),
                    )

    def _enqueue_pending_analysis(self) -> None:
        for song in self.dm.songs_needing_analysis():
            self.analysis_queue.enqueue(
                int(song["id"]),
                str(song.get("source_id") or "local"),
                str(song["path"]),
                song.get("remote_id"),
            )

    # ------------------------------------------------------------------
    # 后台 BPM 分析回调
    # ------------------------------------------------------------------
    def _on_analysis_started(self, song_id: int) -> None:
        self.dm.update_song(song_id, status=STATUS_ANALYZING)
        song = self.dm.get_song(song_id)
        if song is not None:
            self.song_model.refresh_song(song)
            self._refresh_summary_and_meta()

    def _on_analysis_finished(self, song_id: int, bpm: float) -> None:
        self._error_messages.pop(song_id, None)
        self.dm.update_song(
            song_id, detected_bpm=bpm, bpm=bpm, status=STATUS_READY
        )
        song = self.dm.get_song(song_id)
        if song is not None:
            self.song_model.refresh_song(song)
            if self.player_bar.current_song_id() == song_id:
                self.player_bar.apply_realtime_dsp(
                    self._compute_song_rate(song)[1],
                    self._current_pitch_comp(),
                    self._current_target_bpm(),
                    song=song,
                )
            self._refresh_summary_and_meta()

    def _on_analysis_failed(self, song_id: int, msg: str) -> None:
        self._error_messages[song_id] = msg
        self.dm.update_song(song_id, status=STATUS_ERROR)
        song = self.dm.get_song(song_id)
        if song is not None:
            self.song_model.refresh_song(song)
            self._refresh_summary_and_meta()

    # ------------------------------------------------------------------
    # 网易云搜歌与云端官方音乐百科 BPM 批量补全
    # ------------------------------------------------------------------
    def _set_online_loading(self, msg: str) -> None:
        self.online_error_banner.hide()
        self.online_status_lbl.setText(msg)

    def _on_online_search(self) -> None:
        kw = self.online_input.text().strip()
        self._set_online_loading("正在搜索网易云曲库...")
        tid = self.net_runner.submit(lambda: self.pm.search("netease", kw))
        self._pending_tasks[tid] = ("search", "netease")

    def _on_online_featured(self) -> None:
        self._set_online_loading("正在加载网易云热歌榜...")
        tid = self.net_runner.submit(lambda: self.pm.get_featured("netease"))
        self._pending_tasks[tid] = ("featured", "netease")

    def _on_online_import_playlist(self) -> None:
        raw = self.online_input.text().strip()
        if not raw:
            raw, ok = QInputDialog.getText(
                self, "导入网易云歌单", "请输入网易云歌单链接或纯数字 ID："
            )
            if not ok or not raw.strip():
                return
        self._set_online_loading("正在加载歌单全部曲目...")
        tid = self.net_runner.submit(lambda: self.pm.import_playlist("netease", raw))
        self._pending_tasks[tid] = ("import_playlist", "netease")

    def _populate_online_table(self, tracks: list[TrackItem]) -> None:
        self._current_online_tracks = list(tracks)
        self.online_table.setRowCount(len(tracks))
        for row, t in enumerate(tracks):
            idx_item = QTableWidgetItem(f"{row + 1:02d}")
            idx_item.setFont(num_font(12))
            idx_item.setForeground(QColor(MUTED))

            title_item = QTableWidgetItem(t.title)
            title_item.setToolTip(t.title)

            artist_item = QTableWidgetItem(t.artist)
            artist_item.setForeground(QColor(TEXT_2))

            album_item = QTableWidgetItem(t.album or "—")
            album_item.setForeground(QColor(TEXT_2))

            dur_item = QTableWidgetItem(format_duration(t.duration))
            dur_item.setFont(num_font(12))
            dur_item.setForeground(QColor(TEXT_2))

            self.online_table.setItem(row, 0, idx_item)
            self.online_table.setItem(row, 1, title_item)
            self.online_table.setItem(row, 2, artist_item)
            self.online_table.setItem(row, 3, album_item)
            self.online_table.setItem(row, 4, dur_item)

            cell = QWidget()
            cell_layout = QHBoxLayout(cell)
            cell_layout.setContentsMargins(4, 4, 4, 4)
            cell_layout.setSpacing(6)

            btn_play = QPushButton("▶ 试听")
            btn_play.setObjectName("RowPrimaryBtn")
            btn_play.setCursor(Qt.PointingHandCursor)
            btn_play.clicked.connect(
                lambda _c=False, tr=t: self._play_online_track(tr)
            )

            btn_add = QPushButton("+ 加入歌单")
            btn_add.setObjectName("RowActionBtn")
            btn_add.setCursor(Qt.PointingHandCursor)
            btn_add.clicked.connect(
                lambda _c=False, tr=t: self._add_online_track_to_playlist(tr)
            )

            cell_layout.addWidget(btn_play)
            cell_layout.addWidget(btn_add)
            self.online_table.setCellWidget(row, 5, cell)

        self.online_status_lbl.setText(f"共检索到 {len(tracks)} 首曲目")

    def _on_online_double_click(self, index: QModelIndex) -> None:
        row = index.row()
        if 0 <= row < len(self._current_online_tracks):
            self._play_online_track(self._current_online_tracks[row])

    def _add_online_track_to_playlist(self, track: TrackItem) -> None:
        if self._current_playlist_id is None:
            return
        song_dict = track.to_song_dict()
        cached_bpm = self.dm.get_cached_bpm(track.uri)
        if cached_bpm is not None:
            song_dict["bpm"] = cached_bpm
            song_dict["detected_bpm"] = cached_bpm
            song_dict["status"] = STATUS_READY
        new_ids = self.dm.add_songs(self._current_playlist_id, [song_dict])
        if new_ids:
            self._reload_playlists(select_id=self._current_playlist_id)
            song = self.dm.get_song(new_ids[0])
            if song is not None and song.get("bpm") is None:
                self.analysis_queue.enqueue(
                    int(song["id"]),
                    track.source_id,
                    track.uri,
                    track.remote_id,
                )
            self.online_status_lbl.setText(f"已将《{track.title}》加入当前歌单并读取官方 BPM")
        else:
            self.online_status_lbl.setText(f"《{track.title}》已在当前歌单中")

    def _play_online_track(self, track: TrackItem) -> None:
        song_dict = track.to_song_dict()
        self._play_song_record(song_dict)

    def _play_song_record(self, song: dict[str, Any]) -> None:
        source_id = str(song.get("source_id") or "local")
        target = self._current_target_bpm()
        song_id = song.get("id")
        uri = str(song.get("path") or "")
        if song.get("bpm") is None and uri:
            cached = self.dm.get_cached_bpm(uri)
            if cached is not None:
                song = dict(song)
                song["bpm"] = cached
                song["status"] = STATUS_READY
            elif source_id == "netease":
                rid_p = str(song.get("remote_id") or uri.split("://", 1)[-1])
                self.wiki_fetcher.prioritize(uri, rid_p)

        self.song_model.set_playing_song_id(
            int(song_id) if song_id is not None else None,
            path=uri,
        )
        self._active_stream_track = dict(song)

        if source_id == "local":
            path = str(song.get("path") or "")
            if not Path(path).is_file():
                QMessageBox.warning(self, "文件不存在", f"找不到本地音频文件：\n{path}")
                return
            _, rate, over_limit = self._compute_song_rate(song)
            self.player_bar.set_cover_pixmap(None)
            self.player_bar.load_media(
                song, path, rate, self._current_pitch_comp(), target, auto_play=True
            )
            self.control_panel.update_live_rate_display(
                rate, self._current_sync_lock(), over_limit, True
            )
            return

        # Online track: resolve stream async via LocalStreamProxy
        self.player_bar.set_loading_song(song, target)
        rid = str(song.get("remote_id") or str(song.get("path") or "").split("://", 1)[-1])
        tid = self.net_runner.submit(
            lambda: self.pm.resolve_playback(source_id, rid)
        )
        self._pending_tasks[tid] = ("resolve_play", dict(song))

        cover_url = str(song.get("cover_url") or "")
        if cover_url:
            ctid = self.net_runner.submit(lambda: self._fetch_cover_bytes(cover_url))
            self._pending_tasks[ctid] = ("cover", song.get("path"))

    @staticmethod
    def _fetch_cover_bytes(url: str) -> bytes:
        resp = requests.get(
            url, headers={"User-Agent": "Mozilla/5.0"}, timeout=8
        )
        resp.raise_for_status()
        return resp.content

    def _on_wiki_bpm_resolved(self, uri: str, bpm: float) -> None:
        self.dm.set_cached_bpm(uri, bpm, source="wiki")
        row = self.song_model.find_row_by_path(uri)
        if row >= 0:
            s = self.song_model.song_at(row)
            if s is not None:
                s["bpm"] = bpm
                s["detected_bpm"] = bpm
                s["status"] = STATUS_READY
                self.song_model.dataChanged.emit(
                    self.song_model.index(row, 0),
                    self.song_model.index(row, COL_STATUS),
                )
        cur = self.player_bar.current_song()
        if cur is not None and str(cur.get("path") or "") == uri:
            cur["bpm"] = bpm
            cur["status"] = STATUS_READY
            self._active_stream_track = dict(cur)
            _, rate, over_limit = self._compute_song_rate(cur)
            self.player_bar.apply_realtime_dsp(
                rate,
                self._current_pitch_comp(),
                self._current_target_bpm(),
                song=cur,
            )
            self.control_panel.update_live_rate_display(
                rate, self._current_sync_lock(), over_limit, True
            )
        if not self._wiki_refresh_timer.isActive():
            self._wiki_refresh_timer.start()

    def _on_wiki_bpm_missing(self, uri: str) -> None:
        row = self.song_model.find_row_by_path(uri)
        if row >= 0:
            s = self.song_model.song_at(row)
            if s is not None and s.get("bpm") is None:
                s["status"] = STATUS_PENDING
                self.song_model.dataChanged.emit(
                    self.song_model.index(row, 0),
                    self.song_model.index(row, COL_STATUS),
                )
        if not self._wiki_refresh_timer.isActive():
            self._wiki_refresh_timer.start()

    def _on_net_task_finished(self, task_id: int, result: object) -> None:
        meta = self._pending_tasks.pop(task_id, None)
        if meta is None:
            return
        kind, payload = meta

        if kind in ("search", "featured"):
            self._populate_online_table(list(result))  # type: ignore[arg-type]
        elif kind == "import_playlist":
            pl_name, tracks = result  # type: ignore[misc]
            self._populate_online_table(tracks)
            if tracks and self._current_playlist_id is not None:
                reply = QMessageBox.question(
                    self,
                    "导入网易云歌单",
                    f"已加载“{pl_name}”（共 {len(tracks)} 首）。\n是否新建本地歌单并批量加入？",
                    QMessageBox.Yes | QMessageBox.No,
                    QMessageBox.Yes,
                )
                if reply == QMessageBox.Yes:
                    target_pl = self._current_playlist_id
                    try:
                        target_pl = self.dm.create_playlist(pl_name)
                    except ValueError:
                        pass
                    items = [t.to_song_dict() for t in tracks]
                    cached = self.dm.get_cached_bpms([str(x["path"]) for x in items])
                    for x in items:
                        if str(x["path"]) in cached:
                            x["bpm"] = cached[str(x["path"])]
                            x["detected_bpm"] = cached[str(x["path"])]
                            x["status"] = STATUS_READY
                    new_ids = self.dm.add_songs(target_pl, items)
                    self._reload_playlists(select_id=target_pl)
                    for sid in new_ids:
                        s = self.dm.get_song(sid)
                        if s is not None and s.get("bpm") is None:
                            self.analysis_queue.enqueue(
                                sid,
                                str(s.get("source_id") or "local"),
                                str(s["path"]),
                                s.get("remote_id"),
                            )
                    self._switch_main_view(0)
        elif kind == "resolve_play":
            playback: PlaybackInfo = result  # type: ignore[assignment]
            song: dict[str, Any] = payload
            if self._active_stream_track is None or self._active_stream_track.get("path") != song.get("path"):
                return
            proxy_url = self.proxy.register(playback)
            _, rate, over_limit = self._compute_song_rate(song)
            self.player_bar.load_media(
                song,
                proxy_url,
                rate,
                self._current_pitch_comp(),
                self._current_target_bpm(),
                auto_play=True,
            )
            self.control_panel.update_live_rate_display(
                rate, self._current_sync_lock(), over_limit, True
            )
        elif kind == "ne_account":
            info, pls = result  # type: ignore[misc]
            self._netease_logged_in = bool(info.get("logged_in"))
            self.top_bar.update_telemetry(
                self._current_pitch_comp(), self._netease_logged_in
            )
            self.sidebar.set_netease_account(info, pls)
        elif kind == "load_cloud_pl":
            pl_name, tracks = result  # type: ignore[misc]
            self.page_title.setText(pl_name)
            dicts = [t.to_song_dict() for t in tracks]
            cached = self.dm.get_cached_bpms([str(d["path"]) for d in dicts])
            to_fetch: list[tuple[str, str]] = []
            for d in dicts:
                uri = str(d["path"])
                if uri in cached:
                    d["bpm"] = cached[uri]
                    d["detected_bpm"] = cached[uri]
                    d["status"] = STATUS_READY
                else:
                    d["status"] = STATUS_ANALYZING
                    to_fetch.append((uri, str(d.get("remote_id") or "")))
            self.song_model.set_songs(dicts)
            self.playlist_stack.setCurrentWidget(
                self.table if dicts else self.empty_state
            )
            self._refresh_summary_and_meta()
            self._fit_columns()
            self.wiki_fetcher.clear()
            if to_fetch:
                self.wiki_fetcher.enqueue_batch(to_fetch)
        elif kind == "cover":
            cur = self.player_bar.current_song()
            if cur and cur.get("path") == payload and isinstance(result, (bytes, bytearray)):
                pm = QPixmap()
                if pm.loadFromData(bytes(result)):
                    self.player_bar.set_cover_pixmap(pm)

    def _on_net_task_failed(self, task_id: int, msg: str) -> None:
        meta = self._pending_tasks.pop(task_id, None)
        if meta is None:
            return
        kind, payload = meta
        if kind in ("search", "featured", "import_playlist"):
            self.online_error_banner.setText(msg)
            self.online_error_banner.show()
            self.online_status_lbl.setText("请求未能完成")
        elif kind == "resolve_play":
            QMessageBox.warning(self, "流媒体播放失败", msg)

    # ------------------------------------------------------------------
    # 本地歌单表格交互与控制栏事件
    # ------------------------------------------------------------------
    def _selected_song_ids(self) -> list[int]:
        sel_model = self.table.selectionModel()
        if sel_model is None:
            return []
        ids: list[int] = []
        for proxy_idx in sel_model.selectedRows():
            src_idx = self.proxy_model.mapToSource(proxy_idx)
            song = self.song_model.song_at(src_idx.row())
            if song is not None:
                ids.append(int(song["id"]))
        return ids

    def _on_song_edited(self, song_id: int) -> None:
        if self.player_bar.current_song_id() == song_id:
            s = self.dm.get_song(song_id)
            if s is not None:
                self.player_bar.apply_realtime_dsp(
                    self._compute_song_rate(s)[1],
                    self._current_pitch_comp(),
                    self._current_target_bpm(),
                    song=s,
                )
        self._refresh_summary_and_meta()

    def _on_table_double_clicked(self, proxy_index: QModelIndex) -> None:
        if not proxy_index.isValid():
            return
        if proxy_index.column() == COL_BPM:
            return
        src_idx = self.proxy_model.mapToSource(proxy_index)
        song = self.song_model.song_at(src_idx.row())
        if song is not None:
            self._play_song_record(song)

    def _play_adjacent(self, step: int) -> None:
        songs = self.song_model.songs()
        if not songs:
            return
        cur_song = self.player_bar.current_song()
        cur_path = str(cur_song.get("path") or "") if cur_song else ""
        cur_idx = self.song_model.find_row_by_path(cur_path) if cur_path else -1
        if cur_idx < 0:
            next_idx = 0 if step > 0 else len(songs) - 1
        else:
            next_idx = (cur_idx + step) % len(songs)
        self._play_song_record(songs[next_idx])

    def _on_track_ended(self) -> None:
        songs = self.song_model.songs()
        if not songs:
            return
        cur_song = self.player_bar.current_song()
        cur_path = str(cur_song.get("path") or "") if cur_song else ""
        cur_idx = self.song_model.find_row_by_path(cur_path) if cur_path else -1
        if cur_idx < 0:
            return
        mode = self.player_bar.play_mode()
        if mode == "sequential" and cur_idx + 1 >= len(songs):
            return
        next_idx = (cur_idx + 1) % len(songs)
        self._play_song_record(songs[next_idx])

    def _on_playback_error(self, msg: str) -> None:
        self.player_bar.telemetry_lbl.setText(f"播放错误: {msg}")
        self.player_bar.telemetry_lbl.setStyleSheet(f"color: {HOSTILE_RED};")

    def _on_table_context_menu(self, pos: Any) -> None:
        proxy_idx = self.table.indexAt(pos)
        if not proxy_idx.isValid():
            return
        src_idx = self.proxy_model.mapToSource(proxy_idx)
        song = self.song_model.song_at(src_idx.row())
        if song is None:
            return

        if song.get("id") is None:
            menu = QMenu(self)
            act_play = menu.addAction("立即播放")
            chosen = menu.exec(self.table.viewport().mapToGlobal(pos))
            if chosen == act_play:
                self._play_song_record(song)
            return

        selected_ids = self._selected_song_ids()
        if int(song["id"]) not in selected_ids:
            selected_ids = [int(song["id"])]

        menu = QMenu(self)
        act_play = menu.addAction("立即播放")
        act_edit = menu.addAction("编辑曲目信息")
        menu.addSeparator()
        act_mul2 = menu.addAction("BPM ×2")
        act_div2 = menu.addAction("BPM ÷2")
        act_reanalyze = menu.addAction("重新检测 BPM")
        menu.addSeparator()
        act_reveal = menu.addAction("在文件夹中显示")
        act_delete = menu.addAction("删除")

        if song.get("bpm") is None:
            act_mul2.setEnabled(False)
            act_div2.setEnabled(False)
        if str(song.get("source_id") or "local") != "local":
            act_reveal.setEnabled(False)

        chosen = menu.exec(self.table.viewport().mapToGlobal(pos))
        if chosen is None:
            return
        if chosen == act_play:
            self._play_song_record(song)
        elif chosen == act_edit:
            dlg = SongEditDialog(song, self)
            if dlg.exec() == QDialog.Accepted:
                try:
                    vals = dlg.values()
                    if "bpm" in vals and song.get("status") in (STATUS_PENDING, STATUS_ERROR):
                        vals["status"] = STATUS_READY
                    self.dm.update_song(int(song["id"]), **vals)
                    updated = self.dm.get_song(int(song["id"]))
                    if updated is not None:
                        self.song_model.refresh_song(updated)
                        self._on_song_edited(int(song["id"]))
                except ValueError as exc:
                    QMessageBox.warning(self, "修改失败", str(exc))
        elif chosen == act_mul2:
            self._scale_song_bpm(int(song["id"]), 2.0)
        elif chosen == act_div2:
            self._scale_song_bpm(int(song["id"]), 0.5)
        elif chosen == act_reanalyze:
            for sid in selected_ids:
                s = self.dm.get_song(sid)
                if s is not None:
                    self.dm.update_song(sid, status=STATUS_PENDING)
                    self.song_model.refresh_song(self.dm.get_song(sid))
                    self.analysis_queue.enqueue(
                        sid,
                        str(s.get("source_id") or "local"),
                        str(s["path"]),
                        s.get("remote_id"),
                    )
            self._refresh_summary_and_meta()
        elif chosen == act_reveal:
            p = Path(str(song["path"]))
            if p.exists():
                subprocess.Popen(["explorer", "/select,", os.path.normpath(str(p))])
            else:
                QMessageBox.warning(self, "文件不存在", f"找不到文件：\n{p}")
        elif chosen == act_delete:
            self._delete_songs_with_confirm(selected_ids)

    def _scale_song_bpm(self, song_id: int, factor: float) -> None:
        song = self.dm.get_song(song_id)
        if song is None or song.get("bpm") is None:
            return
        new_bpm = round(float(song["bpm"]) * factor, 1)
        try:
            self.dm.update_song(song_id, bpm=new_bpm)
        except ValueError as exc:
            QMessageBox.warning(self, "无法调整 BPM", str(exc))
            return
        updated = self.dm.get_song(song_id)
        if updated is not None:
            self.song_model.refresh_song(updated)
            self._on_song_edited(song_id)

    def _delete_songs_with_confirm(self, song_ids: list[int]) -> None:
        reply = QMessageBox.question(
            self,
            "删除歌曲",
            f"确定删除选中的 {len(song_ids)} 首歌曲？（不会删除本地原文件）",
            QMessageBox.Yes | QMessageBox.No,
            QMessageBox.No,
        )
        if reply != QMessageBox.Yes:
            return
        if self.player_bar.current_song_id() in song_ids:
            self.player_bar.stop()
            self.song_model.set_playing_song_id(None)
        self.dm.delete_songs(song_ids)
        self._reload_playlists(select_id=self._current_playlist_id)

    # ------------------------------------------------------------------
    # 右侧 DSP 控制台设置回调（即时生效）
    # ------------------------------------------------------------------
    def _on_target_bpm_changed(self, bpm: int) -> None:
        self.dm.set_setting("target_bpm", str(bpm))
        self.song_model.update_params(
            bpm,
            self._current_max_stretch(),
            self._current_smart_octave(),
            self._current_sync_lock(),
        )
        self._refresh_summary_and_meta()

    def _on_add_preset(self, bpm: int) -> None:
        try:
            self.dm.add_preset(bpm)
        except ValueError as exc:
            QMessageBox.warning(self, "预设无效", str(exc))
            return
        self.control_panel.set_presets(self.dm.list_presets())

    def _on_delete_preset(self, bpm: int) -> None:
        self.dm.delete_preset(bpm)
        self.control_panel.set_presets(self.dm.list_presets())

    def _on_sync_lock_changed(self, checked: bool) -> None:
        self.dm.set_setting("sync_lock", "1" if checked else "0")
        self.song_model.update_params(
            self._current_target_bpm(),
            self._current_max_stretch(),
            self._current_smart_octave(),
            checked,
        )
        self._refresh_summary_and_meta()

    def _on_pitch_comp_changed(self, checked: bool) -> None:
        self.dm.set_setting("pitch_compensation", "1" if checked else "0")
        self.top_bar.update_telemetry(checked, self._netease_logged_in)
        self._recompute_live_playback()

    def _on_smart_octave_changed(self, checked: bool) -> None:
        self.dm.set_setting("smart_octave", "1" if checked else "0")
        self.song_model.update_params(
            self._current_target_bpm(),
            self._current_max_stretch(),
            checked,
            self._current_sync_lock(),
        )
        self._refresh_summary_and_meta()

    def _on_max_stretch_changed(self, value: int) -> None:
        self.dm.set_setting("max_stretch", str(value))
        self.song_model.update_params(
            self._current_target_bpm(),
            value,
            self._current_smart_octave(),
            self._current_sync_lock(),
        )
        self._refresh_summary_and_meta()

    def _on_clamp_changed(self, checked: bool) -> None:
        self.dm.set_setting("clamp_over_limit", "1" if checked else "0")
        self._recompute_live_playback()

    def _on_manual_offset_changed(self, _offset: float) -> None:
        self._recompute_live_playback()

    # ------------------------------------------------------------------
    # 快捷键、窗口尺寸事件与退出清理
    # ------------------------------------------------------------------
    def keyPressEvent(self, event: QKeyEvent) -> None:
        focus = QApplication.focusWidget()
        in_text_input = isinstance(focus, QLineEdit)
        if not in_text_input:
            key = event.key()
            if key == Qt.Key_C:
                self.control_panel.nudge_offset(5.0)
                return
            if key == Qt.Key_X:
                self.control_panel.nudge_offset(-5.0)
                return
            if key == Qt.Key_Z:
                self.control_panel.reset_offset()
                return
            if key == Qt.Key_Space and focus is not None:
                self.player_bar.toggle_play()
                return
            if key == Qt.Key_Delete and self.center_stack.currentIndex() == 0:
                ids = self._selected_song_ids()
                if ids:
                    self._delete_songs_with_confirm(ids)
                return
        super().keyPressEvent(event)

    def showEvent(self, event: Any) -> None:
        super().showEvent(event)
        self._fit_columns()

    def resizeEvent(self, event: Any) -> None:
        super().resizeEvent(event)
        self._fit_columns()

    def closeEvent(self, event: Any) -> None:
        self._wiki_refresh_timer.stop()
        self.wiki_fetcher.stop()
        self.analysis_queue.stop()
        self.player_bar.stop()
        self.proxy.stop()
        super().closeEvent(event)
