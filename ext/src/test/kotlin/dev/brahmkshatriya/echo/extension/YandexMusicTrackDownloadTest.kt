package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.extension.clients.YandexMusicTrackClient
import dev.brahmkshatriya.echo.extension.playback.FckCensor
import dev.brahmkshatriya.echo.extension.playback.YandexMusicClipPlayback
import dev.brahmkshatriya.echo.extension.playback.YandexMusicPlayback
import dev.brahmkshatriya.echo.extension.playback.YandexMusicVideoShot
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class YandexMusicTrackDownloadTest {
    private val githubCalls = AtomicInteger()
    private val originalCalls = AtomicInteger()
    private var audioStatus = 206
    private var catalogHasTrack = true
    private var probeFails = false
    private val audioPath = "/Hazzz895/FckCensorData/main/tracks/42"
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val (status, body) = when {
            request.url.host == "raw.githubusercontent.com" -> {
                githubCalls.incrementAndGet()
                if (request.url.encodedPath.endsWith("/list.json")) {
                    200 to if (catalogHasTrack) {
                        """{"tracks":{"42":"https://raw.githubusercontent.com$audioPath"}}"""
                    } else """{"tracks":{}}"""
                } else {
                    assertEquals(audioPath, request.url.encodedPath)
                    assertEquals("bytes=0-0", request.header("Range"))
                    if (probeFails) throw IOException("Probe failed")
                    audioStatus to "a"
                }
            }
            request.url.encodedPath == "/tracks/42/download-info" -> {
                originalCalls.incrementAndGet()
                200 to """{"result":[{"codec":"mp3","preview":false,"bitrateInKbps":320,"direct":true,"downloadInfoUrl":"https://cdn.yandex.net/audio"}]}"""
            }
            request.url.encodedPath == "/get-file-info" -> 404 to ""
            else -> error("Unexpected route")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(status).message("fixture").body(body.toResponseBody()).build()
    }.build()
    private val session = YandexMusicSession().apply {
        user = User("1", "Fixture", extras = mapOf(YandexMusicSession.TOKEN to "test"))
    }
    private val fckCensor = FckCensor(http)
    private val api = YandexMusicApi(http)
    private val client = YandexMusicTrackClient(
        session, YandexMusicPlayback(http), fckCensor, api, YandexMusicClipPlayback(api.clipPlayer),
    )
    private val original = Streamable.server("mp3:42:320", 320, "MP3", mapOf("trackId" to "42"))

    @Test fun downloadIsOffByDefaultEvenWhenPlaybackAlternativeIsOn() = runBlocking {
        fckCensor.enabled = { true }
        assertOriginal(true)
        assertEquals(0, githubCalls.get())
    }

    @Test fun downloadPrefersGithubWithoutAddingAStreamableOrChangingPlayback() = runBlocking {
        fckCensor.downloadEnabled = { true }
        val track = Track("42", "Fixture")
        val streamable = client.loadTrack(track, true).streamables.single()
        assertEquals(original.id, streamable.id)
        assertEquals(0, githubCalls.get())
        val media = client.loadStreamableMedia(streamable, true) as Streamable.Media.Server
        assertTrue(media.sources.single() is Streamable.Source.Raw)
        assertEquals(2, githubCalls.get())
        assertEquals(1, originalCalls.get())
        assertEquals(original.id, client.loadTrack(track, false).streamables.single().id)
        assertOriginal(false)
        assertEquals(2, githubCalls.get())
    }

    @Test fun missingCatalogEntryFallsBackToOriginal() = runBlocking {
        fckCensor.downloadEnabled = { true }
        catalogHasTrack = false
        assertOriginal(true)
        assertEquals(1, githubCalls.get())
    }

    @Test fun unavailableGithubAudioFallsBackToOriginal() = runBlocking {
        fckCensor.downloadEnabled = { true }
        audioStatus = 404
        assertOriginal(true)
        probeFails = true
        assertOriginal(true)
        assertEquals(3, githubCalls.get())
    }

    @Test fun videoShotsFollowDisableSettingWithoutChangingAudio() = runBlocking {
        val track = Track("42", "Fixture", extras = mapOf(YandexMusicVideoShot.EXTRA to "https://video.example/shot"))
        val loaded = client.loadTrack(track, false)
        val shot = loaded.backgrounds.single()
        assertEquals(original.id, loaded.servers.single().id)
        assertEquals("https://video.example/shot", (client.loadStreamableMedia(shot, false) as Streamable.Media.Background).request.url)

        var disabled = true
        client.videoShotsDisabled = { disabled }
        val withoutShot = client.loadTrack(loaded, false)
        assertTrue(withoutShot.backgrounds.isEmpty())
        assertEquals(original.id, withoutShot.servers.single().id)
        val cachedShotFailure = runCatching { client.loadStreamableMedia(shot, false) }.exceptionOrNull()
        assertTrue(cachedShotFailure is IllegalStateException)

        disabled = false
        assertEquals(shot, client.loadTrack(withoutShot, false).backgrounds.single())
        assertTrue(client.loadTrack(track, true).backgrounds.isEmpty())
    }

    private suspend fun assertOriginal(isDownload: Boolean) {
        val media = client.loadStreamableMedia(original, isDownload) as Streamable.Media.Server
        val source = media.sources.single() as Streamable.Source.Http
        assertEquals("https://cdn.yandex.net/audio", source.request.url)
    }
}
