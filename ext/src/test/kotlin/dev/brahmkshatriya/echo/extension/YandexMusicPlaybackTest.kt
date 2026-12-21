package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.extension.playback.YandexMusicPlayback

import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class YandexMusicPlaybackTest {
    private val playback = YandexMusicPlayback(OkHttpClient())

    @Test
    fun resolvesOpaqueTs() {
        val url = playback.signedUrl(xml("abc"))
        assertEquals("abc", url.pathSegments[2])
        assertEquals(listOf("fake", "path"), url.pathSegments.drop(3))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTsWithPathSeparator() {
        playback.signedUrl(xml("abc/def"))
    }

    @Test
    fun acceptsLosslessFlacAndRejectsInvalidAlternatives() {
        val body = """{"result":{"downloadInfo":{"quality":"lossless","codec":"flac",
            "transport":"raw","urls":["https://cdn.yandex.net/track.flac"]}}}"""
        assertEquals("https://cdn.yandex.net/track.flac", playback.parseLosslessFile(body)?.url.toString())
        assertEquals(null, playback.parseLosslessFile(body.replace("flac\"", "mp3\"")))
        assertEquals(null, playback.parseLosslessFile(body.replace("raw", "encraw")))
        assertEquals(null, playback.parseLosslessFile(body.replace("cdn.yandex.net", "example.com")))
    }

    @Test
    fun acceptsEncryptedFlacInM4aButNotAacInSameContainer() {
        val body = """{"result":{"downloadInfo":{"quality":"lossless","codec":"flac-mp4",
            "transport":"encraw","key":"00112233445566778899aabbccddeeff",
            "urls":["https://cdn.yandex.net/track.m4a"]}}}"""
        val file = requireNotNull(playback.parseLosslessFile(body))
        assertEquals("https://cdn.yandex.net/track.m4a", file.url.toString())
        assertEquals(16, file.key?.size)
        assertEquals(null, playback.parseLosslessFile(body.replace("flac-mp4", "aac-mp4")))
    }

    @Test
    fun decryptsCtrFromAlignedSeekPosition() {
        val key = ByteArray(16)
        val clear = ByteArray(64) { it.toByte() }
        val encrypted = playback.losslessCipher(key, 0).doFinal(clear)
        val decrypted = playback.losslessCipher(key, 32).doFinal(encrypted.copyOfRange(32, 64))
        org.junit.Assert.assertArrayEquals(clear.copyOfRange(32, 64), decrypted)
    }

    @Test
    fun matchesDownloaderMp3LookupAndResolvesWhenLosslessIsUnavailable() = runBlocking {
        val paths = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            paths.add(path)
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            if (request.url.host == "api.music.yandex.net") {
                assertEquals("OAuth test", request.header("Authorization"))
            }
            when (path) {
                "/tracks/42/download-info" -> {
                    assertEquals("GET", request.method)
                    assertEquals("Yandex-Music-API", request.header("User-Agent"))
                    assertEquals("application/json", request.header("Content-Type"))
                    assertEquals(null, request.header("X-Yandex-Music-Client"))
                    assertEquals(null, request.header("Accept-Language"))
                    response.code(200).message("OK").body(
                        """{"result":[{"codec":"mp3","preview":false,"bitrateInKbps":320,"downloadInfoUrl":"https://cdn.yandex.net/info"}]}""".toResponseBody(),
                    )
                }
                "/get-file-info" -> {
                    assertEquals(listOf(MenuLocalization.languageCode()), request.headers.values("Accept-Language"))
                    assertEquals("42", request.url.queryParameter("trackId"))
                    assertEquals("lossless", request.url.queryParameter("quality"))
                    response.code(404).message("Not Found").body("".toResponseBody())
                }
                "/info" -> {
                    assertEquals(null, request.header("Authorization"))
                    assertEquals("Yandex-Music-API", request.header("User-Agent"))
                    response.code(200).message("OK").body(xml("abc").toResponseBody())
                }
                else -> error("Unexpected playback route")
            }.build()
        }.build()
        val client = YandexMusicPlayback(http)
        val stream = client.qualities("test", "42").single()
        assertEquals("mp3:42:320", stream.id)
        client.resolve("test", stream)
        assertEquals(listOf("/tracks/42/download-info", "/get-file-info", "/tracks/42/download-info", "/info"), paths)
    }

    private fun xml(ts: String) = """
        <download-info><host>cdn.yandex.net</host><path>/fake/path</path><ts>$ts</ts><s>salt</s></download-info>
    """.trimIndent()
}
