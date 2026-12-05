package dev.brahmkshatriya.echo.extension

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicInteger

class FckCensorTest {
    private val url = "https://raw.githubusercontent.com/Hazzz895/FckCensorData/refs/heads/main/tracks/42"
    private val requests = AtomicInteger()
    private var time = 0L
    private var body = """{"sources":[{"tracksStorages":[{"tracks":{"42":"$url","43":"https://example.com/43"}}]}]}"""
    private var status = 200
    private var timeout = false
    private var validator: String? = null
    private val catalog = FckCensor(OkHttpClient.Builder().addInterceptor { chain ->
        requests.incrementAndGet()
        validator = chain.request().header("If-None-Match")
        if (timeout) throw InterruptedIOException("test timeout")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(status).message("test").header("ETag", "fixture").body(body.toResponseBody()).build()
    }.build()) { time }

    @Test fun v2AliasesAndRestorationUseAudioStorageOnly() = runBlocking {
        body = """{"sources":[{"tracks":{"42":{"title":"Restored song"},"43":{"title":"Metadata only"}},
            "albums":{"9":{"title":"Restored album","volumes":[[{"id":42},{"id":51,"title":"Embedded track","artists":[{"id":3,"name":"Artist"}]}]]}}},
            {"tracksStorages":[{"urlTemplate":"raw.githubusercontent.com/Hazzz895/FckCensorData/main/tracks/%%",
            "tracks":{"42":77},"trackIds":[{"id":51,"durationMs":12345}]}]}]}"""
        catalog.metadataEnabled = { true }
        val snapshot = catalog.metadata()
        assertEquals(listOf("42" to "Restored song"), snapshot.matches("tracks", "RESTORED"))
        assertEquals("Restored song", snapshot.restoredTrack("42")?.title)
        assertEquals("Restored album", snapshot.restoredAlbum("9")?.title)
        val embedded = requireNotNull(snapshot.restoredTrack("51", snapshot.restoredAlbum("9")))
        assertEquals("Embedded track", embedded.title)
        assertEquals("Artist · Восстановлено", embedded.subtitle)
        assertEquals(12345L, embedded.duration)
        val regular = embedded.copy(subtitle = null)
        assertNull(snapshot.track(regular, alternative = true).subtitle)
        assertNull(snapshot.restoredTrack("43"))
        assertNull(catalog.url("42"))
        catalog.enabled = { true }
        assertEquals("77", catalog.url("42")?.pathSegments?.last())
        assertEquals("51", catalog.url("51")?.pathSegments?.last())
        assertEquals(1, requests.get())
    }

    @Test fun audioProbeRejectsEmptySuccessfulResponse() = runBlocking {
        catalog.enabled = { true }
        val audioUrl = requireNotNull(catalog.url("42"))
        body = ""
        assertEquals(false, catalog.hasAudio(audioUrl))
        status = 206
        body = "a"
        assertEquals(true, catalog.hasAudio(audioUrl))
    }

    @Test fun disabledDoesNotQueryOrUseCachedCatalog() = runBlocking {
        assertNull(catalog.url("42"))
        assertEquals(0, requests.get())
        catalog.enabled = { true }
        assertNotNull(catalog.url("42"))
        catalog.enabled = { false }
        time = 3_600_000
        assertNull(catalog.url("42"))
        assertEquals(1, requests.get())
    }

    @Test fun concurrentLookupsShareIndexAndRejectUntrustedLinks() = runBlocking {
        catalog.enabled = { true }
        val matches = List(6) { async { catalog.url("42:100")?.toString() } }.awaitAll()
        assertEquals(List(6) { url }, matches)
        assertNull(catalog.url("43"))
        assertNull(catalog.url("44"))
        assertEquals(1, requests.get())
    }

    @Test fun conditionalRefreshKeepsLastGoodIndexOnFailures() = runBlocking {
        catalog.enabled = { true }
        assertNotNull(catalog.url("42"))
        time = 3_600_000
        status = 304
        assertNotNull(catalog.url("42"))
        assertEquals("fixture", validator)
        time += 3_600_000
        status = 200
        body = "{"
        assertNotNull(catalog.url("42"))
        time += 59_999
        assertNotNull(catalog.url("42"))
        assertEquals(3, requests.get())
        time++
        timeout = true
        assertNotNull(catalog.url("42"))
        assertEquals(4, requests.get())
    }
}
