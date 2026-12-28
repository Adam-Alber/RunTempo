"""后台 BPM 检测队列（优先网易云音乐百科）、云端歌单批量百科测速与网络任务调度器。"""

from __future__ import annotations

import itertools
import queue
import re
import threading
from pathlib import Path
from typing import Any, Callable

from PySide6.QtCore import QObject, Signal

import audio_engine
from music_sources.plugin_manager import PluginManager
from music_sources.stream_proxy import LocalStreamProxy

_SAFE_CACHE_RE = re.compile(r"[^A-Za-z0-9_.-]+")


class AnalysisQueue(QObject):
    """单工作线程排队检测本地库歌曲 BPM（网易云曲目优先读取官方音乐百科）。"""

    started = Signal(int)
    analyzed = Signal(int, float)
    failed = Signal(int, str)
    idle = Signal()
    cacheWritten = Signal()

    def __init__(
        self,
        plugin_manager: PluginManager,
        stream_proxy: LocalStreamProxy,
        cache_dir: str | Path,
        parent: QObject | None = None,
    ) -> None:
        super().__init__(parent)
        self._pm = plugin_manager
        self._proxy = stream_proxy
        self._cache_dir = Path(cache_dir)
        self._cache_dir.mkdir(parents=True, exist_ok=True)
        self._queue: queue.Queue[tuple[int, str, str, str] | None] = queue.Queue()
        self._pending_ids: set[int] = set()
        self._lock = threading.Lock()
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None

    def get_cache_dir(self) -> Path:
        with self._lock:
            return self._cache_dir

    def set_cache_dir(self, cache_dir: str | Path) -> Path:
        target = Path(cache_dir)
        target.mkdir(parents=True, exist_ok=True)
        with self._lock:
            self._cache_dir = target
        return target

    def _ensure_thread(self) -> None:
        if self._thread is None or not self._thread.is_alive():
            self._stop_event.clear()
            self._thread = threading.Thread(
                target=self._worker_loop, name="RunTempo-Analysis", daemon=True
            )
            self._thread.start()

    def enqueue(
        self,
        song_id: int,
        source_id: str,
        path: str,
        remote_id: str | None = None,
    ) -> None:
        with self._lock:
            if song_id in self._pending_ids:
                return
            self._pending_ids.add(song_id)
        self._ensure_thread()
        self._queue.put((song_id, source_id or "local", path, remote_id or ""))

    def has_pending(self) -> bool:
        with self._lock:
            return len(self._pending_ids) > 0

    def stop(self) -> None:
        self._stop_event.set()
        while True:
            try:
                self._queue.get_nowait()
            except queue.Empty:
                break
        with self._lock:
            self._pending_ids.clear()
        self._queue.put(None)

    def _worker_loop(self) -> None:
        while not self._stop_event.is_set():
            item = self._queue.get()
            if item is None:
                self._queue.task_done()
                break
            song_id, source_id, path, remote_id = item
            try:
                if self._stop_event.is_set():
                    break
                self.started.emit(song_id)

                if source_id == "local":
                    bpm = audio_engine.detect_bpm(path, allow_offset=True)
                else:
                    rid = remote_id or path.split("://", 1)[-1]
                    wiki_bpm = (
                        self._pm.get_song_bpm(rid) if source_id == "netease" else None
                    )
                    if wiki_bpm is not None:
                        bpm = wiki_bpm
                    else:
                        playback = self._pm.resolve_playback(source_id, rid)
                        if not playback.supports_auto_bpm:
                            raise ValueError(
                                "官方百科暂无 BPM 且该音频格式不支持自动测速，请双击手动填写"
                            )
                        safe_id = _SAFE_CACHE_RE.sub("_", rid)
                        cache_dir = self.get_cache_dir()
                        cache_dir.mkdir(parents=True, exist_ok=True)
                        cache_file = (
                            cache_dir / f"{source_id}_{safe_id}.{playback.ext}"
                        )
                        if not cache_file.is_file() or cache_file.stat().st_size == 0:
                            self._proxy.download_snippet(playback, cache_file)
                            self.cacheWritten.emit()
                        bpm = audio_engine.detect_bpm(cache_file, allow_offset=False)

                if not self._stop_event.is_set():
                    self.analyzed.emit(song_id, bpm)
            except Exception as exc:
                if not self._stop_event.is_set():
                    self.failed.emit(song_id, str(exc) or "BPM 检测失败")
            finally:
                with self._lock:
                    self._pending_ids.discard(song_id)
                    is_empty = len(self._pending_ids) == 0 and self._queue.empty()
                self._queue.task_done()
                if is_empty and not self._stop_event.is_set():
                    self.idle.emit()


