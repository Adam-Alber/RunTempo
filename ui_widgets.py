"""The Division / MYSTECH OS 战术风格自定义 QPainter 控件集合。"""

from __future__ import annotations

from PySide6.QtCore import QRectF, Qt, QTimer, Signal
from PySide6.QtGui import QColor, QPaintEvent, QPainter, QPen, QWheelEvent
from PySide6.QtWidgets import (
    QFrame,
    QHBoxLayout,
    QLabel,
    QSpinBox,
    QVBoxLayout,
    QWidget,
)

from ui_theme import (
    ALLIES_TEAL,
    BORDER,
    HEALING_GREEN,
    HOSTILE_RED,
    MUTED,
    SHD_ORANGE,
    TEXT,
    TEXT_2,
    label_font,
    num_font,
)


class SectionTitleWidget(QWidget):
    """Division 风格分区标题：左侧橙色竖条 + 标题文本 + 下方双微方块 ▪ ▪。"""

    def __init__(
        self,
        title: str,
        right_widget: QWidget | None = None,
        parent: QWidget | None = None,
    ) -> None:
        super().__init__(parent)
        root = QVBoxLayout(self)
        root.setContentsMargins(0, 0, 0, 0)
        root.setSpacing(4)

        top = QHBoxLayout()
        top.setContentsMargins(0, 0, 0, 0)
        top.setSpacing(8)

        bar = QLabel()
        bar.setFixedSize(3, 13)
        bar.setStyleSheet(f"background: {SHD_ORANGE};")

        lbl = QLabel(title)
        lbl.setFont(label_font(11, spacing=1.5))
        lbl.setStyleSheet(f"color: {TEXT_2}; background: transparent;")

        top.addWidget(bar, 0, Qt.AlignVCenter)
        top.addWidget(lbl, 0, Qt.AlignVCenter)
        top.addStretch(1)
        if right_widget is not None:
            top.addWidget(right_widget, 0, Qt.AlignVCenter)

        dots = QHBoxLayout()
        dots.setContentsMargins(0, 0, 0, 0)
        dots.setSpacing(3)
        sq1 = QLabel()
        sq1.setFixedSize(4, 4)
        sq1.setStyleSheet(f"background: {TEXT};")
        sq2 = QLabel()
        sq2.setFixedSize(4, 4)
        sq2.setStyleSheet(f"background: {SHD_ORANGE};")
        dots.addWidget(sq1)
        dots.addWidget(sq2)
        dots.addStretch(1)

        root.addLayout(top)
        root.addLayout(dots)


