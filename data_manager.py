"""SQLite 数据持久化与歌单/曲目/预设/插件配置管理模块（无 Qt 依赖）。"""

from __future__ import annotations

import json
import sqlite3
from datetime import datetime
from pathlib import Path
from typing import Any

STATUS_PENDING = "pending"
STATUS_ANALYZING = "analyzing"
STATUS_READY = "ready"
STATUS_ERROR = "error"

STATUS_LABELS = {
    STATUS_PENDING: "待检测",
    STATUS_ANALYZING: "检测中",
    STATUS_READY: "已就绪",
    STATUS_ERROR: "失败",
}

DEFAULT_PLAYLIST_NAME = "我的跑步歌单"
DEFAULT_PRESETS = (160, 170, 175, 180, 185)
DEFAULT_SETTINGS = {
    "target_bpm": "180",
    "max_stretch": "25",
    "smart_octave": "1",
    "sync_lock": "1",
    "pitch_compensation": "1",
    "clamp_over_limit": "0",
    "volume": "85",
    "play_mode": "list_loop",
    "cache_dir": "",
    "cache_max_mb": "512",
    "cache_auto_clean": "1",
}

_SONG_UPDATE_WHITELIST = {
    "title",
    "artist",
    "album",
    "bpm",
    "detected_bpm",
    "status",
    "duration",
    "cover_url",
}


def _now_iso() -> str:
    return datetime.now().isoformat(timespec="seconds")


