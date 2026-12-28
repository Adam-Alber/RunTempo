"""本地 HTTP 流媒体代理服务器，负责请求头注入、Range 透传与测速片段下载。"""

from __future__ import annotations

import secrets
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import requests
from requests.adapters import HTTPAdapter

from music_sources.base import PlaybackInfo

_MIME_BY_EXT = {
    "mp3": "audio/mpeg",
    "wav": "audio/wav",
    "flac": "audio/flac",
    "ogg": "audio/ogg",
    "m4a": "audio/mp4",
    "m4s": "audio/mp4",
    "aac": "audio/aac",
}


class LocalStreamProxy:
    """绑定 127.0.0.1 的轻量流媒体中继代理，使 QMediaPlayer 支持带 Referer/Cookie 的音频流。"""

    def __init__(self) -> None:
        self._routes: dict[str, PlaybackInfo] = {}
        self._lock = threading.Lock()
        self._http = requests.Session()
        adapter = HTTPAdapter(pool_connections=16, pool_maxsize=32)
        self._http.mount("http://", adapter)
        self._http.mount("https://", adapter)
        self._server: ThreadingHTTPServer | None = None
        self._thread: threading.Thread | None = None
        self._start_server()

    def _start_server(self) -> None:
        proxy = self

        class _ProxyHandler(BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, format: str, *args: object) -> None:  # noqa: A002
                return

            def do_HEAD(self) -> None:
                self._relay(send_body=False)

            def do_GET(self) -> None:
                self._relay(send_body=True)

            def _relay(self, send_body: bool) -> None:
                path_part = self.path.split("?", 1)[0].lstrip("/")
                segments = path_part.split("/")
                if len(segments) != 2 or segments[0] != "stream":
                    self.send_error(404, "Not Found")
                    return
                token = segments[1].split(".", 1)[0]
                playback = proxy.lookup(token)
                if playback is None:
                    self.send_error(404, "Stream token expired")
                    return

                req_headers = dict(playback.headers)
                range_hdr = self.headers.get("Range")
                if range_hdr:
                    req_headers["Range"] = range_hdr

                method = "GET" if send_body else "HEAD"
                resp: requests.Response | None = None
                try:
                    resp = proxy._http.request(
                        method,
                        playback.url,
                        headers=req_headers,
                        stream=True,
                        timeout=15,
                        allow_redirects=True,
                    )
                    status = resp.status_code
                    if status >= 400:
                        self.send_error(status, f"Upstream returned {status}")
                        return

                    self.send_response(status)
                    content_type = resp.headers.get("Content-Type") or _MIME_BY_EXT.get(
                        playback.ext.lower(), "application/octet-stream"
                    )
                    self.send_header("Content-Type", content_type)
                    for hdr in ("Content-Length", "Content-Range", "Accept-Ranges"):
                        val = resp.headers.get(hdr)
                        if val:
                            self.send_header(hdr, val)
                    if "Accept-Ranges" not in resp.headers:
                        self.send_header("Accept-Ranges", "bytes")
                    self.send_header("Connection", "close")
                    self.end_headers()

                    if send_body:
                        for chunk in resp.iter_content(chunk_size=32768):
                            if not chunk:
                                continue
                            try:
                                self.wfile.write(chunk)
                            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, OSError):
                                break
                except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                    pass
                except Exception as exc:
                    try:
                        self.send_error(502, str(exc))
                    except Exception:
                        pass
                finally:
                    if resp is not None:
                        resp.close()

        self._server = ThreadingHTTPServer(("127.0.0.1", 0), _ProxyHandler)
        self._server.daemon_threads = True
        self._thread = threading.Thread(
            target=self._server.serve_forever,
            name="RunTempo-StreamProxy",
            daemon=True,
        )
        self._thread.start()

    @property
    def port(self) -> int:
        assert self._server is not None
        return int(self._server.server_address[1])

    def register(self, playback: PlaybackInfo) -> str:
        token = secrets.token_urlsafe(12)
        with self._lock:
            if len(self._routes) > 128:
                oldest = next(iter(self._routes))
                self._routes.pop(oldest, None)
            self._routes[token] = playback
        ext = (playback.ext or "mp3").lstrip(".").lower()
        return f"http://127.0.0.1:{self.port}/stream/{token}.{ext}"

    def lookup(self, token: str) -> PlaybackInfo | None:
        with self._lock:
            return self._routes.get(token)

    def download_snippet(
        self, playback: PlaybackInfo, dest_path: Path, max_bytes: int | None = None
    ) -> Path:
        """下载在线音频前段片段到本地缓存，供 librosa 进行 BPM 分析。"""
        dest = Path(dest_path)
        dest.parent.mkdir(parents=True, exist_ok=True)
        if max_bytes is None:
            max_bytes = (
                8 * 1024 * 1024
                if playback.ext.lower() in ("wav", "flac")
                else 2 * 1024 * 1024
            )

        with self._http.get(
            playback.url,
            headers=dict(playback.headers),
            stream=True,
            timeout=15,
            allow_redirects=True,
        ) as resp:
            resp.raise_for_status()
            written = 0
            with dest.open("wb") as fp:
                for chunk in resp.iter_content(chunk_size=65536):
                    if not chunk:
                        continue
                    remaining = max_bytes - written
                    if remaining <= 0:
                        break
                    if len(chunk) > remaining:
                        fp.write(chunk[:remaining])
                        written += remaining
                        break
                    fp.write(chunk)
                    written += len(chunk)
        return dest

    def stop(self) -> None:
        if self._server is not None:
            self._server.shutdown()
            self._server.server_close()
            self._server = None
        self._http.close()