class SHDCadenceRingWidget(QWidget):
    """The Division SHD 腕表圆环风格的步频控制与节拍脉冲仪表。"""

    targetBpmChanged = Signal(int)

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setFixedHeight(182)
        self._target_bpm = 180
        self._pulse_active = False

        layout = QVBoxLayout(self)
        layout.setContentsMargins(0, 20, 0, 16)
        layout.setSpacing(0)
        layout.setAlignment(Qt.AlignCenter)

        self.bpm_spin = QSpinBox()
        self.bpm_spin.setObjectName("HeroBpmSpin")
        self.bpm_spin.setRange(120, 220)
        self.bpm_spin.setValue(180)
        self.bpm_spin.setButtonSymbols(QSpinBox.NoButtons)
        self.bpm_spin.setAlignment(Qt.AlignCenter)
        self.bpm_spin.setKeyboardTracking(False)
        self.bpm_spin.setFixedSize(124, 58)
        self.bpm_spin.valueChanged.connect(self._on_spin_changed)

        self.spm_label = QLabel("SPM")
        self.spm_label.setAlignment(Qt.AlignCenter)
        self.spm_label.setFont(num_font(11, spacing=3.0))
        self.spm_label.setStyleSheet(f"color: {TEXT_2}; background: transparent;")

        self.rate_badge = QLabel("STANDBY")
        self.rate_badge.setAlignment(Qt.AlignCenter)
        self.rate_badge.setFont(num_font(11, spacing=1.0))
        self.rate_badge.setStyleSheet(f"color: {MUTED}; background: transparent;")

        layout.addStretch(1)
        layout.addWidget(self.bpm_spin, 0, Qt.AlignCenter)
        layout.addWidget(self.spm_label, 0, Qt.AlignCenter)
        layout.addSpacing(4)
        layout.addWidget(self.rate_badge, 0, Qt.AlignCenter)
        layout.addStretch(1)

        self._pulse_timer = QTimer(self)
        self._pulse_timer.timeout.connect(self._trigger_pulse)
        self._pulse_off_timer = QTimer(self)
        self._pulse_off_timer.setSingleShot(True)
        self._pulse_off_timer.timeout.connect(self._end_pulse)
        self._update_pulse_interval(180)

    def _update_pulse_interval(self, bpm: int) -> None:
        interval = max(200, int(round(60000.0 / max(1, bpm))))
        self._pulse_timer.start(interval)

    def _trigger_pulse(self) -> None:
        self._pulse_active = True
        self.update()
        self._pulse_off_timer.start(110)

    def _end_pulse(self) -> None:
        self._pulse_active = False
        self.update()

    def _on_spin_changed(self, value: int) -> None:
        self._target_bpm = int(value)
        self._update_pulse_interval(self._target_bpm)
        self.update()
        self.targetBpmChanged.emit(self._target_bpm)

    def set_target_bpm(self, bpm: int) -> None:
        self.bpm_spin.blockSignals(True)
        self.bpm_spin.setValue(int(bpm))
        self.bpm_spin.blockSignals(False)
        self._target_bpm = int(bpm)
        self._update_pulse_interval(self._target_bpm)
        self.update()

    def target_bpm(self) -> int:
        return self._target_bpm

    def set_rate_status(
        self, rate: float, sync_lock: bool, over_limit: bool = False, has_song: bool = False
    ) -> None:
        if not has_song:
            text = "STANDBY"
            color = MUTED
        elif not sync_lock:
            text = f"MANUAL ×{rate:.3f}" if abs(rate - 1.0) >= 0.002 else "SYNC OFF"
            color = ALLIES_TEAL if abs(rate - 1.0) >= 0.002 else MUTED
        elif over_limit:
            text = f"LIMIT ×{rate:.3f}"
            color = HOSTILE_RED
        else:
            pct = abs(rate - 1.0) * 100.0
            color = HEALING_GREEN if pct <= 10.0 else SHD_ORANGE
            text = f"LIVE ×{rate:.3f}"
        self.rate_badge.setText(text)
        self.rate_badge.setStyleSheet(f"color: {color}; background: transparent;")

    def wheelEvent(self, event: QWheelEvent) -> None:
        delta = event.angleDelta().y()
        if delta > 0:
            self.bpm_spin.setValue(self.bpm_spin.value() + 1)
        elif delta < 0:
            self.bpm_spin.setValue(self.bpm_spin.value() - 1)
        event.accept()

    def paintEvent(self, event: QPaintEvent) -> None:  # noqa: ARG002
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing, True)

        w = float(self.width())
        h = float(self.height())
        cx = w / 2.0
        cy = h / 2.0

        # 四角战术 L 型准星括号
        bracket = 10.0
        margin = 6.0
        p.setPen(QPen(QColor(244, 255, 255, 58), 1.0))
        # Top-left
        p.drawLine(margin, margin, margin + bracket, margin)
        p.drawLine(margin, margin, margin, margin + bracket)
        # Top-right
        p.drawLine(w - margin - bracket, margin, w - margin, margin)
        p.drawLine(w - margin, margin, w - margin, margin + bracket)
        # Bottom-left
        p.drawLine(margin, h - margin, margin + bracket, h - margin)
        p.drawLine(margin, h - margin - bracket, margin, h - margin)
        # Bottom-right
        p.drawLine(w - margin - bracket, h - margin, w - margin, h - margin)
        p.drawLine(w - margin, h - margin - bracket, w - margin, h - margin)

        # 节拍脉冲细环（无发光）
        pulse_r = 81.0
        pulse_color = (
            QColor(SHD_ORANGE)
            if self._pulse_active
            else QColor(255, 127, 0, 44)
        )
        p.setPen(QPen(pulse_color, 1.5))
        p.drawEllipse(QRectF(cx - pulse_r, cy - pulse_r, pulse_r * 2, pulse_r * 2))

        # 60 刻度线圆环
        import math

        for i in range(60):
            ang = math.radians(i * 6.0 - 90.0)
            is_major = (i % 5) == 0
            r_in = 69.0 if is_major else 72.0
            r_out = 76.0
            tick_col = QColor(155, 168, 180, 120 if is_major else 55)
            p.setPen(QPen(tick_col, 1.2 if is_major else 1.0))
            p.drawLine(
                cx + r_in * math.cos(ang),
                cy + r_in * math.sin(ang),
                cx + r_out * math.cos(ang),
                cy + r_out * math.sin(ang),
            )

        # SHD 橙色弧线轨道（背景灰轨 + 橙色进度弧）
        arc_r = 64.0
        arc_rect = QRectF(cx - arc_r, cy - arc_r, arc_r * 2, arc_r * 2)
        start_deg = 215.0  # Qt 角度从 3 点钟逆时针计
        total_sweep = -250.0  # 顺时针 250 度

        track_pen = QPen(QColor(BORDER), 4.0)
        track_pen.setCapStyle(Qt.FlatCap)
        p.setPen(track_pen)
        p.drawArc(arc_rect, int(start_deg * 16), int(total_sweep * 16))

        ratio = max(0.0, min(1.0, (self._target_bpm - 120) / 100.0))
        active_sweep = total_sweep * ratio
        active_pen = QPen(QColor(SHD_ORANGE), 4.5)
        active_pen.setCapStyle(Qt.FlatCap)
        p.setPen(active_pen)
        p.drawArc(arc_rect, int(start_deg * 16), int(active_sweep * 16))

        # 弧线末端 5x5 方形节点
        end_deg = start_deg + active_sweep
        end_rad = math.radians(end_deg)
        nx = cx + arc_r * math.cos(end_rad)
        ny = cy - arc_r * math.sin(end_rad)
        p.setPen(Qt.NoPen)
        p.setBrush(QColor(SHD_ORANGE))
        p.drawRect(QRectF(nx - 2.5, ny - 2.5, 5.0, 5.0))