class DataManager:
    """封装 RunTempo 应用的全部 SQLite CRUD 操作。"""

    def __init__(self, db_path: str | Path) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(str(self.db_path))
        self._conn.row_factory = sqlite3.Row
        self._conn.execute("PRAGMA foreign_keys = ON")
        self._init_schema()
        self._migrate_schema()
        self._seed_defaults()

    def close(self) -> None:
        """关闭数据库连接。"""
        if self._conn is not None:
            self._conn.close()
            self._conn = None

    def _init_schema(self) -> None:
        with self._conn:
            self._conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS playlists (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT UNIQUE NOT NULL,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS songs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    playlist_id INTEGER NOT NULL
                        REFERENCES playlists(id) ON DELETE CASCADE,
                    path TEXT NOT NULL,
                    title TEXT,
                    artist TEXT,
                    duration REAL,
                    detected_bpm REAL,
                    bpm REAL,
                    status TEXT NOT NULL DEFAULT 'pending',
                    added_at TEXT NOT NULL,
                    source_id TEXT NOT NULL DEFAULT 'local',
                    remote_id TEXT,
                    album TEXT,
                    cover_url TEXT,
                    UNIQUE(playlist_id, path)
                );

                CREATE TABLE IF NOT EXISTS presets (
                    bpm INTEGER PRIMARY KEY
                );

                CREATE TABLE IF NOT EXISTS settings (
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS bpm_cache (
                    uri TEXT PRIMARY KEY,
                    bpm REAL NOT NULL,
                    source TEXT NOT NULL DEFAULT 'wiki',
                    updated_at TEXT NOT NULL
                );
                """
            )

    def _migrate_schema(self) -> None:
        """兼容旧版数据库结构，自动补全 v2 新增字段。"""
        cols = {
            r["name"]
            for r in self._conn.execute("PRAGMA table_info(songs)").fetchall()
        }
        migrations = [
            ("source_id", "TEXT NOT NULL DEFAULT 'local'"),
            ("remote_id", "TEXT"),
            ("album", "TEXT"),
            ("cover_url", "TEXT"),
        ]
        with self._conn:
            for col_name, col_def in migrations:
                if col_name not in cols:
                    self._conn.execute(
                        f"ALTER TABLE songs ADD COLUMN {col_name} {col_def}"
                    )

    def _seed_defaults(self) -> None:
        with self._conn:
            row = self._conn.execute("SELECT COUNT(*) AS cnt FROM playlists").fetchone()
            if row["cnt"] == 0:
                self._conn.execute(
                    "INSERT INTO playlists (name, created_at) VALUES (?, ?)",
                    (DEFAULT_PLAYLIST_NAME, _now_iso()),
                )

            self._conn.execute(
                "UPDATE songs SET status = ? WHERE status = ?",
                (STATUS_PENDING, STATUS_ANALYZING),
            )

            preset_cnt = self._conn.execute(
                "SELECT COUNT(*) AS cnt FROM presets"
            ).fetchone()["cnt"]
            if preset_cnt == 0:
                self._conn.executemany(
                    "INSERT INTO presets (bpm) VALUES (?)",
                    [(b,) for b in DEFAULT_PRESETS],
                )

            for key, value in DEFAULT_SETTINGS.items():
                self._conn.execute(
                    "INSERT OR IGNORE INTO settings (key, value) VALUES (?, ?)",
                    (key, value),
                )

    # ------------------------------------------------------------------
    # 歌单管理
    # ------------------------------------------------------------------
    def list_playlists(self) -> list[dict[str, Any]]:
        rows = self._conn.execute(
            """
            SELECT p.id, p.name, p.created_at, COUNT(s.id) AS song_count
            FROM playlists p
            LEFT JOIN songs s ON s.playlist_id = p.id
            GROUP BY p.id
            ORDER BY p.id ASC
            """
        ).fetchall()
        return [dict(r) for r in rows]

    def create_playlist(self, name: str) -> int:
        clean = (name or "").strip()
        if not clean:
            raise ValueError("歌单名称不能为空")
        try:
            with self._conn:
                cur = self._conn.execute(
                    "INSERT INTO playlists (name, created_at) VALUES (?, ?)",
                    (clean, _now_iso()),
                )
                return int(cur.lastrowid)
        except sqlite3.IntegrityError as exc:
            raise ValueError(f"歌单“{clean}”已存在") from exc

    def rename_playlist(self, playlist_id: int, name: str) -> None:
        clean = (name or "").strip()
        if not clean:
            raise ValueError("歌单名称不能为空")
        try:
            with self._conn:
                cur = self._conn.execute(
                    "UPDATE playlists SET name = ? WHERE id = ?",
                    (clean, playlist_id),
                )
                if cur.rowcount == 0:
                    raise ValueError("歌单不存在")
        except sqlite3.IntegrityError as exc:
            raise ValueError(f"歌单“{clean}”已存在") from exc

    def delete_playlist(self, playlist_id: int) -> None:
        with self._conn:
            self._conn.execute("DELETE FROM playlists WHERE id = ?", (playlist_id,))

    # ------------------------------------------------------------------
    # 歌曲管理
    # ------------------------------------------------------------------
    def add_songs(self, playlist_id: int, items: list[dict[str, Any]]) -> list[int]:
        """批量添加歌曲到指定歌单，自动跳过重复路径，返回新插入的歌曲 ID 列表。"""
        new_ids: list[int] = []
        now = _now_iso()
        with self._conn:
            for item in items:
                path = str(item["path"])
                title = item.get("title") or Path(path).stem
                artist = item.get("artist") or "未知艺术家"
                duration = item.get("duration")
                detected_bpm = item.get("detected_bpm")
                bpm = item.get("bpm")
                status = item.get("status", STATUS_PENDING)
                source_id = str(item.get("source_id") or "local")
                remote_id = item.get("remote_id")
                album = item.get("album") or ""
                cover_url = item.get("cover_url") or ""
                cur = self._conn.execute(
                    """
                    INSERT OR IGNORE INTO songs
                        (playlist_id, path, title, artist, duration,
                         detected_bpm, bpm, status, added_at,
                         source_id, remote_id, album, cover_url)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        playlist_id,
                        path,
                        title,
                        artist,
                        duration,
                        detected_bpm,
                        bpm,
                        status,
                        now,
                        source_id,
                        remote_id,
                        album,
                        cover_url,
                    ),
                )
                if cur.rowcount > 0 and cur.lastrowid is not None:
                    new_ids.append(int(cur.lastrowid))
        return new_ids

    def list_songs(
        self, playlist_id: int, keyword: str = "", source_id: str = ""
    ) -> list[dict[str, Any]]:
        kw = (keyword or "").strip()
        src = (source_id or "").strip()
        clauses = ["playlist_id = ?"]
        params: list[Any] = [playlist_id]
        if src:
            clauses.append("source_id = ?")
            params.append(src)
        if kw:
            pattern = f"%{kw}%"
            clauses.append("(title LIKE ? OR artist LIKE ? OR COALESCE(album, '') LIKE ?)")
            params.extend([pattern, pattern, pattern])
        where_sql = " AND ".join(clauses)
        rows = self._conn.execute(
            f"SELECT * FROM songs WHERE {where_sql} ORDER BY id ASC", params
        ).fetchall()
        return [dict(r) for r in rows]

    def get_song(self, song_id: int) -> dict[str, Any] | None:
        row = self._conn.execute(
            "SELECT * FROM songs WHERE id = ?", (song_id,)
        ).fetchone()
        return dict(row) if row is not None else None

    def update_song(self, song_id: int, **fields: Any) -> None:
        if not fields:
            return
        invalid_keys = set(fields.keys()) - _SONG_UPDATE_WHITELIST
        if invalid_keys:
            raise ValueError(f"不允许更新的字段: {', '.join(sorted(invalid_keys))}")

        clean_fields = dict(fields)
        if "bpm" in clean_fields and clean_fields["bpm"] is not None:
            try:
                bpm_val = float(clean_fields["bpm"])
            except (TypeError, ValueError) as exc:
                raise ValueError("BPM 必须为有效数字") from exc
            if not (40.0 <= bpm_val <= 250.0):
                raise ValueError("BPM 必须在 40 到 250 之间")
            clean_fields["bpm"] = round(bpm_val, 1)

        if "title" in clean_fields and clean_fields["title"] is not None:
            title_val = str(clean_fields["title"]).strip()
            if not title_val:
                raise ValueError("歌曲名称不能为空")
            clean_fields["title"] = title_val

        if "artist" in clean_fields and clean_fields["artist"] is not None:
            clean_fields["artist"] = str(clean_fields["artist"]).strip() or "未知艺术家"

        assignments = ", ".join(f"{k} = ?" for k in clean_fields.keys())
        values = list(clean_fields.values()) + [song_id]
        with self._conn:
            self._conn.execute(
                f"UPDATE songs SET {assignments} WHERE id = ?", values
            )

    def delete_songs(self, song_ids: list[int]) -> None:
        if not song_ids:
            return
        placeholders = ", ".join("?" for _ in song_ids)
        with self._conn:
            self._conn.execute(
                f"DELETE FROM songs WHERE id IN ({placeholders})", list(song_ids)
            )

    def songs_needing_analysis(self) -> list[dict[str, Any]]:
        rows = self._conn.execute(
            """
            SELECT * FROM songs
            WHERE status IN (?, ?) OR (bpm IS NULL AND status != ?)
            ORDER BY id ASC
            """,
            (STATUS_PENDING, STATUS_ANALYZING, STATUS_ERROR),
        ).fetchall()
        return [dict(r) for r in rows]

    # ------------------------------------------------------------------
    # BPM 预设管理
    # ------------------------------------------------------------------
    def list_presets(self) -> list[int]:
        rows = self._conn.execute(
            "SELECT bpm FROM presets ORDER BY bpm ASC"
        ).fetchall()
        return [int(r["bpm"]) for r in rows]

    def add_preset(self, bpm: int) -> None:
        try:
            bpm_int = int(bpm)
        except (TypeError, ValueError) as exc:
            raise ValueError("预设步频必须为整数") from exc
        if not (100 <= bpm_int <= 240):
            raise ValueError("预设步频必须在 100 到 240 之间")
        with self._conn:
            self._conn.execute(
                "INSERT OR IGNORE INTO presets (bpm) VALUES (?)", (bpm_int,)
            )

    def delete_preset(self, bpm: int) -> None:
        with self._conn:
            self._conn.execute("DELETE FROM presets WHERE bpm = ?", (int(bpm),))

    # ------------------------------------------------------------------
    # 应用设置与插件凭据
    # ------------------------------------------------------------------
    def get_setting(self, key: str, default: str | None = None) -> str:
        row = self._conn.execute(
            "SELECT value FROM settings WHERE key = ?", (key,)
        ).fetchone()
        if row is not None:
            return str(row["value"])
        if default is not None:
            return default
        return DEFAULT_SETTINGS.get(key, "")

    def set_setting(self, key: str, value: Any) -> None:
        with self._conn:
            self._conn.execute(
                """
                INSERT INTO settings (key, value) VALUES (?, ?)
                ON CONFLICT(key) DO UPDATE SET value = excluded.value
                """,
                (key, str(value)),
            )

    def get_plugin_credentials(self, plugin_id: str) -> dict[str, str]:
        raw = self.get_setting(f"cred_{plugin_id}", "")
        if not raw:
            return {}
        try:
            data = json.loads(raw)
            if isinstance(data, dict):
                return {str(k): str(v) for k, v in data.items() if v is not None}
        except json.JSONDecodeError:
            pass
        return {}

    def set_plugin_credentials(self, plugin_id: str, creds: dict[str, str]) -> None:
        cleaned = {str(k): str(v) for k, v in creds.items() if str(v).strip()}
        self.set_setting(
            f"cred_{plugin_id}", json.dumps(cleaned, ensure_ascii=False)
        )

    # ------------------------------------------------------------------
    # 官方 / 历史 BPM 缓存（用于云端歌单秒级匹配）
    # ------------------------------------------------------------------
    def get_cached_bpm(self, uri: str) -> float | None:
        row = self._conn.execute(
            "SELECT bpm FROM bpm_cache WHERE uri = ?", (str(uri),)
        ).fetchone()
        return float(row["bpm"]) if row is not None else None

    def get_cached_bpms(self, uris: list[str]) -> dict[str, float]:
        if not uris:
            return {}
        result: dict[str, float] = {}
        chunk_size = 500
        for start in range(0, len(uris), chunk_size):
            chunk = [str(u) for u in uris[start : start + chunk_size]]
            placeholders = ", ".join("?" for _ in chunk)
            rows = self._conn.execute(
                f"SELECT uri, bpm FROM bpm_cache WHERE uri IN ({placeholders})",
                chunk,
            ).fetchall()
            for r in rows:
                result[str(r["uri"])] = float(r["bpm"])
        return result

    def set_cached_bpm(self, uri: str, bpm: float, source: str = "wiki") -> None:
        val = round(float(bpm), 1)
        if not (30.0 <= val <= 260.0):
            return
        with self._conn:
            self._conn.execute(
                """
                INSERT INTO bpm_cache (uri, bpm, source, updated_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(uri) DO UPDATE SET
                    bpm = excluded.bpm,
                    source = excluded.source,
                    updated_at = excluded.updated_at
                """,
                (str(uri), val, str(source), _now_iso()),
            )

    def get_bpm_cache_stats(self) -> dict[str, Any]:
        """返回 BPM 缓存记录数与 SQLite 数据库文件占用字节数。"""
        row = self._conn.execute("SELECT COUNT(*) AS cnt FROM bpm_cache").fetchone()
        cnt = int(row["cnt"]) if row is not None else 0
        try:
            db_size = self.db_path.stat().st_size if self.db_path.is_file() else 0
        except OSError:
            db_size = 0
        return {
            "count": cnt,
            "db_size_bytes": int(db_size),
            "db_path": str(self.db_path),
        }

    def clear_bpm_cache(self) -> int:
        """清空历史与官方百科 BPM 缓存表，返回清除条数。"""
        with self._conn:
            cur = self._conn.execute("DELETE FROM bpm_cache")
            return int(cur.rowcount or 0)
