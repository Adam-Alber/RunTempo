package com.runtempo.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.runtempo.android.model.PlaylistItem
import com.runtempo.android.model.TrackItem
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class RunTempoDatabase(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val dbFile: File = context.getDatabasePath(DB_NAME)
    private val gson = Gson()

    companion object {
        const val DB_NAME = "runtempo_android.db"
        const val DB_VERSION = 2
        const val DEFAULT_PLAYLIST_NAME = "我的跑步歌单"
        val DEFAULT_PRESETS = listOf(160, 170, 175, 180, 185)
        private val ISO_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

        val DEFAULT_SETTINGS = mapOf(
            "target_bpm" to "180",
            "max_stretch" to "25",
            "smart_octave" to "1",
            "sync_lock" to "1",
            "pitch_compensation" to "1",
            "clamp_over_limit" to "0",
            "volume" to "85",
            "play_mode" to "list_loop",
            "cache_location" to "internal",
            "cache_max_mb" to "512",
            "cache_auto_clean" to "1",
            "fx_preset" to "flat",
            "dynamic_flow" to "1",
            "theme_mode" to "dark",
            "netease_quality" to "exhigh",
            "accent_preset" to "salt_blue",
            "lyric_font_size" to "20",
            "lyric_align_center" to "1",
            "show_lyric_translation" to "1",
            "show_lyric_romaji" to "0",
            "fade_in_out" to "1",
            "scan_min_duration_sec" to "15",
            "eq_custom_bands" to "0,0,0,0,0",
            "fx_bass" to "0",
            "fx_virtualizer" to "0",
            "fx_loudness" to "0",
            "fx_reverb" to "0",
            "floating_lyrics_enabled" to "0",
            "sleep_stop_after_current" to "0"
        )
    }

    init {
        seedDefaults(writableDatabase)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        if (!db.isReadOnly) {
            db.enableWriteAheadLogging()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT UNIQUE NOT NULL,
                created_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS songs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                playlist_id INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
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
                format TEXT,
                local_path TEXT,
                UNIQUE(playlist_id, path)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS presets (bpm INTEGER PRIMARY KEY)")
        db.execSQL("CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS bpm_cache (
                uri TEXT PRIMARY KEY,
                bpm REAL NOT NULL,
                source TEXT NOT NULL DEFAULT 'wiki',
                updated_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        createV2TablesAndIndexes(db)
        seedDefaults(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createV2TablesAndIndexes(db)
            seedDefaults(db)
        }
    }

    private fun createV2TablesAndIndexes(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_playlist_id ON songs(playlist_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_path ON songs(path)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorites (
                path TEXT PRIMARY KEY,
                added_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS play_history (
                path TEXT PRIMARY KEY,
                track_json TEXT NOT NULL,
                played_at TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS folder_blacklist (
                folder_path TEXT PRIMARY KEY
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS search_history (
                keyword TEXT PRIMARY KEY,
                searched_at TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun nowIso(): String = LocalDateTime.now().format(ISO_FORMATTER)

    private fun seedDefaults(db: SQLiteDatabase) {
        db.rawQuery("SELECT COUNT(*) FROM playlists", null).use { c ->
            if (c.moveToFirst() && c.getInt(0) == 0) {
                val cv = ContentValues().apply {
                    put("name", DEFAULT_PLAYLIST_NAME)
                    put("created_at", nowIso())
                }
                db.insert("playlists", null, cv)
            }
        }
        db.rawQuery("SELECT COUNT(*) FROM presets", null).use { c ->
            if (c.moveToFirst() && c.getInt(0) == 0) {
                for (bpm in DEFAULT_PRESETS) {
                    val cv = ContentValues().apply { put("bpm", bpm) }
                    db.insertWithOnConflict("presets", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
        }
        for ((k, v) in DEFAULT_SETTINGS) {
            val cv = ContentValues().apply {
                put("key", k)
                put("value", v)
            }
            db.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    // ---- Settings & Credentials ----
    @Synchronized
    fun getSetting(key: String, default: String? = null): String {
        readableDatabase.rawQuery("SELECT value FROM settings WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return default ?: DEFAULT_SETTINGS[key] ?: ""
    }

    @Synchronized
    fun setSetting(key: String, value: Any) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value.toString())
        }
        writableDatabase.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun getPluginCookie(pluginId: String = "netease"): String {
        val raw = getSetting("cred_$pluginId", "")
        if (raw.isBlank()) return ""
        return try {
            val type = object : TypeToken<Map<String, String>>() {}.type
            val map: Map<String, String>? = gson.fromJson(raw, type)
            map?.get("cookie") ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    @Synchronized
    fun setPluginCookie(pluginId: String = "netease", cookie: String) {
        val payload = if (cookie.isBlank()) emptyMap() else mapOf("cookie" to cookie.trim())
        setSetting("cred_$pluginId", gson.toJson(payload))
    }

    // ---- Presets ----
    @Synchronized
    fun listPresets(): List<Int> {
        val list = mutableListOf<Int>()
        readableDatabase.rawQuery("SELECT bpm FROM presets ORDER BY bpm ASC", null).use { c ->
            while (c.moveToNext()) list.add(c.getInt(0))
        }
        return list
    }

    @Synchronized
    fun addPreset(bpm: Int) {
        val clamped = bpm.coerceIn(120, 220)
        val cv = ContentValues().apply { put("bpm", clamped) }
        writableDatabase.insertWithOnConflict("presets", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized
    fun deletePreset(bpm: Int) {
        writableDatabase.delete("presets", "bpm = ?", arrayOf(bpm.toString()))
    }

    // ---- Playlists ----
    @Synchronized
    fun listPlaylists(): List<PlaylistItem> {
        val list = mutableListOf<PlaylistItem>()
        val sql = """
            SELECT p.id, p.name, COUNT(s.id) AS song_count
            FROM playlists p
            LEFT JOIN songs s ON s.playlist_id = p.id
            GROUP BY p.id
            ORDER BY p.id ASC
        """.trimIndent()
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                list.add(PlaylistItem(c.getLong(0), c.getString(1), c.getInt(2)))
            }
        }
        return list
    }

    @Synchronized
    fun firstPlaylistId(): Long = listPlaylists().firstOrNull()?.id ?: 1L

    @Synchronized
    fun createPlaylist(name: String): Long {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "歌单名称不能为空" }
        val cv = ContentValues().apply {
            put("name", clean)
            put("created_at", nowIso())
        }
        return writableDatabase.insertOrThrow("playlists", null, cv)
    }

    @Synchronized
    fun renamePlaylist(id: Long, newName: String) {
        val clean = newName.trim()
        require(clean.isNotEmpty()) { "歌单名称不能为空" }
        val cv = ContentValues().apply { put("name", clean) }
        writableDatabase.update("playlists", cv, "id = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun deletePlaylist(id: Long) {
        writableDatabase.delete("playlists", "id = ?", arrayOf(id.toString()))
    }

    // ---- Songs ----
    @Synchronized
    fun listSongs(playlistId: Long): List<TrackItem> {
        val favPaths = listFavoritePaths()
        val list = mutableListOf<TrackItem>()
        val sql = """
            SELECT id, playlist_id, path, title, artist, album, duration,
                   detected_bpm, bpm, status, source_id, remote_id, cover_url, format, local_path
            FROM songs
            WHERE playlist_id = ?
            ORDER BY id ASC
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(playlistId.toString())).use { c ->
            while (c.moveToNext()) {
                val path = c.getString(2)
                list.add(
                    TrackItem(
                        id = c.getLong(0),
                        playlistId = c.getLong(1),
                        path = path,
                        title = c.getString(3) ?: "未命名",
                        artist = c.getString(4) ?: "未知艺术家",
                        album = c.getString(5) ?: "",
                        duration = if (c.isNull(6)) 0.0 else c.getDouble(6),
                        detectedBpm = if (c.isNull(7)) null else c.getDouble(7),
                        bpm = if (c.isNull(8)) null else c.getDouble(8),
                        status = c.getString(9) ?: "pending",
                        sourceId = c.getString(10) ?: "local",
                        remoteId = if (c.isNull(11)) null else c.getString(11),
                        coverUrl = c.getString(12) ?: "",
                        format = c.getString(13) ?: "",
                        localPath = if (c.isNull(14)) null else c.getString(14),
                        isFavorite = path in favPaths
                    )
                )
            }
        }
        return list
    }

    @Synchronized
    fun getSong(songId: Long): TrackItem? {
        val sql = """
            SELECT id, playlist_id, path, title, artist, album, duration,
                   detected_bpm, bpm, status, source_id, remote_id, cover_url, format, local_path
            FROM songs WHERE id = ?
        """.trimIndent()
        readableDatabase.rawQuery(sql, arrayOf(songId.toString())).use { c ->
            if (!c.moveToFirst()) return null
            val path = c.getString(2)
            return TrackItem(
                id = c.getLong(0),
                playlistId = c.getLong(1),
                path = path,
                title = c.getString(3) ?: "未命名",
                artist = c.getString(4) ?: "未知艺术家",
                album = c.getString(5) ?: "",
                duration = if (c.isNull(6)) 0.0 else c.getDouble(6),
                detectedBpm = if (c.isNull(7)) null else c.getDouble(7),
                bpm = if (c.isNull(8)) null else c.getDouble(8),
                status = c.getString(9) ?: "pending",
                sourceId = c.getString(10) ?: "local",
                remoteId = if (c.isNull(11)) null else c.getString(11),
                coverUrl = c.getString(12) ?: "",
                format = c.getString(13) ?: "",
                localPath = if (c.isNull(14)) null else c.getString(14),
                isFavorite = isFavorite(path)
            )
        }
    }

    @Synchronized
    fun addSongs(playlistId: Long, tracks: List<TrackItem>): List<Long> {
        val inserted = mutableListOf<Long>()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val now = nowIso()
            for (t in tracks) {
                val cv = ContentValues().apply {
                    put("playlist_id", playlistId)
                    put("path", t.path)
                    put("title", t.title)
                    put("artist", t.artist)
                    put("album", t.album)
                    put("duration", t.duration)
                    if (t.detectedBpm != null) put("detected_bpm", t.detectedBpm)
                    if (t.bpm != null) put("bpm", t.bpm)
                    put("status", if (t.bpm != null) "ready" else t.status)
                    put("added_at", now)
                    put("source_id", t.sourceId)
                    put("remote_id", t.remoteId)
                    put("cover_url", t.coverUrl)
                    put("format", t.format)
                    put("local_path", t.localPath)
                }
                val id = db.insertWithOnConflict("songs", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                if (id != -1L) inserted.add(id)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    @Synchronized
    fun updateSongBpm(songId: Long, bpm: Double, status: String = "ready") {
        val safeBpm = bpm.coerceIn(40.0, 250.0)
        val cv = ContentValues().apply {
            put("bpm", Math.round(safeBpm * 10.0) / 10.0)
            put("status", status)
        }
        writableDatabase.update("songs", cv, "id = ?", arrayOf(songId.toString()))
    }

    @Synchronized
    fun updateSongMetadata(
        songId: Long,
        title: String,
        artist: String,
        album: String,
        bpm: Double?
    ) {
        val cv = ContentValues().apply {
            put("title", title.trim().ifBlank { "未命名" })
            put("artist", artist.trim().ifBlank { "未知艺术家" })
            put("album", album.trim())
            if (bpm != null) {
                val safeBpm = bpm.coerceIn(40.0, 250.0)
                put("bpm", Math.round(safeBpm * 10.0) / 10.0)
                put("status", "ready")
            } else {
                putNull("bpm")
                put("status", "pending")
            }
        }
        writableDatabase.update("songs", cv, "id = ?", arrayOf(songId.toString()))
    }

    @Synchronized
    fun deleteSongs(ids: List<Long>) {
        if (ids.isEmpty()) return
        val placeholders = ids.joinToString(",") { "?" }
        val args = ids.map { it.toString() }.toTypedArray()
        writableDatabase.delete("songs", "id IN ($placeholders)", args)
    }

    // ---- Favorites ----
    @Synchronized
    fun isFavorite(path: String): Boolean {
        if (path.isBlank()) return false
        readableDatabase.rawQuery(
            "SELECT 1 FROM favorites WHERE path = ? LIMIT 1",
            arrayOf(path)
        ).use { c ->
            return c.moveToFirst()
        }
    }

    @Synchronized
    fun toggleFavorite(path: String): Boolean {
        if (path.isBlank()) return false
        return if (isFavorite(path)) {
            writableDatabase.delete("favorites", "path = ?", arrayOf(path))
            false
        } else {
            val cv = ContentValues().apply {
                put("path", path)
                put("added_at", nowIso())
            }
            writableDatabase.insertWithOnConflict("favorites", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
    }

    @Synchronized
    fun listFavoritePaths(): Set<String> {
        val result = linkedSetOf<String>()
        readableDatabase.rawQuery("SELECT path FROM favorites ORDER BY added_at DESC, rowid DESC", null).use { c ->
            while (c.moveToNext()) result.add(c.getString(0))
        }
        return result
    }

    // ---- Play History ----
    @Synchronized
    fun recordPlayHistory(track: TrackItem) {
        if (track.path.isBlank()) return
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("path", track.path)
            put("track_json", gson.toJson(track))
            put("played_at", nowIso())
        }
        db.insertWithOnConflict("play_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.execSQL(
            """
            DELETE FROM play_history WHERE path NOT IN (
                SELECT path FROM play_history ORDER BY played_at DESC, rowid DESC LIMIT 100
            )
            """.trimIndent()
        )
    }

    @Synchronized
    fun listPlayHistory(limit: Int = 50): List<TrackItem> {
        val safeLimit = limit.coerceIn(1, 100)
        val favPaths = listFavoritePaths()
        val result = mutableListOf<TrackItem>()
        readableDatabase.rawQuery(
            "SELECT track_json FROM play_history ORDER BY played_at DESC, rowid DESC LIMIT ?",
            arrayOf(safeLimit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val track = runCatching {
                    gson.fromJson(c.getString(0), TrackItem::class.java)
                }.getOrNull() ?: continue
                result.add(track.copy(isFavorite = track.path in favPaths))
            }
        }
        return result
    }

    // ---- Folder Blacklist ----
    @Synchronized
    fun listBlacklistedFolders(): Set<String> {
        val result = linkedSetOf<String>()
        readableDatabase.rawQuery("SELECT folder_path FROM folder_blacklist ORDER BY folder_path ASC", null).use { c ->
            while (c.moveToNext()) result.add(c.getString(0))
        }
        return result
    }

    @Synchronized
    fun setFolderBlacklisted(folderPath: String, blacklisted: Boolean) {
        val normalized = folderPath.trim().replace('\\', '/').trimEnd('/')
        if (normalized.isEmpty()) return
        if (blacklisted) {
            val cv = ContentValues().apply { put("folder_path", normalized) }
            writableDatabase.insertWithOnConflict("folder_blacklist", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        } else {
            writableDatabase.delete("folder_blacklist", "folder_path = ?", arrayOf(normalized))
        }
    }

    // ---- Search History ----
    @Synchronized
    fun addSearchHistory(keyword: String) {
        val clean = keyword.trim()
        if (clean.isEmpty()) return
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("keyword", clean)
            put("searched_at", nowIso())
        }
        db.insertWithOnConflict("search_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.execSQL(
            """
            DELETE FROM search_history WHERE keyword NOT IN (
                SELECT keyword FROM search_history ORDER BY searched_at DESC, rowid DESC LIMIT 15
            )
            """.trimIndent()
        )
    }

    @Synchronized
    fun listSearchHistory(limit: Int = 15): List<String> {
        val safeLimit = limit.coerceIn(1, 50)
        val result = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT keyword FROM search_history ORDER BY searched_at DESC, rowid DESC LIMIT ?",
            arrayOf(safeLimit.toString())
        ).use { c ->
            while (c.moveToNext()) result.add(c.getString(0))
        }
        return result
    }

    @Synchronized
    fun clearSearchHistory() {
        writableDatabase.delete("search_history", null, null)
    }

    // ---- BPM Cache ----
    @Synchronized
    fun getCachedBpm(uri: String): Double? {
        readableDatabase.rawQuery("SELECT bpm FROM bpm_cache WHERE uri = ?", arrayOf(uri)).use { c ->
            return if (c.moveToFirst()) c.getDouble(0) else null
        }
    }

    @Synchronized
    fun getCachedBpms(uris: List<String>): Map<String, Double> {
        if (uris.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, Double>()
        uris.chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery(
                "SELECT uri, bpm FROM bpm_cache WHERE uri IN ($placeholders)",
                chunk.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    result[c.getString(0)] = c.getDouble(1)
                }
            }
        }
        return result
    }

    @Synchronized
    fun setCachedBpm(uri: String, bpm: Double, source: String = "wiki") {
        val rounded = Math.round(bpm * 10.0) / 10.0
        if (rounded !in 30.0..260.0) return
        val cv = ContentValues().apply {
            put("uri", uri)
            put("bpm", rounded)
            put("source", source)
            put("updated_at", nowIso())
        }
        writableDatabase.insertWithOnConflict("bpm_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun getBpmCacheStats(): Pair<Int, Long> {
        var count = 0
        readableDatabase.rawQuery("SELECT COUNT(*) FROM bpm_cache", null).use { c ->
            if (c.moveToFirst()) count = c.getInt(0)
        }
        val sizeBytes = if (dbFile.isFile) dbFile.length() else 0L
        return count to sizeBytes
    }

    @Synchronized
    fun clearBpmCache(): Int = writableDatabase.delete("bpm_cache", null, null)
}
