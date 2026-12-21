package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.extension.api.YandexMusicPlaybackApi
import dev.brahmkshatriya.echo.extension.api.YandexMusicTransport
import dev.brahmkshatriya.echo.extension.playback.YandexMusicLosslessPlayback
import dev.brahmkshatriya.echo.extension.playback.YandexMusicPlayback
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YandexMusicPlaybackTest {
    private val http = OkHttpClient()
    private val playback = YandexMusicPlayback(http)
    private val lossless = YandexMusicLosslessPlayback(http, YandexMusicPlaybackApi(YandexMusicTransport(http), ""))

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
            "transport":"raw","urls":["https://cdn.example.net/track.flac"]}}}"""
        assertEquals("https://cdn.example.net/track.flac", lossless.parseDownloadInfo(body)?.url.toString())
        assertEquals(null, lossless.parseDownloadInfo(body.replace("flac\"", "mp3\"")))
        assertEquals("https://cdn.example.net/track.flac", lossless.parseDownloadInfo(body.replace("raw", "encraw"))?.url.toString())
        assertEquals("https://cdn.example.net/track.flac", lossless.parseDownloadInfo(body.replace("raw", "something-else"))?.url.toString())
        assertEquals(null, lossless.parseDownloadInfo(body.replace("\"urls\":[\"https://cdn.example.net/track.flac\"]", "\"url\":\"https://cdn.example.net/track.flac\"")))
        assertEquals(null, lossless.parseDownloadInfo(body.replace("\"urls\":[\"https://cdn.example.net/track.flac\"]", "\"urls\":[]")))
        assertEquals(null, lossless.parseDownloadInfo(body.replace("https://cdn.example.net/track.flac", "not a url")))
    }

    @Test
    fun acceptsBothLosslessResponseFieldNamesWithOrWithoutResult() {
        val info = """{"codec":" FLAC-MP4 ","urls":["https://cdn.yandex.net/track.m4a"]}"""
        for (field in listOf("download_info", "downloadInfo")) {
            val payload = """{"$field":$info}"""
            for (body in listOf(payload, """{"result":$payload}""")) {
                val file = requireNotNull(lossless.parseDownloadInfo(body))
                assertEquals("https://cdn.yandex.net/track.m4a", file.url.toString())
                assertEquals(null, file.key)
            }
        }
    }

    @Test
    fun skipsLosslessLookupWithoutConfiguredKey() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { error("Unexpected network request") }.build()
        val api = YandexMusicPlaybackApi(YandexMusicTransport(http), losslessSignKey = "")
        assertEquals(null, api.fileInfo("test", "42"))
    }

    @Test
    fun triesEachLosslessUrlWithGoStyleHeadersAndDecrypts() = runBlocking {
        val keys = ByteArray(16)
        val clear = "fLaC".toByteArray()
        val encrypted = lossless.losslessCipher(keys, 0).doFinal(clear)
        val requests = mutableListOf<String>()
        val fixtureHttp = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.host)
            assertEquals("OAuth test", request.header("Authorization"))
            assertEquals("Yandex-Music-API", request.header("User-Agent"))
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            if (request.url.host == "first.yandex.net") {
                response.code(503).message("Unavailable").body("".toResponseBody())
            } else {
                response.code(200).message("OK").body(encrypted.toResponseBody())
            }
            response.build()
        }.build()
        val file = YandexMusicLosslessPlayback.LosslessFile("lossless", "flac",
            listOf("https://first.yandex.net/a.flac".toHttpUrlOrNull()!!, "https://second.yandex.net/a.flac".toHttpUrlOrNull()!!),
            keys, 1000)
        val media = YandexMusicLosslessPlayback(fixtureHttp, YandexMusicPlaybackApi(YandexMusicTransport(fixtureHttp), ""))
            .createMedia(file, "flac:42", "test") as Streamable.Media.Server
        val provider = (media.sources.single() as Streamable.Source.Raw).streamProvider!!
        provider.provide(0, -1).first.use { assertEquals("fLaC", it.readBytes().decodeToString()) }
        assertEquals(listOf("first.yandex.net", "second.yandex.net"), requests)
    }

    @Test
    fun acceptsEncryptedFlacInM4aButNotAacInSameContainer() {
        val body = """{"result":{"downloadInfo":{"quality":"lossless","codec":"flac-mp4",
            "transport":"encraw","key":"00112233445566778899aabbccddeeff",
            "urls":["https://cdn.yandex.net/track.m4a"]}}}"""
        val file = requireNotNull(lossless.parseDownloadInfo(body))
        assertEquals("https://cdn.yandex.net/track.m4a", file.url.toString())
        assertEquals(16, file.key?.size)
        assertEquals(null, lossless.parseDownloadInfo(body.replace("flac-mp4", "aac-mp4")))
    }

    @Test
    fun decryptsCtrFromAlignedSeekPosition() {
        val key = ByteArray(16)
        val clear = ByteArray(64) { it.toByte() }
        val encrypted = lossless.losslessCipher(key, 0).doFinal(clear)
        val decrypted = lossless.losslessCipher(key, 32).doFinal(encrypted.copyOfRange(32, 64))
        assertArrayEquals(clear.copyOfRange(32, 64), decrypted)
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
                    assertEquals("YandexMusicAPI/1.0.0", request.header("User-Agent"))
                    assertEquals("YandexMusicWebNext/1.0.0", request.header("x-yandex-music-client"))
                    assertEquals("1", request.header("x-yandex-music-without-invocation-info"))
                    assertEquals("https://music.yandex.ru/", request.header("Referer"))
                    assertEquals("https://music.yandex.ru", request.header("Origin"))
                    assertEquals("7", request.header("x-yandex-music-multi-auth-user-id"))
                    assertEquals("application/json", request.header("Content-Type"))
                    assertEquals("raw", request.url.queryParameter("transports"))
                    assertEquals(null, request.header("Accept-Language"))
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
        val client = YandexMusicPlayback(http, losslessSignKey = "fixture-only")
        val stream = client.qualities("test", "42", userUid = "7").single()
        assertEquals("mp3:42:320", stream.id)
        client.resolve("test", stream, userUid = "7")
        assertEquals(listOf("/tracks/42/download-info", "/get-file-info", "/tracks/42/download-info", "/info"), paths)
    }

    @Test
    fun resolvesRawFlacAsStreamableAndFetchesItsOnlyUrl() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            when {
                request.url.encodedPath == "/get-file-info" -> {
                    assertEquals("flac,aac,he-aac,mp3,flac-mp4,aac-mp4,he-aac-mp4", request.url.queryParameter("codecs"))
                    assertEquals("lossless", request.url.queryParameter("quality"))
                    assertEquals("raw", request.url.queryParameter("transports"))
                    assertEquals("YandexMusicAPI/1.0.0", request.header("User-Agent"))
                    assertEquals("YandexMusicWebNext/1.0.0", request.header("x-yandex-music-client"))
                    assertEquals("1", request.header("x-yandex-music-without-invocation-info"))
                    assertEquals("https://music.yandex.ru/", request.header("Referer"))
                    assertEquals("https://music.yandex.ru", request.header("Origin"))
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"result":{"downloadInfo":{"quality":"lossless","codec":"flac",
                            "transport":"raw","urls":["https://cdn.yandex.net/track.flac"]}}}""".toResponseBody())
                        .build()
                }
                else -> {
                    assertEquals("cdn.yandex.net", request.url.host)
                    assertEquals("OAuth test", request.header("Authorization"))
                    assertEquals("Yandex-Music-API", request.header("User-Agent"))
                    assertEquals(null, request.header("Range"))
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("fLaC".toResponseBody()).build()
                }
            }
        }.build()
        val stream = Streamable.server("flac:42", Int.MAX_VALUE, "FLAC", mapOf("trackId" to "42"))
        val media = YandexMusicPlayback(http, losslessSignKey = "fixture-only").resolve("test", stream) as Streamable.Media.Server
        val source = media.sources.single() as Streamable.Source.Raw
        assertTrue(source.streamProvider != null)
        source.streamProvider!!.provide(0, -1).first.use { assertEquals("fLaC", it.readBytes().decodeToString()) }
    }

    private fun xml(ts: String) = """
        <download-info><host>cdn.yandex.net</host><path>/fake/path</path><ts>$ts</ts><s>salt</s></download-info>
    """.trimIndent()
}