class DivisionDropZoneFrame(QFrame):
    """空歌单状态下的战术虚线拖放框：直角括弧 + 中轴准星。"""

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.setObjectName("DropZone")

    def paintEvent(self, event: QPaintEvent) -> None:  # noqa: ARG002
        p = QPainter(self)
        rect = self.rect().adjusted(2, 2, -3, -3)

        dash_pen = QPen(QColor(BORDER), 1.0, Qt.DashLine)
        p.setPen(dash_pen)
        p.drawRect(rect)

        leg = 14
        x1, y1, x2, y2 = rect.left(), rect.top(), rect.right(), rect.bottom()

        # 左上 / 右下为 SHD 橙色直角括号
        p.setPen(QPen(QColor(SHD_ORANGE), 2.0))
        p.drawLine(x1, y1, x1 + leg, y1)
        p.drawLine(x1, y1, x1, y1 + leg)
        p.drawLine(x2 - leg, y2, x2, y2)
        p.drawLine(x2, y2 - leg, x2, y2)

        # 右上 / 左下为 Warm White 直角括号
        p.setPen(QPen(QColor(TEXT), 1.5))
        p.drawLine(x2 - leg, y1, x2, y1)
        p.drawLine(x2, y1, x2, y1 + leg)
        p.drawLine(x1, y2 - leg, x1, y2)
        p.drawLine(x1, y2, x1 + leg, y2)

        # 四边中点微准星
        mx, my = (x1 + x2) // 2, (y1 + y2) // 2
        p.setPen(QPen(QColor(MUTED), 1.0))
        p.drawLine(mx, y1 - 2, mx, y1 + 4)
        p.drawLine(mx, y2 - 4, mx, y2 + 2)
        p.drawLine(x1 - 2, my, x1 + 4, my)
        p.drawLine(x2 - 4, my, x2 + 2, my)
