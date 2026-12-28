package com.runtempo.android

import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.runtempo.android.model.NetEaseQuality
import com.runtempo.android.netease.NetEaseClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetEaseQualityAndLyricsTest {

    @Test
    fun netEaseQuality_allEightTiers_haveValidEncodeTypeAndFallbackChain() {
        assertEquals(8, NetEaseQuality.entries.size)

        val mp3Tiers = listOf(
            NetEaseQuality.STANDARD,
            NetEaseQuality.HIGHER,
            NetEaseQuality.EXHIGH
        )
        val flacTiers = listOf(
            NetEaseQuality.LOSSLESS,
            NetEaseQuality.HIRES,
            NetEaseQuality.JYEFFECT,
            NetEaseQuality.SKY,
            NetEaseQuality.JYMASTER
        )

        mp3Tiers.forEach { assertEquals("mp3", it.encodeType) }
        flacTiers.forEach { assertEquals("flac", it.encodeType) }

        val ladderOrder = listOf(
            NetEaseQuality.HIRES,
            NetEaseQuality.LOSSLESS,
            NetEaseQuality.EXHIGH,
            NetEaseQuality.HIGHER,
            NetEaseQuality.STANDARD
        )

        for (quality in NetEaseQuality.entries) {
            val chain = quality.fallbackChain()
            assertTrue("Fallback chain must not be empty for $quality", chain.isNotEmpty())
            assertEquals("Chain must start with self for $quality", quality, chain.first())
            assertEquals("Chain must end at STANDARD for $quality", NetEaseQuality.STANDARD, chain.last())
            assertEquals("Chain must not contain duplicates for $quality", chain.size, chain.toSet().size)

            val tail = if (quality in ladderOrder) chain else chain.drop(1)
            val indices = tail.map { ladderOrder.indexOf(it) }
            assertTrue("Chain tail must follow descending ladder for $quality: $tail", indices == indices.sorted() && indices.all { it >= 0 })
        }

        assertEquals(listOf(NetEaseQuality.STANDARD), NetEaseQuality.STANDARD.fallbackChain())
        assertEquals(
            listOf(NetEaseQuality.EXHIGH, NetEaseQuality.HIGHER, NetEaseQuality.STANDARD),
            NetEaseQuality.EXHIGH.fallbackChain()
        )
        assertEquals(
            listOf(
                NetEaseQuality.JYMASTER,
                NetEaseQuality.HIRES,
                NetEaseQuality.LOSSLESS,
                NetEaseQuality.EXHIGH,
                NetEaseQuality.HIGHER,
                NetEaseQuality.STANDARD
            ),
            NetEaseQuality.JYMASTER.fallbackChain()
        )
    }

    @Test
    fun netEaseQuality_fromLevel_matchesCaseInsensitiveAndDefaultsToExhigh() {
        for (quality in NetEaseQuality.entries) {
            assertEquals(quality, NetEaseQuality.fromLevel(quality.level))
            assertEquals(quality, NetEaseQuality.fromLevel("  ${quality.level.uppercase()}  "))
        }
        assertEquals(NetEaseQuality.EXHIGH, NetEaseQuality.fromLevel(null))
        assertEquals(NetEaseQuality.EXHIGH, NetEaseQuality.fromLevel(""))
        assertEquals(NetEaseQuality.EXHIGH, NetEaseQuality.fromLevel("   "))
        assertEquals(NetEaseQuality.EXHIGH, NetEaseQuality.fromLevel("nonexistent_tier"))
    }

    @Test
    fun parseLyrics_alignsTranslationAndRomajiAndHandlesMultiTags() {
        val lrc = """
            [00:01.5]Start line
            [00:10.00][00:30.00]Chorus line
            [00:20.123]Middle line
        """.trimIndent()
        val tlyric = """
            [00:01.80]开始行
            [00:10.20]副歌行
            [00:25.00]远处的翻译
        """.trimIndent()
        val romalrc = """
            [00:01.40]kaishi
            [00:20.00]zhongjian
        """.trimIndent()

        val lines = NetEaseClient.parseLyrics(lrc, tlyric, romalrc)
        assertEquals(4, lines.size)

        assertEquals(1500L, lines[0].timeMs)
        assertEquals("Start line", lines[0].text)
        assertEquals("开始行", lines[0].translation)
        assertEquals("kaishi", lines[0].romaji)

        assertEquals(10000L, lines[1].timeMs)
        assertEquals("Chorus line", lines[1].text)
        assertEquals("副歌行", lines[1].translation)
        assertEquals("", lines[1].romaji)

        assertEquals(20123L, lines[2].timeMs)
        assertEquals("Middle line", lines[2].text)
        assertEquals("", lines[2].translation)
        assertEquals("zhongjian", lines[2].romaji)

        assertEquals(30000L, lines[3].timeMs)
        assertEquals("Chorus line", lines[3].text)
        assertEquals("", lines[3].translation)
    }

    @Test
    fun parseLyrics_emptyOrNull_returnsEmptyList() {
        assertTrue(NetEaseClient.parseLyrics(null, null, null).isEmpty())
        assertTrue(NetEaseClient.parseLyrics("", "[00:01.00]trans", "").isEmpty())
        assertTrue(NetEaseClient.parseLyrics("   \n  ", null).isEmpty())
    }

    @Test
    fun parseWordLyrics_parsesYrcSkipsJsonHeadersAndAlignsExtras() {
        val yrc = """
            {"t":0,"c":[{"tx":"作词: "},{"tx":"测试"}]}
            [1000,1500](1000,500,0)Run (1500,1000,0)fast
            {"t":2500,"c":[{"tx":"作曲: "},{"tx":"测试"}]}
            [3000,2000](3000,400,0)Keep (3400,600,0)the (4000,1000,0)pace
        """.trimIndent()
        val tlyric = """
            [00:01.10]快跑
            [00:03.20]保持配速
        """.trimIndent()
        val romalrc = """
            [00:01.00]run fast romaji
        """.trimIndent()

        val lines = NetEaseClient.parseWordLyrics(yrc, tlyric, romalrc)
        assertEquals(2, lines.size)

        val first = lines[0]
        assertEquals(1000L, first.timeMs)
        assertEquals("Run fast", first.text)
        assertEquals("快跑", first.translation)
        assertEquals("run fast romaji", first.romaji)
        assertEquals(2, first.words.size)
        assertEquals(1000L, first.words[0].startMs)
        assertEquals(500L, first.words[0].durationMs)
        assertEquals("Run ", first.words[0].text)
        assertEquals(1500L, first.words[1].startMs)
        assertEquals(1000L, first.words[1].durationMs)
        assertEquals("fast", first.words[1].text)

        val second = lines[1]
        assertEquals(3000L, second.timeMs)
        assertEquals("Keep the pace", second.text)
        assertEquals("保持配速", second.translation)
        assertEquals("", second.romaji)
        assertEquals(3, second.words.size)
    }

    @Test
    fun parseWordLyrics_emptyOrHeaderOnly_returnsEmptyList() {
        assertTrue(NetEaseClient.parseWordLyrics(null, null, null).isEmpty())
        assertTrue(NetEaseClient.parseWordLyrics("", null, null).isEmpty())
        val headerOnly = """{"t":0,"c":[{"tx":"meta"}]}"""
        assertTrue(NetEaseClient.parseWordLyrics(headerOnly, null, null).isEmpty())
    }

    @Test
    fun extractWikiBpm_extractsNestedValidBpmAndRejectsInvalid() {
        val textLinkJson = JsonParser.parseString(
            """
            {
              "code": 200,
              "data": {
                "blocks": [
                  {
                    "creatives": [
                      {
                        "creativeType": "bpm",
                        "uiElement": {
                          "mainTitle": { "title": "速度" },
                          "textLinks": [{ "text": "128.4 BPM" }]
                        }
                      }
                    ]
                  }
                ]
              }
            }
            """.trimIndent()
        )
        assertEquals(128.4, NetEaseClient.extractWikiBpm(textLinkJson)!!, 1e-6)

        val subTitleJson = JsonParser.parseString(
            """
            {
              "items": [
                {
                  "uiElement": {
                    "mainTitle": { "title": "BPM" },
                    "subTitles": [{ "title": "约 172" }]
                  }
                }
              ]
            }
            """.trimIndent()
        )
        assertEquals(172.0, NetEaseClient.extractWikiBpm(subTitleJson)!!, 1e-6)

        val outOfRangeJson = JsonParser.parseString(
            """
            {
              "creativeType": "bpm",
              "uiElement": {
                "mainTitle": { "title": "BPM" },
                "textLinks": [{ "text": "400" }]
              }
            }
            """.trimIndent()
        )
        assertNull(NetEaseClient.extractWikiBpm(outOfRangeJson))
        assertNull(NetEaseClient.extractWikiBpm(null))
        assertNull(NetEaseClient.extractWikiBpm(JsonNull.INSTANCE))
    }

    @Test
    fun extractPlaylistId_handlesRawIdAndUrls() {
        assertEquals("3778678", NetEaseClient.extractPlaylistId("3778678"))
        assertEquals("3778678", NetEaseClient.extractPlaylistId("  3778678  "))
        assertEquals(
            "123456789",
            NetEaseClient.extractPlaylistId("https://music.163.com/#/playlist?id=123456789&userid=42")
        )
        assertEquals(
            "987654",
            NetEaseClient.extractPlaylistId("https://music.163.com/playlist/987654/my-mix")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun extractPlaylistId_invalidString_throws() {
        NetEaseClient.extractPlaylistId("not-a-playlist-url")
    }
}
