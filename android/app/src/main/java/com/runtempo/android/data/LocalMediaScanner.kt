package com.runtempo.android.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.runtempo.android.model.AlbumGroup
import com.runtempo.android.model.ArtistGroup
import com.runtempo.android.model.FolderGroup
import com.runtempo.android.model.TrackItem
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Salt Player 风格的本地音频扫描器：基于 MediaStore 发现手机本地无损/常规音频、原生专辑封面 URI、目录分组与 UTF-8/GBK 同名 .lrc 歌词。
 */
class LocalMediaScanner(private val context: Context) {

    companion object {
        private val ALBUM_ART_URI: Uri = Uri.parse("content://media/external/audio/albumart")
        private val GBK_CHARSET: Charset = Charset.forName("GBK")
    }

    fun scanAudioTracks(
        minDurationSec: Int = 15,
        blacklistedFolders: Set<String> = emptySet()
    ): List<TrackItem> {
        val results = mutableListOf<TrackItem>()
        val minDurationMs = minDurationSec.coerceAtLeast(0) * 1000L
        val normalizedBlacklist = blacklistedFolders
            .map { normalizeFolder(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.ALBUM_ID)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.MIME_TYPE)
            add(MediaStore.Audio.Media.DATA)
            add(MediaStore.Audio.Media.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.Audio.Media.BITRATE)
            }
        }.toTypedArray()

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= $minDurationMs"
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        context.contentResolver.query(collection, projection, selection, null, sortOrder)?.use { c ->
            val idIdx = c.getColumnIndex(MediaStore.Audio.Media._ID)
            val titleIdx = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
            val artistIdx = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
            val albumIdx = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
            val albumIdIdx = c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
            val durIdx = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
            val mimeIdx = c.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
            val dataIdx = c.getColumnIndex(MediaStore.Audio.Media.DATA)
            val sizeIdx = c.getColumnIndex(MediaStore.Audio.Media.SIZE)
            val relPathIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
            } else -1
            val bitrateIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                c.getColumnIndex(MediaStore.Audio.Media.BITRATE)
            } else -1

            while (c.moveToNext()) {
                val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                val durMs = if (durIdx >= 0) c.getLong(durIdx) else 0L
                if (durMs < minDurationMs) continue

                val filePath = if (dataIdx >= 0 && !c.isNull(dataIdx)) c.getString(dataIdx) else null
                val relPath = if (relPathIdx >= 0 && !c.isNull(relPathIdx)) c.getString(relPathIdx) else null
                val folderPath = resolveFolderPath(filePath, relPath)
                if (isFolderBlacklisted(folderPath, normalizedBlacklist)) continue

                val title = (if (titleIdx >= 0) c.getString(titleIdx) else null)
                    ?.takeIf { it.isNotBlank() } ?: "未命名曲目"
                val artist = (if (artistIdx >= 0) c.getString(artistIdx) else null)
                    ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "未知艺术家"
                val album = (if (albumIdx >= 0) c.getString(albumIdx) else null)
                    ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
                val albumId = if (albumIdIdx >= 0 && !c.isNull(albumIdIdx)) c.getLong(albumIdIdx) else 0L
                val durationSec = Math.round(durMs / 10.0) / 100.0
                val mime = (if (mimeIdx >= 0) c.getString(mimeIdx) else null).orEmpty()
                val fileSizeBytes = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                val bitrateRaw = if (bitrateIdx >= 0 && !c.isNull(bitrateIdx)) c.getInt(bitrateIdx) else 0
                val bitrateKbps = if (bitrateRaw > 0) bitrateRaw / 1000 else 0
                val ext = resolveFormatLabel(filePath, mime)
                val contentUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
                )
                val coverUrl = if (albumId > 0L) {
                    ContentUris.withAppendedId(ALBUM_ART_URI, albumId).toString()
                } else ""

                results.add(
                    TrackItem(
                        path = contentUri.toString(),
                        title = title,
                        artist = artist,
                        album = album,
                        duration = durationSec,
                        status = "pending",
                        sourceId = "local",
                        remoteId = id.toString(),
                        coverUrl = coverUrl,
                        format = ext,
                        localPath = filePath,
                        bitrateKbps = bitrateKbps,
                        fileSizeBytes = fileSizeBytes,
                        folderPath = folderPath
                    )
                )
            }
        }
        return results
    }

    fun groupByAlbum(tracks: List<TrackItem>): List<AlbumGroup> =
        tracks.groupBy { it.album.trim().ifBlank { "未知专辑" } }
            .entries
            .map { (albumName, items) ->
                AlbumGroup(
                    name = albumName,
                    artist = items.firstOrNull { it.artist.isNotBlank() }?.artist ?: "未知艺术家",
                    coverUrl = items.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty(),
                    tracks = items
                )
            }
            .sortedBy { it.name.lowercase() }

    fun groupByArtist(tracks: List<TrackItem>): List<ArtistGroup> =
        tracks.groupBy { it.artist.trim().ifBlank { "未知艺术家" } }
            .entries
            .map { (artistName, items) ->
                ArtistGroup(
                    name = artistName,
                    coverUrl = items.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty(),
                    tracks = items
                )
            }
            .sortedBy { it.name.lowercase() }

    fun groupByFolder(tracks: List<TrackItem>): List<FolderGroup> =
        tracks.groupBy { t ->
            normalizeFolder(
                t.folderPath.ifBlank { resolveFolderPath(t.localPath, null) }
            ).ifBlank { "未知文件夹" }
        }
            .entries
            .map { (folder, items) ->
                val display = if (folder == "未知文件夹") {
                    folder
                } else {
                    folder.substringAfterLast('/').ifBlank { folder }
                }
                FolderGroup(
                    path = folder,
                    displayName = display,
                    tracks = items
                )
            }
            .sortedBy { it.displayName.lowercase() }

    private fun resolveFolderPath(filePath: String?, relativePath: String?): String {
        val parent = filePath?.let { File(it).parent }
        if (!parent.isNullOrBlank()) return normalizeFolder(parent)
        if (!relativePath.isNullOrBlank()) return normalizeFolder(relativePath)
        return ""
    }

    private fun normalizeFolder(raw: String): String =
        raw.trim().replace('\\', '/').trimEnd('/')

    private fun isFolderBlacklisted(folderPath: String, blacklist: Set<String>): Boolean {
        if (folderPath.isEmpty() || blacklist.isEmpty()) return false
        return blacklist.any { blocked ->
            folderPath == blocked || folderPath.startsWith("$blocked/")
        }
    }

    private fun resolveFormatLabel(path: String?, mime: String): String {
        val ext = path?.substringAfterLast('.', "")?.uppercase()?.takeIf { it.length in 2..5 }
        if (ext != null) return ext
        return when {
            mime.contains("flac", true) -> "FLAC"
            mime.contains("wav", true) -> "WAV"
            mime.contains("ogg", true) -> "OGG"
            mime.contains("mp4", true) || mime.contains("m4a", true) -> "M4A"
            mime.contains("ape", true) -> "APE"
            else -> "MP3"
        }
    }

    fun loadLocalLyrics(localPath: String?): String? {
        if (localPath.isNullOrBlank()) return null
        return try {
            val audioFile = File(localPath)
            val lrcFile = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
            if (!lrcFile.isFile || !lrcFile.canRead()) return null
            val bytes = lrcFile.readBytes()
            val utf8Text = tryDecodeUtf8Strict(bytes)
            val text = utf8Text ?: String(bytes, GBK_CHARSET)
            text.removePrefix("\uFEFF")
        } catch (_: Exception) {
            null
        }
    }

    private fun tryDecodeUtf8Strict(bytes: ByteArray): String? = runCatching {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val decoded = decoder.decode(ByteBuffer.wrap(bytes)).toString()
        if (decoded.indexOf('\uFFFD') >= 0) null else decoded
    }.getOrNull()
}
