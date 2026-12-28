"""RunTempo 桌面应用入口（QWebEngineView + QWebChannel 3D 透明平面 UI）。"""

from __future__ import annotations

import os
import sys
from pathlib import Path


def _configure_webengine_env() -> None:
    """在创建 QApplication 前配置 RHI 与 Chromium 标志，修复 Windows 双显卡闪屏并防止最小化节拍器降频。"""
    os.environ.setdefault("QSG_RHI_BACKEND", "d3d11")
    os.environ.setdefault("QT_ANGLE_PLATFORM", "d3d11")
    flags = (
        "--disable-direct-composition "
        "--disable-background-timer-throttling "
        "--disable-renderer-backgrounding "
        "--disable-features=CalculateNativeWinOcclusion,SkiaGraphite,"
        "DCompTripleBufferRootSwapChain,DirectCompositionUseNV12DecodeSwapChain"
    )
    if os.environ.get("RUNTEMPO_SW_RENDER") == "1":
        flags += " --disable-gpu"
    os.environ.setdefault("QTWEBENGINE_CHROMIUM_FLAGS", flags)


_configure_webengine_env()

from PySide6.QtGui import QColor, QPalette  # noqa: E402
from PySide6.QtWidgets import QApplication  # noqa: E402

from data_manager import DataManager  # noqa: E402
from runtime_paths import app_data_root  # noqa: E402
from web_window import WebMainWindow  # noqa: E402


def _apply_dark_palette(app: QApplication) -> None:
    """为原生文件对话框等系统窗口提供深色协调调色板。"""
    pal = QPalette()
    pal.setColor(QPalette.Window, QColor("#0B101B"))
    pal.setColor(QPalette.WindowText, QColor("#F2F5FA"))
    pal.setColor(QPalette.Base, QColor("#0E1523"))
    pal.setColor(QPalette.AlternateBase, QColor("#151E2E"))
    pal.setColor(QPalette.Text, QColor("#F2F5FA"))
    pal.setColor(QPalette.Button, QColor("#182233"))
    pal.setColor(QPalette.ButtonText, QColor("#F2F5FA"))
    pal.setColor(QPalette.Highlight, QColor("#E5BC5B"))
    pal.setColor(QPalette.HighlightedText, QColor("#0B101B"))
    app.setPalette(pal)


def main() -> int:
    app = QApplication(sys.argv)
    app.setStyle("Fusion")
    app.setApplicationName("RunTempo")
    _apply_dark_palette(app)

    db_path = app_data_root() / "data" / "runtempo.db"
    dm = DataManager(db_path)
    window = WebMainWindow(dm)
    window.show_when_ready()

    code = app.exec()
    dm.close()
    return code


if __name__ == "__main__":
    raise SystemExit(main())
