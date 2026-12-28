"""RunTempo v2 · The Division / MYSTECH OS 战术视觉主题常量、QSS 与字体辅助。"""

from __future__ import annotations

import ctypes
from pathlib import Path

from PySide6.QtGui import QFont, QIcon
from PySide6.QtWidgets import QWidget

from runtime_paths import resource_dir

ASSETS = resource_dir() / "assets"

# ---------------------------------------------------------------------------
# Division UI Guide 6.1 & 6.2 标准色板
# ---------------------------------------------------------------------------
BG = "#090C10"
SURFACE = "#0F1319"
SURFACE_ALT = "#141A22"
HOVER = "#1A222C"
BORDER = "#242E3A"
BORDER_BRIGHT = "#364556"

TEXT = "#F4FFFF"                 # Guide 6.1 Warm White RGB(244, 255, 255)
TEXT_2 = "#9BA8B4"
MUTED = "#596675"

SHD_ORANGE = "#FF7F00"           # Guide 6.1 The Division Orange RGB(255, 127, 0)
SHD_ORANGE_HOVER = "#FF9924"
SHD_ORANGE_PRESSED = "#D96A00"
SHD_ORANGE_BG = "rgba(255, 127, 0, 0.14)"
ON_ORANGE = "#090C10"

HOSTILE_RED = "#FF3000"          # Guide 6.2 RGB(255, 48, 0)
HEALING_GREEN = "#8CC83C"        # Guide 6.2 RGB(140, 200, 60)
ALLIES_TEAL = "#47E6DC"          # Guide 6.2 RGB(71, 230, 220)
ALLIES_TEAL_BG = "rgba(71, 230, 220, 0.12)"

PLAYER_BG = "#0B0E12"

_CHEVRON_DOWN_SVG = (ASSETS / "chevron_down.svg").as_posix()
_CHECK_SVG = (ASSETS / "check.svg").as_posix()


def asset_icon(name: str) -> QIcon:
    """加载 assets 目录下的单色矢量图标。"""
    return QIcon(str(ASSETS / name))


def num_font(
    px: int,
    weight: QFont.Weight = QFont.DemiBold,
    spacing: float = 0.0,
) -> QFont:
    """返回技术/战术数值字体（Bahnschrift）。"""
    font = QFont("Bahnschrift")
    font.setPixelSize(px)
    font.setWeight(weight)
    if spacing:
        font.setLetterSpacing(QFont.AbsoluteSpacing, spacing)
    return font


def label_font(
    px: int = 11,
    weight: QFont.Weight = QFont.DemiBold,
    spacing: float = 1.5,
) -> QFont:
    """返回带字距的战术分区标题字体。"""
    font = QFont("Bahnschrift")
    font.setFamilies(["Bahnschrift", "Segoe UI", "Microsoft YaHei UI"])
    font.setPixelSize(px)
    font.setWeight(weight)
    if spacing:
        font.setLetterSpacing(QFont.AbsoluteSpacing, spacing)
    return font


def enable_dark_title_bar(widget: QWidget) -> None:
    """在 Windows 10/11 上启用暗色标题栏。"""
    try:
        hwnd = int(widget.winId())
        value = ctypes.c_int(1)
        ctypes.windll.dwmapi.DwmSetWindowAttribute(
            hwnd, 20, ctypes.byref(value), ctypes.sizeof(value)
        )
    except Exception:
        pass


