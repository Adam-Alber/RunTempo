package com.runtempo.android.data

import android.content.Context
import com.runtempo.android.model.CacheFileEntry
import com.runtempo.android.model.CacheInfoPayload
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Android 本地缓存目录与文件保留策略管理器（支持内部/外部应用缓存迁移、原子流写入、LRU 淘汰与路径穿越防护）。
 */
class CacheManager(
    private val context: Context,
    private val db: RunTempoDatabase
) {
    companion object {
        private const val MIN_VALID_AUDIO_BYTES = 4096L
        private val SAFE_SEG_RE = Regex("[^a-zA-Z0-9_-]")
        private val CACHE_EXTS = listOf("flac", "mp3", "m4a", "ogg", "aac")
        private val DISPLAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }

    private fun internalDir(): File = File(context.cacheDir, "stream_cache").apply { mkdirs() }

    private fun externalDirOrNull(): File? =
        context.externalCacheDir?.let { File(it, "stream_cache").apply { mkdirs() } }

    fun getCurrentLocation(): String {
        val loc = db.getSetting("cache_location", "internal")
        return if (loc == "external" && externalDirOrNull() != null) "external" else "internal"
    }

    fun getActiveCacheDir(): File =
        if (getCurrentLocation() == "external") externalDirOrNull() ?: internalDir() else internalDir()

    fun getMaxMb(): Int {
        val raw = db.getSetting("cache_max_mb", "512").toIntOrNull() ?: 512
        return if (raw <= 0) 0 else raw.coerceIn(50, 4096)
    }

    fun isAutoClean(): Boolean = db.getSetting("cache_auto_clean", "1") == "1"

    private fun sanitizeSegment(raw: String): String = raw.replace(SAFE_SEG_RE, "")

    private fun formatModifiedAt(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(DISPLAY_FMT)

    private fun listEntries(dir: File): List<CacheFileEntry> {
        if (!dir.isDirectory) return emptyList()
        return (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(".tmp") }
            .map { f ->
                CacheFileEntry(
                    name = f.name,
                    sizeBytes = f.length(),
                    modifiedTs = f.lastModified(),
                    modifiedAt = formatModifiedAt(f.lastModified()),
                    ext = f.extension.uppercase().ifBlank { "BIN" }
                )
            }
            .sortedByDescending { it.modifiedTs }
    }

    fun findCachedAudio(remoteId: String, level: String): File? {
        val safeId = sanitizeSegment(remoteId)
        val safeLevel = sanitizeSegment(level)
        if (safeId.isEmpty() || safeLevel.isEmpty()) return null
        for (ext in CACHE_EXTS) {
            val candidate = safeChild("ne_${safeId}_${safeLevel}.$ext") ?: continue
            if (candidate.isFile && candidate.length() > MIN_VALID_AUDIO_BYTES) {
                runCatching { candidate.setLastModified(System.currentTimeMillis()) }
                return candidate
            }
        }
        return null
    }

    fun cacheAudioStream(
        remoteId: String,
        level: String,
        ext: String,
        url: String,
        headers: Map<String, String>,
        client: OkHttpClient
    ): File? {
        val safeId = sanitizeSegment(remoteId)
        val safeLevel = sanitizeSegment(level)
        val safeExt = sanitizeSegment(ext.lowercase()).ifEmpty { "mp3" }
        if (safeId.isEmpty() || safeLevel.isEmpty() || url.isBlank()) return null

        val target = safeChild("ne_${safeId}_${safeLevel}.$safeExt") ?: return null
        if (target.isFile && target.length() > MIN_VALID_AUDIO_BYTES) {
            runCatching { target.setLastModified(System.currentTimeMillis()) }
            return target
        }

        val tmp = safeChild("ne_${safeId}_${safeLevel}.$safeExt.tmp") ?: return null
        return try {
            val reqBuilder = Request.Builder().url(url)
            for ((k, v) in headers) {
                if (k.isNotBlank() && v.isNotBlank()) {
                    reqBuilder.header(k, v)
                }
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code != 200) return null
                val body = resp.body ?: return null
                tmp.parentFile?.mkdirs()
                body.byteStream().use { input ->
                    tmp.outputStream().buffered().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            if (!tmp.isFile || tmp.length() <= MIN_VALID_AUDIO_BYTES) {
                runCatching { tmp.delete() }
                return null
            }
            if (target.exists()) runCatching { target.delete() }
            val committed = tmp.renameTo(target) || runCatching {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
                true
            }.getOrDefault(false)
            if (!committed || !target.isFile) {
                runCatching { tmp.delete() }
                return null
            }
            runCatching { target.setLastModified(System.currentTimeMillis()) }
            enforceLimit()
            target
        } catch (_: Exception) {
            runCatching { tmp.delete() }
            null
        }
    }

    fun getCacheInfo(): CacheInfoPayload {
        val dir = getActiveCacheDir()
        val files = listEntries(dir)
        val total = files.sumOf { it.sizeBytes }
        val (bpmCount, dbSize) = db.getBpmCacheStats()
        return CacheInfoPayload(
            location = getCurrentLocation(),
            cacheDir = dir.absolutePath,
            externalAvailable = externalDirOrNull() != null,
            totalBytes = total,
            fileCount = files.size,
            maxMb = getMaxMb(),
            autoClean = isAutoClean(),
            bpmCacheCount = bpmCount,
            dbSizeBytes = dbSize,
            files = files
        )
    }

    private fun safeChild(name: String): File? {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." || trimmed.contains("/") || trimmed.contains("\\")) {
            return null
        }
        val base = getActiveCacheDir().canonicalFile
        val target = File(base, trimmed).canonicalFile
        return if (target.parentFile == base) target else null
    }

    fun switchCacheLocation(location: String): Pair<Int, String> {
        val targetLoc = if (location == "external" && externalDirOrNull() != null) "external" else "internal"
        val oldDir = getActiveCacheDir()
        val newDir = if (targetLoc == "external") externalDirOrNull() ?: internalDir() else internalDir()
        var moved = 0
        if (oldDir.canonicalPath != newDir.canonicalPath) {
            (oldDir.listFiles() ?: emptyArray())
                .filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(".tmp") }
                .forEach { src ->
                    val dst = File(newDir, src.name)
                    if (!dst.exists() || src.lastModified() > dst.lastModified()) {
                        runCatching {
                            src.copyTo(dst, overwrite = true)
                            src.delete()
                            moved++
                        }
                    } else {
                        runCatching { src.delete() }
                    }
                }
        }
        db.setSetting("cache_location", targetLoc)
        val pruned = enforceLimit()
        val label = if (targetLoc == "external") "外部应用缓存" else "内部私有缓存"
        val extra = buildString {
            if (moved > 0) append("（已迁移 $moved 个文件）")
            if (pruned > 0) append("，自动清理 $pruned 个最旧文件")
        }
        return moved to "缓存目录已切换至$label$extra"
    }

    fun setCachePolicy(maxMb: Int, autoClean: Boolean): Int {
        val clamped = if (maxMb <= 0) 0 else maxMb.coerceIn(50, 4096)
        db.setSetting("cache_max_mb", clamped)
        db.setSetting("cache_auto_clean", if (autoClean) "1" else "0")
        return enforceLimit()
    }

    fun enforceLimit(): Int {
        val maxMb = getMaxMb()
        if (!isAutoClean() || maxMb <= 0) return 0
        val limitBytes = maxMb.toLong() * 1024L * 1024L
        val entries = listEntries(getActiveCacheDir()).sortedBy { it.modifiedTs }
        var total = entries.sumOf { it.sizeBytes }
        var removed = 0
        for (entry in entries) {
            if (total <= limitBytes) break
            val f = safeChild(entry.name)
            if (f != null && f.isFile && f.delete()) {
                total -= entry.sizeBytes
                removed++
            }
        }
        return removed
    }

    fun deleteFiles(names: List<String>): Int {
        var removed = 0
        for (name in names) {
            val f = safeChild(name)
            if (f != null && f.isFile && f.delete()) removed++
        }
        return removed
    }

    fun keepOnlyFiles(names: List<String>): Pair<Int, Int> {
        val keep = names.mapNotNull { safeChild(it)?.name }.toSet()
        var removed = 0
        for (entry in listEntries(getActiveCacheDir())) {
            if (entry.name in keep) continue
            val f = safeChild(entry.name)
            if (f != null && f.isFile && f.delete()) removed++
        }
        return keep.size to removed
    }

    fun clearAllAudioCache(): Int {
        var removed = 0
        for (entry in listEntries(getActiveCacheDir())) {
            val f = safeChild(entry.name)
            if (f != null && f.isFile && f.delete()) removed++
        }
        return removed
    }

    fun clearBpmCache(): Int = db.clearBpmCache()
}
