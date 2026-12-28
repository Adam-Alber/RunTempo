package com.runtempo.android.netease

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.runtempo.android.model.AccountInfo
import com.runtempo.android.model.DiscoverPayload
import com.runtempo.android.model.DiscoverPlaylist
import com.runtempo.android.model.LyricLine
import com.runtempo.android.model.LyricWord
import com.runtempo.android.model.LyricsPayload
import com.runtempo.android.model.NetEasePlaylistItem
import com.runtempo.android.model.NetEaseQuality
import com.runtempo.android.model.PlaybackResolution
import com.runtempo.android.model.TrackItem
import okhttp3.ConnectionPool
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * 网易云音乐纯 Kotlin 客户端：扫码登录、全量歌单(400首分批)、发现推荐、官方百科 BPM、双语/逐字歌词与多音质流解析。
 */
class NetEaseClient {

    companion object {
        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        private const val LYRIC_ALIGN_TOLERANCE_MS = 700L
        private val BPM_NUM_RE = Regex("""(\d+(?:\.\d+)?)""")
        private val PLAYLIST_ID_RE = Regex("""(?:[?&]id=|playlist/)(\d+)""")
        private val LRC_TAG_RE = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
        private val YRC_LINE_RE = Regex("""^\[(\d+),(\d+)](.*)$""")
        private val YRC_WORD_TAG_RE = Regex("""\((\d+),(\d+),\d+\)""")

        fun extractPlaylistId(urlOrId: String): String {
            val raw = urlOrId.trim()
            if (raw.all { it.isDigit() } && raw.isNotEmpty()) return raw
            return PLAYLIST_ID_RE.find(raw)?.groupValues?.get(1)
                ?: throw IllegalArgumentException("未能识别网易云歌单 ID")
        }

        fun extractWikiBpm(element: JsonElement?): Double? {
            if (element == null || element.isJsonNull) return null
            if (element.isJsonObject) {
                val obj = element.asJsonObject
                val ct = obj.str("creativeType").trim().lowercase()
                val ui = obj.obj("uiElement")
                val mt = ui?.obj("mainTitle")?.str("title")?.trim()?.uppercase().orEmpty()
                if (ct == "bpm" || mt == "BPM") {
                    val candidates = mutableListOf<String>()
                    ui?.arr("textLinks")?.forEach { tl ->
                        if (tl != null && tl.isJsonObject) {
                            tl.asJsonObject.str("text").takeIf { it.isNotBlank() }?.let(candidates::add)
                        } else if (tl != null && tl.isJsonPrimitive) {
                            tl.asString.takeIf { it.isNotBlank() }?.let(candidates::add)
                        }
                    }
                    ui?.obj("subTitle")?.str("title")?.takeIf { it.isNotBlank() }?.let(candidates::add)
                    listOf("subTitles", "descriptions").forEach { key ->
                        ui?.arr(key)?.forEach { item ->
                            if (item != null && item.isJsonObject) {
                                item.asJsonObject.str("title").takeIf { it.isNotBlank() }?.let(candidates::add)
                            } else if (item != null && item.isJsonPrimitive) {
                                item.asString.takeIf { it.isNotBlank() }?.let(candidates::add)
                            }
                        }
                    }
                    for (text in candidates) {
                        val m = BPM_NUM_RE.find(text) ?: continue
                        val parsed = m.groupValues[1].toDoubleOrNull() ?: continue
                        val v = Math.round(parsed * 10.0) / 10.0
                        if (v in 30.0..260.0) return v
                    }
                }
                for ((_, value) in obj.entrySet()) {
                    val found = extractWikiBpm(value)
                    if (found != null) return found
                }
            } else if (element.isJsonArray) {
                for (item in element.asJsonArray) {
                    val found = extractWikiBpm(item)
                    if (found != null) return found
                }
            }
            return null
        }

        fun parseWordLyrics(
            yrcText: String?,
            tlyricText: String?,
            romalrcText: String?
        ): List<LyricLine> {
            if (yrcText.isNullOrBlank()) return emptyList()
            val sortedTrans = parseLrcTimestamps(tlyricText).entries.sortedBy { it.key }
            val sortedRoma = parseLrcTimestamps(romalrcText).entries.sortedBy { it.key }

            val lines = mutableListOf<LyricLine>()
            for (rawLine in yrcText.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("{")) continue
                val lineMatch = YRC_LINE_RE.matchEntire(trimmed) ?: continue
                val lineStartMs = lineMatch.groupValues[1].toLongOrNull() ?: continue
                val body = lineMatch.groupValues[3]
                if (body.isEmpty()) continue

                val tagMatches = YRC_WORD_TAG_RE.findAll(body).toList()
                val words = mutableListOf<LyricWord>()
                val combined = StringBuilder()

                if (tagMatches.isNotEmpty()) {
                    for (i in tagMatches.indices) {
                        val tag = tagMatches[i]
                        val wordStart = tag.groupValues[1].toLongOrNull() ?: lineStartMs
                        val wordDur = tag.groupValues[2].toLongOrNull() ?: 0L
                        val textStart = tag.range.last + 1
                        val textEnd = if (i + 1 < tagMatches.size) tagMatches[i + 1].range.first else body.length
                        val wordText = body.substring(textStart, textEnd)
                        if (wordText.isNotEmpty()) {
                            words.add(LyricWord(startMs = wordStart, durationMs = wordDur, text = wordText))
                            combined.append(wordText)
                        }
                    }
                } else {
                    combined.append(body)
                }

                val lineText = combined.toString().trim()
                if (lineText.isEmpty()) continue

                val translation = findNearestText(sortedTrans, lineStartMs)
                val romaji = findNearestText(sortedRoma, lineStartMs)
                lines.add(
                    LyricLine(
                        timeMs = lineStartMs,
                        text = lineText,
                        translation = translation,
                        romaji = romaji,
                        words = words
                    )
                )
            }
            return lines.sortedBy { it.timeMs }
        }