QSS = f"""
QMainWindow, QDialog, QMessageBox, QInputDialog, #MainArea, #EmptyState,
#StreamingView, #PluginsView, #PluginScrollContents {{
    background: {BG};
    color: {TEXT};
    font-family: "Segoe UI", "Microsoft YaHei UI";
    font-size: 13px;
}}

QWidget {{
    color: {TEXT};
    font-family: "Segoe UI", "Microsoft YaHei UI";
    font-size: 13px;
}}

#TopBar {{
    background: {PLAYER_BG};
    border-bottom: 1px solid {BORDER};
}}

#Sidebar {{
    background: {SURFACE};
    border-right: 1px solid {BORDER};
}}

#ControlPanel {{
    background: {SURFACE};
    border-left: 1px solid {BORDER};
}}

#PlayerBar {{
    background: {PLAYER_BG};
    border-top: 1px solid {BORDER};
}}

#TopBar QLabel, #Sidebar QLabel, #ControlPanel QLabel, #PlayerBar QLabel,
#Sidebar QCheckBox, #ControlPanel QCheckBox {{
    background: transparent;
}}

#PageTitle {{
    font-size: 22px;
    font-weight: 700;
    color: {TEXT};
}}

#PageMeta {{
    color: {TEXT_2};
    font-size: 12px;
}}

#Hint {{
    font-size: 12px;
    color: {MUTED};
}}

#EmptyTitle {{
    font-size: 19px;
    font-weight: 600;
    color: {TEXT};
}}

QPushButton#NavTab {{
    background: transparent;
    border: none;
    border-bottom: 2px solid transparent;
    border-radius: 0px;
    padding: 0px 14px;
    min-height: 42px;
    color: {TEXT_2};
    font-weight: 600;
}}

QPushButton#NavTab:hover {{
    color: {TEXT};
    background: rgba(244, 255, 255, 0.04);
}}

QPushButton#NavTab:checked {{
    color: {SHD_ORANGE};
    border-bottom: 2px solid {SHD_ORANGE};
    background: rgba(255, 127, 0, 0.06);
}}

QPushButton {{
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    border-radius: 2px;
    padding: 6px 12px;
    color: {TEXT};
}}

QPushButton:hover {{
    background: {HOVER};
    border-color: {BORDER_BRIGHT};
}}

QPushButton:disabled {{
    color: {MUTED};
    background: {SURFACE};
    border-color: #1B222C;
}}

QPushButton#Primary {{
    background: {SHD_ORANGE};
    color: {ON_ORANGE};
    border: 1px solid {SHD_ORANGE};
    font-weight: 700;
}}

QPushButton#Primary:hover {{
    background: {SHD_ORANGE_HOVER};
    border-color: {SHD_ORANGE_HOVER};
}}

QPushButton#Primary:pressed {{
    background: {SHD_ORANGE_PRESSED};
    border-color: {SHD_ORANGE_PRESSED};
}}

QPushButton#Primary:disabled {{
    background: #3D2814;
    border-color: #3D2814;
    color: #826950;
}}

QPushButton#Ghost {{
    background: transparent;
    border: 1px solid {BORDER};
    color: {TEXT};
}}

QPushButton#Ghost:hover {{
    background: {SURFACE_ALT};
    border-color: {BORDER_BRIGHT};
}}

QPushButton#SmallIconBtn {{
    background: transparent;
    border: 1px solid {BORDER};
    border-radius: 2px;
    padding: 0px;
    color: {TEXT_2};
    font-size: 14px;
}}

QPushButton#SmallIconBtn:hover {{
    background: {HOVER};
    border-color: {SHD_ORANGE};
    color: {SHD_ORANGE};
}}

QPushButton#PresetChip, QPushButton#FilterChip, QPushButton#SourceTab {{
    border-radius: 2px;
    padding: 5px 10px;
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    color: {TEXT_2};
}}

QPushButton#PresetChip:hover, QPushButton#FilterChip:hover, QPushButton#SourceTab:hover {{
    border-color: {BORDER_BRIGHT};
    color: {TEXT};
}}

QPushButton#PresetChip:checked, QPushButton#SourceTab:checked {{
    background: {SHD_ORANGE};
    color: {ON_ORANGE};
    border-color: {SHD_ORANGE};
    font-weight: 700;
}}

QPushButton#FilterChip:checked {{
    background: {ALLIES_TEAL_BG};
    color: {ALLIES_TEAL};
    border-color: {ALLIES_TEAL};
    font-weight: 600;
}}

QPushButton#StepBtn {{
    border-radius: 2px;
    padding: 4px 0px;
    min-height: 28px;
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    color: {TEXT};
    font-weight: 600;
}}

QPushButton#StepBtn:hover {{
    background: {HOVER};
    border-color: {SHD_ORANGE};
    color: {SHD_ORANGE};
}}

QPushButton#PlayButton {{
    border-radius: 2px;
    min-width: 38px;
    max-width: 38px;
    min-height: 38px;
    max-height: 38px;
    padding: 0px;
    background: {SHD_ORANGE};
    color: {ON_ORANGE};
    border: none;
}}

QPushButton#PlayButton:hover {{
    background: {SHD_ORANGE_HOVER};
}}

QPushButton#PlayButton:pressed {{
    background: {SHD_ORANGE_PRESSED};
}}

QPushButton#PlayButton:disabled {{
    background: #3D2814;
}}

QPushButton#TransportIconBtn {{
    border-radius: 2px;
    min-width: 30px;
    max-width: 30px;
    min-height: 30px;
    max-height: 30px;
    padding: 0px;
    background: transparent;
    border: 1px solid {BORDER};
}}

QPushButton#TransportIconBtn:hover {{
    background: {SURFACE_ALT};
    border-color: {BORDER_BRIGHT};
}}

QPushButton#RowActionBtn {{
    padding: 3px 8px;
    font-size: 12px;
    border-radius: 2px;
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    color: {TEXT};
}}

QPushButton#RowActionBtn:hover {{
    border-color: {SHD_ORANGE};
    color: {SHD_ORANGE};
}}

QPushButton#RowPrimaryBtn {{
    padding: 3px 8px;
    font-size: 12px;
    border-radius: 2px;
    background: {SHD_ORANGE_BG};
    border: 1px solid {SHD_ORANGE};
    color: {SHD_ORANGE};
    font-weight: 600;
}}

QPushButton#RowPrimaryBtn:hover {{
    background: {SHD_ORANGE};
    color: {ON_ORANGE};
}}

QLineEdit, QComboBox {{
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    border-radius: 2px;
    padding: 6px 10px;
    color: {TEXT};
    selection-background-color: {SHD_ORANGE};
    selection-color: {ON_ORANGE};
}}

QLineEdit:focus, QComboBox:focus {{
    border-color: {SHD_ORANGE};
}}

QComboBox::drop-down {{
    border: none;
    width: 24px;
}}

QComboBox::down-arrow {{
    image: url("{_CHEVRON_DOWN_SVG}");
    width: 12px;
    height: 12px;
}}

QComboBox QAbstractItemView {{
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    color: {TEXT};
    selection-background-color: {HOVER};
    outline: 0;
}}

QSpinBox#HeroBpmSpin, QSpinBox#HeroBpmSpin QLineEdit {{
    background: transparent;
    border: none;
    color: {TEXT};
    font-family: "Bahnschrift";
    font-size: 54px;
    font-weight: 300;
    selection-background-color: {SHD_ORANGE_BG};
    selection-color: {SHD_ORANGE};
}}

QSpinBox#HeroBpmSpin:focus, QSpinBox#HeroBpmSpin QLineEdit:focus {{
    color: {SHD_ORANGE};
}}

QListWidget#PlaylistList {{
    background: transparent;
    border: none;
    outline: 0;
}}

QListWidget#PlaylistList::item {{
    padding: 8px 10px;
    border-radius: 2px;
    border-left: 3px solid transparent;
    color: {TEXT_2};
    margin: 1px 0;
}}

QListWidget#PlaylistList::item:hover {{
    background: {SURFACE_ALT};
    color: {TEXT};
}}

QListWidget#PlaylistList::item:selected {{
    background: {SHD_ORANGE_BG};
    border-left: 3px solid {SHD_ORANGE};
    color: {TEXT};
}}

QTableView, QTableWidget {{
    background: {BG};
    border: none;
    gridline-color: transparent;
    outline: 0;
    selection-background-color: {SHD_ORANGE_BG};
    selection-color: {TEXT};
}}

QTableView::item, QTableWidget::item {{
    border-bottom: 1px solid #151B23;
    padding-left: 6px;
}}

QTableView::item:selected, QTableWidget::item:selected {{
    background: {SHD_ORANGE_BG};
    color: {TEXT};
}}

QHeaderView {{
    background: {BG};
    border: none;
}}

QHeaderView::section {{
    background: {BG};
    color: {MUTED};
    border: none;
    border-bottom: 1px solid {BORDER};
    padding: 7px 6px;
    font-family: "Bahnschrift", "Segoe UI", "Microsoft YaHei UI";
    font-size: 11px;
    font-weight: 600;
}}

QSlider::groove:horizontal {{
    height: 3px;
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    border-radius: 1px;
}}

QSlider::sub-page:horizontal {{
    background: {SHD_ORANGE};
    border-radius: 1px;
}}

QSlider::handle:horizontal {{
    background: {TEXT};
    border: 1px solid {SHD_ORANGE};
    width: 10px;
    height: 14px;
    margin: -6px 0;
    border-radius: 1px;
}}

QCheckBox {{
    spacing: 10px;
    color: {TEXT};
}}

QCheckBox::indicator {{
    width: 16px;
    height: 16px;
    border-radius: 2px;
    border: 1px solid {BORDER_BRIGHT};
    background: {SURFACE_ALT};
}}

QCheckBox::indicator:checked {{
    background: {SHD_ORANGE};
    border-color: {SHD_ORANGE};
    image: url("{_CHECK_SVG}");
}}

QFrame#PluginCard {{
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    border-radius: 2px;
}}

QFrame#PluginCard[enabledCard="true"] {{
    border-left: 3px solid {ALLIES_TEAL};
}}

QFrame#PluginCard[enabledCard="false"] {{
    border-left: 3px solid {MUTED};
}}

QFrame#PluginCard QLabel {{
    background: transparent;
}}

QLabel#ErrorBanner {{
    background: rgba(255, 48, 0, 0.12);
    border: 1px solid {HOSTILE_RED};
    border-radius: 2px;
    padding: 8px 12px;
    color: {TEXT};
}}

QLabel#CoverThumb {{
    background: {SURFACE_ALT};
    border: 1px solid {BORDER};
    border-radius: 2px;
}}

QScrollArea {{
    background: {BG};
    border: none;
}}

QScrollBar:vertical {{
    background: transparent;
    width: 8px;
    margin: 0;
}}

QScrollBar::handle:vertical {{
    background: {BORDER_BRIGHT};
    border-radius: 2px;
    min-height: 30px;
}}

QScrollBar:horizontal {{
    background: transparent;
    height: 8px;
    margin: 0;
}}

QScrollBar::handle:horizontal {{
    background: {BORDER_BRIGHT};
    border-radius: 2px;
    min-width: 30px;
}}

QScrollBar::add-line, QScrollBar::sub-line {{
    height: 0;
    width: 0;
}}

QScrollBar::add-page, QScrollBar::sub-page {{
    background: transparent;
}}

QMenu {{
    background: {SURFACE_ALT};
    border: 1px solid {BORDER_BRIGHT};
    padding: 4px;
    color: {TEXT};
}}

QMenu::item {{
    padding: 6px 18px;
    border-radius: 2px;
}}

QMenu::item:selected {{
    background: {SHD_ORANGE_BG};
    color: {SHD_ORANGE};
}}

QToolTip {{
    background: {SURFACE_ALT};
    color: {TEXT};
    border: 1px solid {BORDER_BRIGHT};
    padding: 4px 8px;
}}
"""
