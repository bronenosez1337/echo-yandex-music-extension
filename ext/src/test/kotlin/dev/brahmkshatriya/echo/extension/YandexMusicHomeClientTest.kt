package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicHomeClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSession
import dev.brahmkshatriya.echo.extension.clients.YandexMusicWaveScreen
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class YandexMusicHomeClientTest {
    @Test fun waveCardsLoadBeforeAnyNetworkRequest() = runBlocking {
        val paths = mutableListOf<String>()
        val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            paths.add(request.url.encodedPath)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"result":{"generatedPlaylists":[]}}""".toResponseBody()).build()
        }.build())
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val pages = YandexMusicHomeClient(api, session, Feed.Buttons.EMPTY, YandexMusicWaveScreen(api.rotor, session))
            .forYouPages()
        val first = pages.loadPage(null)
        assertTrue(paths.isEmpty())
        assertTrue(first.data[1] is Shelf.Item)
        assertEquals("my-wave-settings", (first.data[2] as Shelf.Category).id)
        val second = pages.loadPage(checkNotNull(first.continuation))
        assertEquals(listOf("/feed"), paths)
        assertTrue(second.data.isEmpty())
        assertNull(second.continuation)
    }
}
