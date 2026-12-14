package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicHomeClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicSession
import dev.brahmkshatriya.echo.extension.clients.YandexMusicWaveScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class YandexMusicHomeClientTest {
    @Test fun refreshDoesNotPublishAWaveOnlyPageWhilePlaylistsAreLoading() = runBlocking {
        val fixture = SmartPlaylists()
        val previous = fixture.homeData().pagedData.loadPage(null)
        assertEquals(listOf("First"), smartTitles(previous.data))
        assertNull(previous.continuation)

        val requestStarted = CompletableDeferred<Unit>()
        val allowResponse = CountDownLatch(1)
        fixture.respond(200, playlistResponse("Updated"))
        fixture.beforeResponse = {
            requestStarted.complete(Unit)
            check(allowResponse.await(10, TimeUnit.SECONDS)) { "Test did not release the response" }
        }
        val refresh = async(Dispatchers.IO) { fixture.homeData() }
        try {
            withTimeout(5_000) { requestStarted.await() }
            assertFalse("New feed must wait for the playlist response", refresh.isCompleted)
            assertEquals(listOf("First"), smartTitles(previous.data))
        } finally {
            allowResponse.countDown()
        }
        val replacement = refresh.await().pagedData.loadPage(null)
        assertEquals(previous.data.map { it.id }, replacement.data.map { it.id })
        assertEquals(listOf("Updated"), smartTitles(replacement.data))
        assertNull(replacement.continuation)
    }

    @Test fun smartPlaylistsSurviveErrorsButNotAnEmptyResponse() = runBlocking {
        val fixture = SmartPlaylists()
        assertEquals(listOf("First"), fixture.titles())
        fixture.respond(503, "{}")
        assertEquals(listOf("First"), fixture.titles())
        fixture.respond(200, """{"result":{}}""")
        assertEquals(listOf("First"), fixture.titles())
        fixture.respond(200, playlistResponse("Updated"))
        assertEquals(listOf("Updated"), fixture.titles())
        fixture.respond(200, """{"result":{"generatedPlaylists":[]}}""")
        assertTrue(fixture.titles().isEmpty())
        fixture.respond(503, "{}")
        assertTrue(fixture.titles().isEmpty())
    }

    @Test fun smartPlaylistsDoNotReuseAnOldAccountOrLanguageCache() = runBlocking {
        val previous = Locale.getDefault()
        val previousDisplay = Locale.getDefault(Locale.Category.DISPLAY)
        val previousFormat = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.US)
            val fixture = SmartPlaylists()
            assertEquals(listOf("First"), fixture.titles())
            fixture.session.user = testUser("2")
            fixture.respond(503, "{}")
            assertTrue(fixture.titles().isEmpty())
            fixture.respond(200, playlistResponse("Second account"))
            assertEquals(listOf("Second account"), fixture.titles())
            Locale.setDefault(Locale.forLanguageTag("ru-RU"))
            fixture.respond(503, "{}")
            assertTrue(fixture.titles().isEmpty())
            fixture.respond(200, playlistResponse("Russian response"))
            assertEquals(listOf("Russian response"), fixture.titles())
        } finally {
            Locale.setDefault(previous)
            Locale.setDefault(Locale.Category.DISPLAY, previousDisplay)
            Locale.setDefault(Locale.Category.FORMAT, previousFormat)
        }
    }

    @Test fun responseFromPreviousAccountIsDiscarded() = runBlocking {
        val fixture = SmartPlaylists()
        assertEquals(listOf("First"), fixture.titles())
        fixture.beforeResponse = { fixture.session.user = testUser("2") }
        fixture.respond(200, playlistResponse("Stale"))
        assertTrue(fixture.titles().isEmpty())
        fixture.respond(503, "{}")
        assertTrue(fixture.titles().isEmpty())
    }

    private class SmartPlaylists {
        @Volatile private var response = 200 to playlistResponse("First")
        @Volatile var beforeResponse: () -> Unit = {}

        val session = YandexMusicSession().apply { user = testUser("1") }
        private val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/feed", request.url.encodedPath)
            val (status, body) = response
            beforeResponse()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test")
                .body(body.toResponseBody()).build()
        }.build())
        private val client = YandexMusicHomeClient(api, session, Feed.Buttons.EMPTY, YandexMusicWaveScreen(api.rotor, session))

        fun respond(status: Int, body: String) {
            response = status to body
        }

        suspend fun homeData(): Feed.Data<Shelf> = client.loadHomeFeed().let { feed ->
            feed.getPagedData(feed.tabs.first())
        }

        suspend fun titles() = smartTitles(homeData().pagedData.loadAll())
    }

    private companion object {
        fun smartTitles(shelves: List<Shelf>): List<String> = shelves
            .filterIsInstance<Shelf.Lists.Items>().filter { it.id == "browse-smart" }
            .flatMap { shelf -> shelf.list.map { it.title } }
        fun testUser(id: String) = User(id, "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))

        fun playlistResponse(title: String) =
            """{"result":{"generatedPlaylists":[{"data":{"kind":42,"title":"$title"}}]}}"""
    }
}
