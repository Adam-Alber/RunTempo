"""多音源插件管理器、本地流媒体代理、网易云协议加密与 BackendBridge 单元测试。"""

from __future__ import annotations

import json
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest.mock import MagicMock, patch

import requests
from PySide6.QtWidgets import QApplication

from data_manager import DataManager
from music_sources.base import PlaybackInfo
from music_sources.plugin_manager import PluginManager
from music_sources.providers.netease_crypto import eapi_encrypt, weapi_encrypt
from music_sources.providers.netease_plugin import (
    NetEasePlugin,
    extract_playlist_id,
    extract_wiki_bpm,
)
from music_sources.stream_proxy import LocalStreamProxy
from web_bridge import BackendBridge


class TestMusicSources(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp_dir = tempfile.TemporaryDirectory()
        self.tmp_path = Path(self.tmp_dir.name)
        self.dm = DataManager(self.tmp_path / "test.db")
        self.pm = PluginManager(self.dm, self.tmp_path / "ext_plugins")

    def tearDown(self) -> None:
        self.dm.close()
        self.tmp_dir.cleanup()

    def test_plugin_manager_builtin_and_persistence(self) -> None:
        ids = [p.manifest.id for p in self.pm.list_plugins()]
        self.assertEqual(ids, ["local", "netease"])

        self.pm.save_credentials("netease", {"cookie": "MUSIC_U=xyz"})
        pm2 = PluginManager(self.dm, self.tmp_path / "ext_plugins")
        self.assertEqual(pm2.get_credentials("netease"), {"cookie": "MUSIC_U=xyz"})

    def test_url_extractors_and_wiki_bpm(self) -> None:
        self.assertEqual(extract_playlist_id("3778678"), "3778678")
        self.assertEqual(
            extract_playlist_id("https://music.163.com/#/playlist?id=2884035"),
            "2884035",
        )
        with self.assertRaises(ValueError):
            extract_playlist_id("not-a-playlist")

        payload = {
            "code": 200,
            "data": {
                "blocks": [
                    {
                        "code": "SONG_PLAY_ABOUT_MUSIC_ENCYCLOPEDIA",
                        "creatives": [
                            {
                                "creativeType": "bpm",
                                "uiElement": {
                                    "mainTitle": {"title": "BPM"},
                                    "textLinks": [{"text": "64"}],
                                },
                            }
                        ],
                    }
                ]
            },
        }
        self.assertEqual(extract_wiki_bpm(payload), 64.0)
        self.assertIsNone(extract_wiki_bpm({"code": 200, "data": {"blocks": []}}))
        self.assertIsNone(
            extract_wiki_bpm(
                {
                    "creativeType": "bpm",
                    "uiElement": {"textLinks": [{"text": "999"}]},
                }
            )
        )

    def test_netease_crypto_output_format(self) -> None:
        w = weapi_encrypt({"id": 123, "csrf_token": ""})
        self.assertIn("params", w)
        self.assertIn("encSecKey", w)
        self.assertEqual(len(w["encSecKey"]), 256)
        self.assertTrue(all(ch in "0123456789abcdef" for ch in w["encSecKey"]))

        e1 = eapi_encrypt("/api/song/enhance/player/url/v1", {"ids": "[123]"})
        e2 = eapi_encrypt("/api/song/enhance/player/url/v1", {"ids": "[123]"})
        self.assertEqual(e1, e2)
        self.assertTrue(e1["params"].isupper())
        self.assertEqual(len(e1["params"]) % 32, 0)

    def test_netease_batch_playlist_520_tracks(self) -> None:
        ne = NetEasePlugin()
        track_ids = [{"id": 1000 + i} for i in range(520)]
        detail_calls: list[list[int]] = []

        def fake_post_weapi(path: str, data: dict):
            if path == "v6/playlist/detail":
                return (
                    {
                        "code": 200,
                        "playlist": {
                            "name": "我的 520 首跑步歌单",
                            "trackIds": track_ids,
                            "tracks": [],
                        },
                    },
                    MagicMock(),
                )
            if path == "v3/song/detail":
                batch = [x["id"] for x in json.loads(data["c"])]
                detail_calls.append(batch)
                # 故意倒序返回，验证 import_playlist 能按 trackIds 原顺序恢复
                songs = [
                    {
                        "id": tid,
                        "name": f"Track {tid}",
                        "ar": [{"name": "Artist"}],
                        "al": {"name": "Album", "picUrl": "https://p.example/a.jpg"},
                        "dt": 180000,
                    }
                    for tid in reversed(batch)
                ]
                return ({"code": 200, "songs": songs}, MagicMock())
            raise AssertionError(f"Unexpected path {path}")

        with patch.object(ne, "_post_weapi", side_effect=fake_post_weapi):
            name, tracks = ne.import_playlist("999999")

        self.assertEqual(name, "我的 520 首跑步歌单")
        self.assertEqual(len(detail_calls), 2)
        self.assertEqual(len(detail_calls[0]), 400)
        self.assertEqual(len(detail_calls[1]), 120)
        self.assertEqual(len(tracks), 520)
        self.assertEqual(tracks[0].remote_id, "1000")
        self.assertEqual(tracks[-1].remote_id, "1519")

    def test_netease_qr_poll_mapping(self) -> None:
        ne = NetEasePlugin()

        for code, expected_status in (
            (800, "expired"),
            (801, "waiting"),
            (802, "confirming"),
        ):
            mock_resp = MagicMock()
            mock_resp.cookies.get_dict.return_value = {}
            with patch.object(
                ne,
                "_post_weapi",
                return_value=({"code": code, "nickname": "Tester"}, mock_resp),
            ):
                res = ne.qr_login_poll("key1")
                self.assertEqual(res["status"], expected_status)

        mock_resp_ok = MagicMock()
        mock_resp_ok.cookies.get_dict.return_value = {
            "MUSIC_U": "secret_token",
            "__csrf": "csrf_tok",
        }
        with (
            patch.object(
                ne, "_post_weapi", return_value=({"code": 803}, mock_resp_ok)
            ),
            patch.object(
                ne,
                "get_account_info",
                return_value={
                    "logged_in": True,
                    "uid": 42,
                    "nickname": "RunnerVIP",
                    "avatar_url": "https://img/a.jpg",
                    "vip_type": 11,
                },
            ),
        ):
            res_ok = ne.qr_login_poll("key1")
            self.assertEqual(res_ok["status"], "success")
            self.assertIn("MUSIC_U=secret_token", res_ok["cookie"])
            self.assertEqual(res_ok["nickname"], "RunnerVIP")
            self.assertEqual(res_ok["vip_type"], 11)

    def test_backend_bridge_state_and_rate(self) -> None:
        _app = QApplication.instance() or QApplication([])
        proxy = LocalStreamProxy()
        bridge = BackendBridge(
            self.dm,
            self.pm,
            proxy,
            default_cache_dir=self.tmp_path / "default_cache",
        )
        try:
            pid = self.dm.list_playlists()[0]["id"]
            self.dm.set_cached_bpm("netease://100", 170.0, source="wiki")
            self.dm.add_songs(
                pid,
                [
                    {
                        "path": "netease://100",
                        "title": "Pace Track",
                        "artist": "NetEase Artist",
                        "duration": 180.0,
                        "bpm": 170.0,
                        "status": "ready",
                        "source_id": "netease",
                        "remote_id": "100",
                    }
                ],
            )
            bridge.selectLocalPlaylist(pid)
            bridge.setTargetBpm(187)
            tracks_data = bridge.build_tracks_dict()
            self.assertEqual(len(tracks_data["tracks"]), 1)
            self.assertAlmostEqual(tracks_data["tracks"][0]["stretch_rate"], 1.1, places=3)

            state = bridge.build_state_dict()
            self.assertEqual(state["target_bpm"], 187)
            self.assertTrue(state["pitch_comp"])

            init_payload = json.loads(bridge.getInitialState())
            self.assertIn("state", init_payload)
            self.assertIn("playlists", init_payload)
            self.assertIn("tracks", init_payload)
            self.assertIn("account", init_payload)
        finally:
            bridge.shutdown()

    def test_local_stream_proxy_headers_range_and_snippet(self) -> None:
        payload = b"0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        seen_headers: list[dict[str, str]] = []

        class _OriginHandler(BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: object) -> None:  # noqa: A002
                return

            def do_GET(self) -> None:
                seen_headers.append(
                    {
                        "referer": self.headers.get("Referer", ""),
                        "range": self.headers.get("Range", ""),
                    }
                )
                rng = self.headers.get("Range", "")
                if rng.startswith("bytes="):
                    start_s, end_s = rng.replace("bytes=", "").split("-")
                    start = int(start_s)
                    end = int(end_s) if end_s else len(payload) - 1
                    chunk = payload[start : end + 1]
                    self.send_response(206)
                    self.send_header("Content-Type", "audio/mpeg")
                    self.send_header("Content-Length", str(len(chunk)))
                    self.send_header(
                        "Content-Range", f"bytes {start}-{end}/{len(payload)}"
                    )
                    self.end_headers()
                    self.wfile.write(chunk)
                else:
                    self.send_response(200)
                    self.send_header("Content-Type", "audio/mpeg")
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)

        origin = ThreadingHTTPServer(("127.0.0.1", 0), _OriginHandler)
        t = threading.Thread(target=origin.serve_forever, daemon=True)
        t.start()
        proxy = LocalStreamProxy()
        try:
            pb = PlaybackInfo(
                url=f"http://127.0.0.1:{origin.server_address[1]}/audio.mp3",
                headers={"Referer": "https://www.bilibili.com"},
                ext="mp3",
            )
            stream_url = proxy.register(pb)

            r1 = requests.get(stream_url, timeout=5)
            self.assertEqual(r1.status_code, 200)
            self.assertEqual(r1.content, payload)

            r2 = requests.get(stream_url, headers={"Range": "bytes=10-15"}, timeout=5)
            self.assertEqual(r2.status_code, 206)
            self.assertEqual(r2.content, b"ABCDEF")

            self.assertEqual(seen_headers[0]["referer"], "https://www.bilibili.com")
            self.assertEqual(seen_headers[1]["range"], "bytes=10-15")

            snippet = proxy.download_snippet(
                pb, self.tmp_path / "snip.mp3", max_bytes=12
            )
            self.assertEqual(snippet.read_bytes(), payload[:12])
        finally:
            proxy.stop()
            origin.shutdown()
            origin.server_close()

    def test_netease_home_recommendations_logged_in_and_anon(self) -> None:
        ne = NetEasePlugin()

        def fake_anon(path: str, data: dict):
            if path == "personalized/playlist":
                return (
                    {
                        "code": 200,
                        "result": [
                            {
                                "id": 101,
                                "name": "夜跑能量站",
                                "picUrl": "https://img/p101.jpg",
                                "playCount": 123456,
                                "trackCount": 42,
                                "copywriter": "高燃 180 BPM",
                            }
                        ],
                    },
                    MagicMock(),
                )
            if path == "personalized/newsong":
                return (
                    {
                        "code": 200,
                        "result": [
                            {
                                "id": 501,
                                "picUrl": "https://img/s501.jpg",
                                "copywriter": "编辑推荐",
                                "song": {
                                    "id": 501,
                                    "name": "Run Fast",
                                    "duration": 210000,
                                    "artists": [{"name": "Runner"}],
                                    "album": {"name": "Pace EP"},
                                },
                            }
                        ],
                    },
                    MagicMock(),
                )
            return ({"code": 200, "playlists": []}, MagicMock())

        with patch.object(ne, "_post_weapi", side_effect=fake_anon):
            rec_anon = ne.get_home_recommendations(playlist_limit=6, song_limit=6)
        self.assertFalse(rec_anon["is_personalized"])
        self.assertEqual(len(rec_anon["playlists"]), 1)
        self.assertEqual(rec_anon["playlists"][0]["id"], "101")
        self.assertEqual(rec_anon["playlists"][0]["tag"], "首页推荐")
        self.assertEqual(len(rec_anon["songs"]), 1)
        self.assertEqual(rec_anon["songs"][0]["title"], "Run Fast")
        self.assertEqual(rec_anon["songs"][0]["cover_url"], "https://img/s501.jpg")

        # Simulate logged-in daily personalized recommendations
        ne.configure({"cookie": "MUSIC_U=token_abc"})

        def fake_auth(path: str, data: dict):
            if path == "v1/discovery/recommend/resource":
                return (
                    {
                        "code": 200,
                        "recommend": [
                            {
                                "id": 202,
                                "name": "今日定制跑表",
                                "picUrl": "https://img/p202.jpg",
                                "playcount": 88000,
                                "trackCount": 30,
                                "copywriter": "根据你常听推荐",
                                "creator": {"nickname": "官方雷达"},
                            }
                        ],
                    },
                    MagicMock(),
                )
            if path == "v3/discovery/recommend/songs":
                return (
                    {
                        "code": 200,
                        "data": {
                            "dailySongs": [
                                {
                                    "id": 909,
                                    "name": "Daily Pace",
                                    "ar": [{"name": "Synth"}],
                                    "al": {"name": "Daily", "picUrl": "https://img/s909.jpg"},
                                    "dt": 195000,
                                    "reason": "超 80% 跑者收藏",
                                }
                            ]
                        },
                    },
                    MagicMock(),
                )
            return fake_anon(path, data)

        with patch.object(ne, "_post_weapi", side_effect=fake_auth):
            rec_auth = ne.get_home_recommendations(playlist_limit=6, song_limit=6)
        self.assertTrue(rec_auth["is_personalized"])
        self.assertEqual(rec_auth["playlists"][0]["id"], "202")
        self.assertEqual(rec_auth["playlists"][0]["tag"], "每日推荐")
        self.assertEqual(len(rec_auth["playlists"]), 2)
        self.assertEqual(rec_auth["songs"][0]["title"], "Daily Pace")
        self.assertEqual(rec_auth["songs"][0]["recommend_reason"], "超 80% 跑者收藏")

    def test_cache_directory_management_and_safety(self) -> None:
        _app = QApplication.instance() or QApplication([])
        proxy = LocalStreamProxy()
        bridge = BackendBridge(
            self.dm,
            self.pm,
            proxy,
            default_cache_dir=self.tmp_path / "default_cache",
        )
        try:
            cache_a = self.tmp_path / "cache_a"
            cache_b = self.tmp_path / "cache_b"
            outside_file = self.tmp_path / "outside_secret.txt"
            outside_file.write_bytes(b"KEEP_ME")

            bridge.setCacheDirPath(str(cache_a))
            self.assertEqual(Path(bridge.build_cache_info_dict()["cache_dir"]), cache_a.resolve())
            self.assertEqual(bridge.analysis_queue.get_cache_dir(), cache_a.resolve())

            (cache_a / "netease_1001.mp3").write_bytes(b"a" * 2048)
            (cache_a / "netease_1002.mp3").write_bytes(b"b" * 4096)
            (cache_a / "netease_1003.flac").write_bytes(b"c" * 8192)

            info = json.loads(bridge.getCacheInfo())
            self.assertEqual(info["file_count"], 3)
            self.assertEqual(info["total_bytes"], 2048 + 4096 + 8192)

            # Path traversal attempt must NOT delete outside files
            bridge.deleteCacheFiles(json.dumps(["../outside_secret.txt", "netease_1001.mp3"]))
            self.assertTrue(outside_file.is_file())
            self.assertFalse((cache_a / "netease_1001.mp3").exists())
            self.assertEqual(bridge.build_cache_info_dict()["file_count"], 2)

            # Keep-only retains specified file and removes others
            bridge.keepOnlyCacheFiles(json.dumps(["netease_1003.flac"]))
            remaining = [f["name"] for f in bridge.build_cache_info_dict()["files"]]
            self.assertEqual(remaining, ["netease_1003.flac"])

            # Switching directory migrates existing cache files
            bridge.setCacheDirPath(str(cache_b))
            self.assertTrue((cache_b / "netease_1003.flac").is_file())
            self.assertFalse((cache_a / "netease_1003.flac").exists())

            # Policy setting & clear all
            bridge.setCachePolicy(256, False)
            info2 = bridge.build_cache_info_dict()
            self.assertEqual(info2["max_mb"], 256)
            self.assertFalse(info2["auto_clean"])

            self.dm.set_cached_bpm("netease://99", 172.0)
            self.assertEqual(bridge.build_cache_info_dict()["bpm_cache_count"], 1)
            bridge.clearBpmCache()
            self.assertEqual(bridge.build_cache_info_dict()["bpm_cache_count"], 0)

            bridge.clearAllAudioCache()
            self.assertEqual(bridge.build_cache_info_dict()["file_count"], 0)
        finally:
            bridge.shutdown()


if __name__ == "__main__":
    unittest.main()
