"""DataManager v2 单元测试（含多音源字段、筛选、插件凭据与旧库迁移）。"""

from __future__ import annotations

import sqlite3
import tempfile
import unittest
from pathlib import Path

from data_manager import DataManager


class TestDataManager(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp_dir = tempfile.TemporaryDirectory()
        self.db_path = Path(self.tmp_dir.name) / "test.db"
        self.dm = DataManager(self.db_path)

    def tearDown(self) -> None:
        self.dm.close()
        self.tmp_dir.cleanup()

    def test_default_seed(self) -> None:
        pls = self.dm.list_playlists()
        self.assertEqual(len(pls), 1)
        self.assertEqual(pls[0]["name"], "我的跑步歌单")
        self.assertEqual(self.dm.list_presets(), [160, 170, 175, 180, 185])
        self.assertEqual(self.dm.get_setting("target_bpm"), "180")
        self.assertEqual(self.dm.get_setting("sync_lock"), "1")
        self.assertEqual(self.dm.get_setting("pitch_compensation"), "1")

    def test_playlist_crud_and_cascade_delete(self) -> None:
        pid = self.dm.create_playlist("  周末长距离  ")
        pls = self.dm.list_playlists()
        self.assertEqual(len(pls), 2)
        self.assertTrue(any(p["id"] == pid and p["name"] == "周末长距离" for p in pls))

        with self.assertRaises(ValueError):
            self.dm.create_playlist("周末长距离")
        with self.assertRaises(ValueError):
            self.dm.create_playlist("   ")

        self.dm.rename_playlist(pid, "间歇跑")
        with self.assertRaises(ValueError):
            self.dm.rename_playlist(pid, "我的跑步歌单")

        ids = self.dm.add_songs(
            pid,
            [
                {"path": "C:/music/a.mp3", "title": "Song A", "artist": "Artist A", "duration": 200.0},
                {"path": "msr://953931", "title": "MSR Track", "artist": "塞壬唱片", "duration": 180.0, "source_id": "msr", "remote_id": "953931"},
            ],
        )
        self.assertEqual(len(ids), 2)
        self.assertEqual(len(self.dm.list_songs(pid)), 2)

        self.dm.delete_playlist(pid)
        self.assertEqual(len(self.dm.list_songs(pid)), 0)
        self.assertIsNone(self.dm.get_song(ids[0]))

    def test_source_filter_and_keyword_search(self) -> None:
        pid = self.dm.list_playlists()[0]["id"]
        self.dm.add_songs(
            pid,
            [
                {
                    "path": "C:/m/1.mp3",
                    "title": "夜跑节拍",
                    "artist": "Synth Runner",
                    "album": "Night Run",
                    "duration": 185.0,
                    "source_id": "local",
                },
                {
                    "path": "msr://1001",
                    "title": "Operation Blade",
                    "artist": "塞壬唱片-MSR",
                    "album": "Crisis Contract",
                    "duration": 210.0,
                    "source_id": "msr",
                    "remote_id": "1001",
                },
                {
                    "path": "netease://2002",
                    "title": "起风了",
                    "artist": "周深",
                    "album": "Single",
                    "duration": 240.0,
                    "source_id": "netease",
                    "remote_id": "2002",
                },
            ],
        )
        self.assertEqual(len(self.dm.list_songs(pid, source_id="msr")), 1)
        self.assertEqual(len(self.dm.list_songs(pid, source_id="local")), 1)
        self.assertEqual(len(self.dm.list_songs(pid, keyword="Crisis")), 1)
        self.assertEqual(len(self.dm.list_songs(pid, keyword="周深")), 1)

    def test_update_song_and_plugin_credentials(self) -> None:
        pid = self.dm.list_playlists()[0]["id"]
        sid = self.dm.add_songs(
            pid, [{"path": "C:/m/x.mp3", "title": "Track X", "artist": "Art", "duration": 150.0}]
        )[0]
        self.dm.update_song(sid, bpm=174.6, status="ready")
        song = self.dm.get_song(sid)
        self.assertIsNotNone(song)
        self.assertEqual(song["bpm"], 174.6)

        with self.assertRaises(ValueError):
            self.dm.update_song(sid, bpm=39.9)
        with self.assertRaises(ValueError):
            self.dm.update_song(sid, bpm=250.1)

        self.dm.set_plugin_credentials("netease", {"cookie": "MUSIC_U=abc"})
        self.assertEqual(
            self.dm.get_plugin_credentials("netease"), {"cookie": "MUSIC_U=abc"}
        )

    def test_legacy_db_migration(self) -> None:
        legacy_db = Path(self.tmp_dir.name) / "legacy.db"
        conn = sqlite3.connect(str(legacy_db))
        conn.executescript(
            """
            CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE NOT NULL, created_at TEXT NOT NULL);
            CREATE TABLE songs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                playlist_id INTEGER NOT NULL,
                path TEXT NOT NULL,
                title TEXT,
                artist TEXT,
                duration REAL,
                detected_bpm REAL,
                bpm REAL,
                status TEXT NOT NULL DEFAULT 'pending',
                added_at TEXT NOT NULL,
                UNIQUE(playlist_id, path)
            );
            INSERT INTO playlists (name, created_at) VALUES ('旧歌单', '2026-01-01T00:00:00');
            INSERT INTO songs (playlist_id, path, title, artist, added_at) VALUES (1, 'C:/old.mp3', 'Old Song', 'Old Art', '2026-01-01T00:00:00');
            """
        )
        conn.close()

        migrated = DataManager(legacy_db)
        songs = migrated.list_songs(1)
        self.assertEqual(len(songs), 1)
        self.assertEqual(songs[0]["source_id"], "local")
        migrated.close()

    def test_bpm_cache(self) -> None:
        self.assertIsNone(self.dm.get_cached_bpm("netease://21393095"))
        self.dm.set_cached_bpm("netease://21393095", 64.0, source="wiki")
        self.dm.set_cached_bpm("netease://1330348068", 75.0, source="wiki")
        # Out-of-range values (<30 or >260) should be ignored
        self.dm.set_cached_bpm("netease://invalid_low", 12.0, source="wiki")
        self.dm.set_cached_bpm("netease://invalid_high", 320.0, source="wiki")

        self.assertEqual(self.dm.get_cached_bpm("netease://21393095"), 64.0)
        self.assertIsNone(self.dm.get_cached_bpm("netease://invalid_low"))
        self.assertIsNone(self.dm.get_cached_bpm("netease://invalid_high"))

        batch = self.dm.get_cached_bpms(
            ["netease://21393095", "netease://1330348068", "netease://missing"]
        )
        self.assertEqual(
            batch,
            {"netease://21393095": 64.0, "netease://1330348068": 75.0},
        )
        self.assertEqual(self.dm.get_cached_bpms([]), {})

        stats = self.dm.get_bpm_cache_stats()
        self.assertEqual(stats["count"], 2)
        self.assertGreater(stats["db_size_bytes"], 0)

        removed = self.dm.clear_bpm_cache()
        self.assertEqual(removed, 2)
        self.assertEqual(self.dm.get_bpm_cache_stats()["count"], 0)
        self.assertEqual(self.dm.get_setting("cache_max_mb"), "512")
        self.assertEqual(self.dm.get_setting("cache_auto_clean"), "1")


if __name__ == "__main__":
    unittest.main()