        fun parseLyrics(
            lrcText: String?,
            tlyricText: String?,
            romalrcText: String? = null
        ): List<LyricLine> {
            val mainMap = parseLrcTimestamps(lrcText)
            if (mainMap.isEmpty()) return emptyList()
            val sortedMain = mainMap.entries.sortedBy { it.key }
            val sortedTrans = parseLrcTimestamps(tlyricText).entries.sortedBy { it.key }
            val sortedRoma = parseLrcTimestamps(romalrcText).entries.sortedBy { it.key }

            return sortedMain.map { (timeMs, text) ->
                LyricLine(
                    timeMs = timeMs,
                    text = text,
                    translation = findNearestText(sortedTrans, timeMs),
                    romaji = findNearestText(sortedRoma, timeMs)
                )
            }
        }

        private fun findNearestText(
            sortedEntries: List<Map.Entry<Long, String>>,
            targetMs: Long
        ): String {
            if (sortedEntries.isEmpty()) return ""
            val nearest = sortedEntries.minByOrNull { abs(it.key - targetMs) } ?: return ""
            return if (abs(nearest.key - targetMs) <= LYRIC_ALIGN_TOLERANCE_MS) nearest.value else ""
        }

        private fun parseLrcTimestamps(raw: String?): Map<Long, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            val result = linkedMapOf<Long, String>()
            for (line in raw.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("{")) continue
                val matches = LRC_TAG_RE.findAll(trimmed).toList()
                if (matches.isEmpty()) continue
                val text = trimmed.replace(LRC_TAG_RE, "").trim()
                if (text.isEmpty()) continue
                for (m in matches) {
                    val min = m.groupValues[1].toLongOrNull() ?: 0L
                    val sec = m.groupValues[2].toLongOrNull() ?: 0L
                    val fracStr = m.groupValues.getOrNull(3).orEmpty()
                    val ms = when (fracStr.length) {
                        0 -> 0L
                        1 -> fracStr.toLongOrNull()?.times(100L) ?: 0L
                        2 -> fracStr.toLongOrNull()?.times(10L) ?: 0L
                        else -> fracStr.take(3).toLongOrNull() ?: 0L
                    }
                    result[min * 60_000L + sec * 1000L + ms] = text
                }
            }
            return result
        }

        private fun JsonObject.str(key: String): String {
            val el = get(key) ?: return ""
            return if (el.isJsonNull || !el.isJsonPrimitive) "" else el.asString
        }

        private fun JsonObject.longVal(key: String): Long {
            val el = get(key) ?: return 0L
            return if (el.isJsonNull || !el.isJsonPrimitive) 0L else runCatching { el.asDouble.toLong() }.getOrDefault(0L)
        }

        private fun JsonObject.intVal(key: String): Int = longVal(key).toInt()

        private fun JsonObject.obj(key: String): JsonObject? {
            val el = get(key) ?: return null
            return if (el.isJsonObject) el.asJsonObject else null
        }

        private fun JsonObject.arr(key: String): JsonArray? {
            val el = get(key) ?: return null
            return if (el.isJsonArray) el.asJsonArray else null
        }
    }

    private val gson = Gson()
    private val cookieLock = Any()
    private var cookies: MutableMap<String, String> = linkedMapOf(
        "os" to "pc",
        "appver" to "3.0.18.203152"
    )

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun configure(cookieString: String) {
        synchronized(cookieLock) {
            val next = linkedMapOf(
                "os" to "pc",
                "appver" to "3.0.18.203152"
            )
            next.putAll(NetEaseCrypto.parseCookieString(cookieString))
            cookies = next
        }
    }

    fun logout() {
        configure("")
    }

    fun isLoggedIn(): Boolean = synchronized(cookieLock) { !cookies["MUSIC_U"].isNullOrBlank() }

    private fun cookieSnapshot(): Map<String, String> = synchronized(cookieLock) { HashMap(cookies) }

    private fun streamHeaders(): Map<String, String> {
        val snap = cookieSnapshot()
        return buildMap {
            put("User-Agent", UA)
            put("Referer", "https://music.163.com/")
            put("Origin", "https://music.163.com")
            if (snap.isNotEmpty()) put("Cookie", NetEaseCrypto.formatCookieMap(snap))
        }
    }

    private fun postWeapi(path: String, data: Map<String, Any?>): Pair<JsonObject, List<String>> {
        val snap = cookieSnapshot()
        val csrf = snap["__csrf"] ?: ""
        val mutableData = LinkedHashMap<String, Any?>(data)
        mutableData["csrf_token"] = csrf
        val encrypted = NetEaseCrypto.weapiEncrypt(gson.toJson(mutableData))

        val url = "https://music.163.com/weapi/${path.trimStart('/')}?csrf_token=$csrf"
        val body = FormBody.Builder()
            .add("params", encrypted["params"]!!)
            .add("encSecKey", encrypted["encSecKey"]!!)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Referer", "https://music.163.com")
            .header("Origin", "https://music.163.com")
            .header("Cookie", NetEaseCrypto.formatCookieMap(snap))
            .post(body)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie")
            val text = resp.body?.string().orEmpty()
            val json = runCatching { gson.fromJson(text, JsonObject::class.java) }.getOrNull()
                ?: JsonObject()
            return json to setCookies
        }
    }

    private fun postEapi(apiPath: String, data: Map<String, Any?>): JsonObject {
        val snap = cookieSnapshot()
        val eapiPath = apiPath.replaceFirst("/api/", "/eapi/")
        val headerObj = mapOf(
            "osver" to "",
            "deviceId" to "",
            "appver" to "8.9.70",
            "versioncode" to "140",
            "os" to "pc",
            "channel" to "",
            "MUSIC_U" to (snap["MUSIC_U"] ?: ""),
            "__csrf" to (snap["__csrf"] ?: "")
        )
        val fullData = LinkedHashMap<String, Any?>(data)
        fullData["header"] = gson.toJson(headerObj)
        val encrypted = NetEaseCrypto.eapiEncrypt(apiPath, gson.toJson(fullData))
        val body = FormBody.Builder()
            .add("params", encrypted["params"]!!)
            .build()
        val req = Request.Builder()
            .url("https://interface3.music.163.com$eapiPath")
            .header("User-Agent", UA)
            .header("Referer", "https://music.163.com")
            .header("Origin", "https://music.163.com")
            .header("Cookie", NetEaseCrypto.formatCookieMap(snap))
            .post(body)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            return runCatching { gson.fromJson(text, JsonObject::class.java) }.getOrNull()
                ?: JsonObject()
        }
    }

    // ---- Auth ----
    fun qrLoginBegin(): Map<String, String> {
        val (res, _) = postWeapi("login/qrcode/unikey", mapOf("type" to 1))
        val unikey = res.str("unikey")
        if (unikey.isBlank()) throw IllegalStateException("获取网易云登录二维码失败")
        val qrUrl = "https://music.163.com/login?codekey=$unikey"
        val pngBase64 = QrCodeEncoder.qrToBase64Png(qrUrl, 320)
        return mapOf(
            "unikey" to unikey,
            "qr_url" to qrUrl,
            "qr_png_base64" to pngBase64
        )
    }

    fun qrLoginPoll(unikey: String): Map<String, Any> {
        val (res, setCookies) = postWeapi(
            "login/qrcode/client/login",
            mapOf("type" to 1, "key" to unikey)
        )
        val code = res.intVal("code")
        val nickname = res.str("nickname")
        val avatarUrl = res.str("avatarUrl")
        android.util.Log.d("RunTempoQR", "poll code=$code setCookies=${setCookies.size}")

        return when (code) {
            800 -> mapOf("status" to "expired", "message" to "二维码已过期，请刷新")
            801 -> mapOf("status" to "waiting", "message" to "请使用网易云音乐 App 扫码登录")
            802 -> mapOf(
                "status" to "confirming",
                "message" to "已扫码（${nickname.ifBlank { "待确认" }}），请在手机上确认登录",
                "nickname" to nickname,
                "avatar_url" to avatarUrl
            )
            803 -> {
                val merged = cookieSnapshot().toMutableMap()
                val cookieAttrs = setOf("path", "domain", "expires", "max-age", "samesite", "secure", "httponly")
                for (sc in setCookies) {
                    val pair = sc.substringBefore(';').trim()
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        val k = pair.substring(0, eq).trim()
                        val v = pair.substring(eq + 1).trim()
                        if (k.isNotEmpty() && v.isNotEmpty() && k.lowercase() !in cookieAttrs) {
                            merged[k] = v
                        }
                    }
                }
                val bodyCookie = res.str("cookie")
                if (bodyCookie.isNotBlank()) {
                    merged.putAll(NetEaseCrypto.parseCookieString(bodyCookie))
                }
                val cookieStr = NetEaseCrypto.formatCookieMap(merged)
                configure(cookieStr)
                val info = getAccountInfo()
                mapOf(
                    "status" to "success",
                    "message" to "登录成功",
                    "cookie" to cookieStr,
                    "uid" to (info.uid ?: 0L),
                    "nickname" to info.nickname.ifBlank { nickname },
                    "avatar_url" to info.avatarUrl.ifBlank { avatarUrl },
                    "vip_type" to info.vipType
                )
            }
            else -> mapOf(
                "status" to "waiting",
                "message" to res.str("message").ifBlank { "等待扫码确认（$code）…" }
            )
        }
    }

    fun getAccountInfo(): AccountInfo {
        if (!isLoggedIn()) return AccountInfo(loggedIn = false)
        return try {
            val (res, _) = postWeapi("w/nuser/account/get", emptyMap())
            val profile = res.obj("profile") ?: return AccountInfo(loggedIn = false)
            val account = res.obj("account")
            AccountInfo(
                loggedIn = true,
                uid = profile.longVal("userId").takeIf { it > 0L } ?: account?.longVal("id") ?: 0L,
                nickname = profile.str("nickname").ifBlank { "网易云用户" },
                avatarUrl = profile.str("avatarUrl"),
                vipType = account?.intVal("vipType")?.takeIf { it > 0 } ?: profile.intVal("vipType")
            )
        } catch (_: Exception) {
            AccountInfo(loggedIn = false)
        }
    }

    fun listUserPlaylists(uid: Long? = null): List<NetEasePlaylistItem> {
        val targetUid = uid ?: getAccountInfo().uid ?: return emptyList()
        val (res, _) = postWeapi(
            "user/playlist",
            mapOf("uid" to targetUid, "limit" to 1000, "offset" to 0, "includeVideo" to true)
        )
        val arr = res.arr("playlist") ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val creator = obj.obj("creator")
            NetEasePlaylistItem(
                id = obj.longVal("id").toString(),
                name = obj.str("name"),
                trackCount = obj.intVal("trackCount"),
                coverUrl = obj.str("coverImgUrl"),
                creator = creator?.str("nickname").orEmpty(),
                isMine = creator?.longVal("userId") == targetUid
            )
        }
    }

    // ---- Playlists & Search ----
    private fun songObjToTrack(s: JsonObject): TrackItem? {
        val sid = s.longVal("id")
        if (sid <= 0L) return null
        val artistsArr = s.arr("ar") ?: s.arr("artists")
        val artist = artistsArr?.mapNotNull { el ->
            el.takeIf { it.isJsonObject }?.asJsonObject?.str("name")?.takeIf { it.isNotBlank() }
        }?.joinToString(" / ").orEmpty().ifBlank { "未知歌手" }
        val alb = s.obj("al") ?: s.obj("album")
        val durMs = s.longVal("dt").takeIf { it > 0L } ?: s.longVal("duration")
        val cover = alb?.str("picUrl")?.takeIf { it.isNotBlank() }
            ?: alb?.obj("artist")?.str("img1v1Url").orEmpty()
        return TrackItem(
            path = "netease://$sid",
            title = s.str("name").ifBlank { "未命名曲目" },
            artist = artist,
            album = alb?.str("name").orEmpty(),
            duration = Math.round(durMs / 10.0) / 100.0,
            sourceId = "netease",
            remoteId = sid.toString(),
            coverUrl = cover,
            format = "CLOUD"
        )
    }

    fun importPlaylist(urlOrId: String): Pair<String, List<TrackItem>> {
        val pid = extractPlaylistId(urlOrId)
        val (payload, _) = postWeapi("v6/playlist/detail", mapOf("id" to pid.toLong(), "n" to 100000, "s" to 8))
        val pl = payload.obj("playlist") ?: throw IllegalStateException("歌单详情解析失败")
        val name = pl.str("name").ifBlank { "网易云歌单 $pid" }

        val trackIds = pl.arr("trackIds")?.mapNotNull {
            it.takeIf { e -> e.isJsonObject }?.asJsonObject?.longVal("id")?.takeIf { id -> id > 0 }
        } ?: emptyList()

        if (trackIds.isEmpty()) {
            val fallback = pl.arr("tracks")?.mapNotNull {
                it.takeIf { e -> e.isJsonObject }?.asJsonObject?.let(::songObjToTrack)
            } ?: emptyList()
            return name to fallback
        }

        val byId = HashMap<Long, JsonObject>(trackIds.size)
        for (batch in trackIds.chunked(400)) {
            val cParam = gson.toJson(batch.map { mapOf("id" to it) })
            val (detail, _) = postWeapi("v3/song/detail", mapOf("c" to cParam))
            detail.arr("songs")?.forEach { el ->
                val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val id = obj.longVal("id")
                if (id > 0) byId[id] = obj
            }
        }
        val tracks = trackIds.mapNotNull { tid -> byId[tid]?.let(::songObjToTrack) }
        return name to tracks
    }

    fun search(keyword: String, limit: Int = 30): List<TrackItem> {
        val kw = keyword.trim()
        if (kw.isEmpty()) return emptyList()
        var songs = emptyList<JsonObject>()
        for (ep in listOf("cloudsearch/get/web", "search/get")) {
            val found = runCatching {
                val (res, _) = postWeapi(ep, mapOf("s" to kw, "type" to 1, "offset" to 0, "limit" to limit))
                res.obj("result")?.arr("songs")
                    ?.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }
                    .orEmpty()
            }.getOrDefault(emptyList())
            if (found.isNotEmpty()) {
                songs = found
                break
            }
        }
        return songs.mapNotNull(::songObjToTrack)
    }

    fun getFeatured(limit: Int = 30): List<TrackItem> = importPlaylist("3778678").second.take(limit)

    fun getHomeRecommendations(
        playlistLimit: Int = 18,
        songLimit: Int = 20,
        category: String = "全部"
    ): DiscoverPayload {
        val cat = category.trim().ifBlank { "全部" }
        val loggedIn = isLoggedIn()
        var personalized = false
        val playlists = mutableListOf<DiscoverPlaylist>()
        val seenPl = mutableSetOf<String>()

        fun addPl(obj: JsonObject, tag: String) {
            val id = obj.longVal("id")
            if (id <= 0) return
            val sid = id.toString()
            if (!seenPl.add(sid)) return
            val playCount = obj.longVal("playCount").takeIf { it > 0 } ?: obj.longVal("playcount")
            playlists.add(
                DiscoverPlaylist(
                    id = sid,
                    name = obj.str("name").ifBlank { "推荐歌单 $sid" },
                    coverUrl = obj.str("picUrl").ifBlank { obj.str("coverImgUrl") },
                    playCount = playCount,
                    trackCount = obj.intVal("trackCount"),
                    copywriter = obj.str("copywriter").trim(),
                    creator = obj.obj("creator")?.str("nickname")?.trim().orEmpty(),
                    tag = tag
                )
            )
        }

        if (cat == "全部") {
            if (loggedIn) {
                runCatching {
                    val (res, _) = postWeapi("v1/discovery/recommend/resource", emptyMap())
                    val arr = res.arr("recommend")
                    if (res.intVal("code") == 200 && arr != null && arr.size() > 0) {
                        personalized = true
                        arr.forEach { if (it.isJsonObject) addPl(it.asJsonObject, "每日推荐") }
                    }
                }
            }
            runCatching {
                val (res, _) = postWeapi(
                    "personalized/playlist",
                    mapOf("limit" to playlistLimit, "total" to true, "n" to 1000)
                )
                if (res.intVal("code") == 200) {
                    res.arr("result")?.forEach { if (it.isJsonObject) addPl(it.asJsonObject, "首页推荐") }
                }
            }
        } else {
            runCatching {
                val (res, _) = postWeapi(
                    "playlist/highquality/list",
                    mapOf("cat" to cat, "limit" to playlistLimit, "lasttime" to 0, "total" to true)
                )
                res.arr("playlists")?.forEach { if (it.isJsonObject) addPl(it.asJsonObject, cat) }
            }
            if (playlists.size < playlistLimit) {
                runCatching {
                    val (res, _) = postWeapi(
                        "playlist/list",
                        mapOf("cat" to cat, "order" to "hot", "limit" to playlistLimit, "offset" to 0, "total" to true)
                    )
                    res.arr("playlists")?.forEach { if (it.isJsonObject) addPl(it.asJsonObject, cat) }
                }
            }
        }

        val songs = mutableListOf<TrackItem>()
        val seenSongs = mutableSetOf<String>()

        if (loggedIn) {
            runCatching {
                val (res, _) = postWeapi("v3/discovery/recommend/songs", emptyMap())
                val daily = res.obj("data")?.arr("dailySongs")
                if (res.intVal("code") == 200 && daily != null && daily.size() > 0) {
                    personalized = true
                    daily.take(songLimit).forEach { el ->
                        val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                        val t = songObjToTrack(obj) ?: return@forEach
                        if (t.remoteId != null && seenSongs.add(t.remoteId)) {
                            songs.add(t.copy(recommendReason = obj.str("reason").ifBlank { "每日推荐" }))
                        }
                    }
                }
            }
        }

        if (songs.isEmpty()) {
            runCatching {
                val (res, _) = postWeapi(
                    "personalized/newsong",
                    mapOf("type" to "recommend", "limit" to songLimit)
                )
                res.arr("result")?.take(songLimit)?.forEach { el ->
                    val item = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                    val sObj = item.obj("song") ?: return@forEach
                    val t = songObjToTrack(sObj) ?: return@forEach
                    if (t.remoteId != null && seenSongs.add(t.remoteId)) {
                        val cov = t.coverUrl.ifBlank { item.str("picUrl") }
                        songs.add(
                            t.copy(
                                coverUrl = cov,
                                recommendReason = item.str("copywriter").ifBlank { "推荐新歌" }
                            )
                        )
                    }
                }
            }
        }

        return DiscoverPayload(
            isPersonalized = personalized,
            loggedIn = loggedIn,
            category = cat,
            playlists = playlists.take(playlistLimit),
            songs = songs.take(songLimit)
        )
    }

    // ---- Official Music Wiki BPM & YRC/LRC Lyrics ----
    fun getSongBpm(remoteId: String): Double? {
        val sid = remoteId.toLongOrNull() ?: return null
        return runCatching {
            val payload = postEapi("/api/song/play/about/block/page", mapOf("songId" to sid))
            val code = payload.intVal("code")
            if (code != 0 && code != 200) null else extractWikiBpm(payload)
        }.getOrNull()
    }

    fun getLyrics(
        remoteId: String,
        trackPath: String = "netease://$remoteId"
    ): LyricsPayload {
        val sid = remoteId.toLongOrNull() ?: return LyricsPayload(trackPath = trackPath)
        return runCatching {
            val eapiRes = runCatching {
                postEapi(
                    "/api/song/lyric/v1",
                    mapOf(
                        "id" to sid,
                        "cp" to false,
                        "tv" to 0,
                        "lv" to 0,
                        "rv" to 0,
                        "kv" to 0,
                        "yv" to 0,
                        "ytv" to 0,
                        "yrv" to 0
                    )
                )
            }.getOrDefault(JsonObject())

            var lrc = eapiRes.obj("lrc")?.str("lyric").orEmpty()
            var tlyric = eapiRes.obj("tlyric")?.str("lyric").orEmpty()
            var romalrc = eapiRes.obj("romalrc")?.str("lyric").orEmpty()
            var yrc = eapiRes.obj("yrc")?.str("lyric").orEmpty()
            val ytlrc = eapiRes.obj("ytlrc")?.str("lyric").orEmpty()
            val yromalrc = eapiRes.obj("yromalrc")?.str("lyric").orEmpty()

            if (lrc.isBlank() && yrc.isBlank()) {
                val (weapiRes, _) = postWeapi(
                    "song/lyric",
                    mapOf("id" to sid, "lv" to -1, "tv" to -1, "rv" to -1, "yv" to -1)
                )
                lrc = weapiRes.obj("lrc")?.str("lyric").orEmpty()
                if (tlyric.isBlank()) tlyric = weapiRes.obj("tlyric")?.str("lyric").orEmpty()
                if (romalrc.isBlank()) romalrc = weapiRes.obj("romalrc")?.str("lyric").orEmpty()
                if (yrc.isBlank()) yrc = weapiRes.obj("yrc")?.str("lyric").orEmpty()
            }

            if (yrc.isNotBlank()) {
                val yrcLines = parseWordLyrics(
                    yrcText = yrc,
                    tlyricText = tlyric.ifBlank { ytlrc },
                    romalrcText = romalrc.ifBlank { yromalrc }
                )
                if (yrcLines.isNotEmpty()) {
                    return@runCatching LyricsPayload(
                        trackPath = trackPath,
                        source = "netease_yrc",
                        hasWordTiming = true,
                        lines = yrcLines
                    )
                }
            }

            val lrcLines = parseLyrics(lrc, tlyric, romalrc)
            LyricsPayload(
                trackPath = trackPath,
                source = if (lrcLines.isNotEmpty()) "netease" else "none",
                hasWordTiming = false,
                lines = lrcLines
            )
        }.getOrDefault(LyricsPayload(trackPath = trackPath))
    }

    fun resolvePlayback(remoteId: String, level: String = "exhigh"): PlaybackResolution {
        val sid = remoteId.toLongOrNull() ?: throw IllegalArgumentException("无效的网易云歌曲 ID")
        val requested = NetEaseQuality.fromLevel(level)
        for (tryQuality in requested.fallbackChain()) {
            val item = runCatching {
                val payload = postEapi(
                    "/api/song/enhance/player/url/v1",
                    mapOf(
                        "ids" to "[$sid]",
                        "level" to tryQuality.level,
                        "encodeType" to tryQuality.encodeType
                    )
                )
                payload.arr("data")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            }.getOrNull()
            val url = item?.str("url").orEmpty()
            if (url.isNotBlank()) {
                val ext = item?.str("type")?.lowercase().orEmpty().ifBlank { tryQuality.encodeType }
                val lvlKey = item?.str("level")?.lowercase().orEmpty().ifBlank { tryQuality.level }
                val bitrateBps = item?.longVal("br") ?: 0L
                val fileSizeBytes = item?.longVal("size") ?: 0L
                val isTrial = item?.get("freeTrialInfo")?.let { !it.isJsonNull } ?: false
                val resolvedQuality = NetEaseQuality.fromLevel(lvlKey)
                val label = if (isTrial) {
                    "30秒试听"
                } else {
                    if (NetEaseQuality.entries.any { it.level == lvlKey }) {
                        resolvedQuality.label
                    } else {
                        tryQuality.label
                    }
                }
                return PlaybackResolution(
                    url = url,
                    headers = streamHeaders(),
                    ext = ext,
                    quality = label,
                    isTrial = isTrial,
                    requestedLevel = requested.level,
                    resolvedLevel = lvlKey,
                    bitrateBps = bitrateBps,
                    fileSizeBytes = fileSizeBytes,
                    fromLocalCache = false
                )
            }
        }
        return PlaybackResolution(
            url = "https://music.163.com/song/media/outer/url?id=$sid.mp3",
            headers = streamHeaders(),
            ext = "mp3",
            quality = "外链",
            isTrial = false,
            requestedLevel = requested.level,
            resolvedLevel = "standard",
            bitrateBps = 0L,
            fileSizeBytes = 0L,
            fromLocalCache = false
        )
    }
}