class WikiBpmBatchFetcher(QObject):
    """多线程并发拉取网易云官方音乐百科 BPM（用于云端歌单自动补全，支持插队优先）。"""

    bpmResolved = Signal(str, float)
    bpmMissing = Signal(str)

    def __init__(
        self,
        plugin_manager: PluginManager,
        max_workers: int = 4,
        parent: QObject | None = None,
    ) -> None:
        super().__init__(parent)
        self._pm = plugin_manager
        self._max_workers = max_workers
        self._pq: queue.PriorityQueue[tuple[int, int, int, str, str] | None] = (
            queue.PriorityQueue()
        )
        self._counter = itertools.count()
        self._lock = threading.Lock()
        self._generation = 0
        self._enqueued_uris: set[str] = set()
        self._stop_event = threading.Event()
        self._threads: list[threading.Thread] = []

    def _ensure_workers(self) -> None:
        if any(t.is_alive() for t in self._threads):
            return
        self._stop_event.clear()
        self._threads = []
        for i in range(self._max_workers):
            t = threading.Thread(
                target=self._worker_loop, name=f"RunTempo-WikiBPM-{i}", daemon=True
            )
            t.start()
            self._threads.append(t)

    def clear(self) -> None:
        with self._lock:
            self._generation += 1
            self._enqueued_uris.clear()
        while True:
            try:
                self._pq.get_nowait()
                self._pq.task_done()
            except queue.Empty:
                break

    def enqueue_batch(self, items: list[tuple[str, str]]) -> None:
        if not items:
            return
        self._ensure_workers()
        with self._lock:
            gen = self._generation
            for uri, rid in items:
                if not uri or not rid or uri in self._enqueued_uris:
                    continue
                self._enqueued_uris.add(uri)
                self._pq.put((10, next(self._counter), gen, uri, rid))

    def prioritize(self, uri: str, remote_id: str) -> None:
        if not uri or not remote_id:
            return
        self._ensure_workers()
        with self._lock:
            gen = self._generation
            self._enqueued_uris.add(uri)
        self._pq.put((0, next(self._counter), gen, uri, remote_id))

    def stop(self) -> None:
        self._stop_event.set()
        self.clear()
        for _ in range(self._max_workers):
            self._pq.put((-1, next(self._counter), -1, "", ""))

    def _worker_loop(self) -> None:
        while not self._stop_event.is_set():
            item = self._pq.get()
            prio, _seq, gen, uri, rid = item
            if prio < 0:
                self._pq.task_done()
                break
            try:
                with self._lock:
                    if gen != self._generation or self._stop_event.is_set():
                        continue
                bpm = self._pm.get_song_bpm(rid)
                with self._lock:
                    if gen != self._generation or self._stop_event.is_set():
                        continue
                if bpm is not None:
                    self.bpmResolved.emit(uri, bpm)
                else:
                    self.bpmMissing.emit(uri)
            except Exception:
                with self._lock:
                    active = gen == self._generation and not self._stop_event.is_set()
                if active:
                    self.bpmMissing.emit(uri)
            finally:
                self._pq.task_done()


class OnlineTaskRunner(QObject):
    """在守护线程中执行一次性在线音源请求，并通过 Qt 信号安全回到主线程。"""

    taskFinished = Signal(int, object)
    taskFailed = Signal(int, str)

    def __init__(self, parent: QObject | None = None) -> None:
        super().__init__(parent)
        self._seq = 0
        self._lock = threading.Lock()

    def submit(self, fn: Callable[[], Any]) -> int:
        with self._lock:
            self._seq += 1
            task_id = self._seq

        def _run() -> None:
            try:
                res = fn()
                self.taskFinished.emit(task_id, res)
            except Exception as exc:
                self.taskFailed.emit(task_id, str(exc) or "网络请求失败")

        t = threading.Thread(
            target=_run, name=f"RunTempo-Net-{task_id}", daemon=True
        )
        t.start()
        return task_id
