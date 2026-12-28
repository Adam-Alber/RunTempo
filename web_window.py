"""QWebEngineView + QWebChannel 主窗口宿主：挂载 BackendBridge 并加载 Rhine 风格 3D 透明玻璃前端。"""

from __future__ import annotations

from pathlib import Path

from PySide6.QtCore import Qt, QTimer, QUrl
from PySide6.QtGui import QColor, QPalette
from PySide6.QtWebChannel import QWebChannel
from PySide6.QtWebEngineCore import QWebEnginePage, QWebEngineSettings
from PySide6.QtWebEngineWidgets import QWebEngineView
from PySide6.QtWidgets import QMainWindow

from data_manager import DataManager
from runtime_paths import resource_dir
from web_bridge import BackendBridge

BG_HEX = "#080C14"


class WebMainWindow(QMainWindow):
    """RunTempo 3D 透明平面 UI 主窗口。"""

    def __init__(
        self,
        data_manager: DataManager,
        page_class: type[QWebEnginePage] | None = None,
    ) -> None:
        super().__init__()
        self.setWindowTitle("RunTempo · 3D Cadence Archive")
        self.resize(1380, 860)
        self.setMinimumSize(1080, 700)

        # 避免启动阶段出现白色闪烁
        pal = self.palette()
        pal.setColor(QPalette.Window, QColor(BG_HEX))
        self.setPalette(pal)
        self.setAutoFillBackground(True)

        self.view = QWebEngineView(self)
        if page_class is not None:
            self.view.setPage(page_class(self.view))
        self.view.setContextMenuPolicy(Qt.NoContextMenu)

        page = self.view.page()
        page.setBackgroundColor(QColor(BG_HEX))

        settings = page.settings()
        settings.setAttribute(
            QWebEngineSettings.WebAttribute.LocalContentCanAccessRemoteUrls, True
        )
        settings.setAttribute(
            QWebEngineSettings.WebAttribute.LocalContentCanAccessFileUrls, True
        )
        settings.setAttribute(QWebEngineSettings.WebAttribute.WebGLEnabled, True)
        settings.setAttribute(
            QWebEngineSettings.WebAttribute.Accelerated2dCanvasEnabled, True
        )
        settings.setAttribute(
            QWebEngineSettings.WebAttribute.LocalStorageEnabled, True
        )
        settings.setAttribute(
            QWebEngineSettings.WebAttribute.PlaybackRequiresUserGesture, False
        )

        self.channel = QWebChannel(page)
        self.bridge = BackendBridge(
            data_manager=data_manager,
            parent_widget=self,
            parent=self,
        )
        self.channel.registerObject("backend", self.bridge)
        page.setWebChannel(self.channel)

        self.setCentralWidget(self.view)

        self._shown_once = False
        index_path = resource_dir() / "web_ui" / "index.html"
        self.view.load(QUrl.fromLocalFile(str(index_path)))

    def show_when_ready(self, timeout_ms: int = 500) -> None:
        """等待首帧网页加载完成后再显示窗口，消除冷启动黑白闪屏。"""
        def _reveal(*_args) -> None:
            if not self._shown_once:
                self._shown_once = True
                self.show()

        self.view.loadFinished.connect(_reveal)
        QTimer.singleShot(timeout_ms, _reveal)

    def closeEvent(self, event) -> None:  # type: ignore[override]
        self.bridge.shutdown()
        super().closeEvent(event)
