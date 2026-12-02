package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed.Companion.loadAll
import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicLyricsClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSession
import dev.brahmkshatriya.echo.extension.mapping.parseSyncedLyrics
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YandexMusicLyricsTest {
    @Test
    fun parsesSortedLrcWithOffsetsAndAnExplicitGap() {
        val source = "\uFEFF[ar:Test]\r\n[00:03.5]Last\r\n[00:00.10][00:01.200]Repeat\r\n[00:02]\r\n[offset:+100]"
        assertEquals(listOf(
            Lyrics.Item("Repeat", 200, 1_300),
            Lyrics.Item("Repeat", 1_300, 2_100),
            Lyrics.Item("Last", 3_600, 6_000),
        ), parseSyncedLyrics(source, 6_000)?.list)
    }

    @Test
    fun rejectsLrcWithoutTimedText() {
        assertNull(parseSyncedLyrics("[ar:Test]\n[00:03]\nUntimed", null))
    }

    @Test
    fun fallsBackToPlainTextAndDoesNotSendAuthorizationToCdn() = runBlocking {
        val requests = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val (status, content) = when (url.host) {
                "api.music.yandex.net" -> {
                    assertEquals("/tracks/42/lyrics", url.encodedPath)
                    assertEquals("OAuth test", request.header("Authorization"))
                    checkNotNull(url.queryParameter("timeStamp"))
                    checkNotNull(url.queryParameter("sign"))
                    val format = checkNotNull(url.queryParameter("format"))
                    requests += format
                    if (format == "LRC") 404 to "" else
                        200 to """{"result":{"downloadUrl":"https://lyrics.example/text"}}"""
                }
                "lyrics.example" -> {
                    assertNull(request.header("Authorization"))
                    requests += "CDN"
                    200 to "Example lyrics"
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("Test").body(content.toResponseBody()).build()
        }.build()
        val session = YandexMusicSession().apply {
            user = dev.brahmkshatriya.echo.common.models.User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val client = YandexMusicLyricsClient(YandexMusicApi(http), session)
        val track = Track("42:7", "Test track")
        assertEquals(emptyList<Lyrics>(), client.searchTrackLyrics("other", track).loadAll())
        val lyric = client.searchTrackLyrics("yandex_music", track).loadAll().single()
        assertEquals(Lyrics.Simple("Example lyrics"), client.loadLyrics(lyric).lyrics)
        assertEquals(listOf("LRC", "TEXT", "CDN"), requests)
    }
}
