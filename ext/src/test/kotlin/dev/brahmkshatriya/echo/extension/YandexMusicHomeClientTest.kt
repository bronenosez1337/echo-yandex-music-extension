package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.ImageHolder.NetworkRequestImageHolder
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.ImageHolder.ResourceUriImageHolder
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicHomeClient
import dev.brahmkshatriya.echo.extension.clients.YandexMusicRadioClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.extension.radio.YandexMusicWaveScreen
import dev.brahmkshatriya.echo.common.settings.SettingCategory
import dev.brahmkshatriya.echo.common.settings.SettingList
import dev.brahmkshatriya.echo.extension.ui.ShelfLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class YandexMusicHomeClientTest {
    @Test fun restoredWaveSettingsTabOpensSettingsWithoutAPlaylist() = runBlocking {
        val fixture = SmartPlaylists()
        val feed = fixture.loadHomeFeed()
        val tabs = Json.decodeFromString<List<Tab>>(Json.encodeToString(feed.tabs))
        assertEquals(listOf("for-you", "wave-settings", "chart"), tabs.map { it.id })

        val settings = feed.getPagedData(tabs[1])
        assertEquals(Feed.Buttons.EMPTY, settings.buttons)
        assertTrue(settings.background is ResourceUriImageHolder)
        val shelves = settings.pagedData.loadAll()
        assertEquals("user:onyourwave", ((shelves.first() as Shelf.Item).media as Radio).id)
        assertTrue(shelves.filterIsInstance<Shelf.Category>().any { it.id.startsWith("wave-filter:activity:") && it.feed != null })
    }

    @Test fun suggestedWavesPlayWithAllSeedsInEitherLayout() = runBlocking {
        val fixture = SmartPlaylists()
        fixture.wheelResponse = 200 to """
            {"items":[
              {"type":"PROMO_LINK","data":{}},
              {"type":"WAVE","data":{"wave":{"name":"Rock","description":"A mixed station",
                "seeds":["genre:rock","local-language:english"]},
                "agent":{"cover":{"uri":"images.example.com/rock/%%"}}}},
              {"type":"ALBUM","data":{}},
              {"type":"WAVE","data":{"wave":{"name":"Invalid","seeds":["genre:folk",null]}}},
              {"type":"WAVE","data":{"wave":{"name":"Folk","seeds":["genre:folk"]}}},
              {"type":"WAVE","data":{"wave":{"name":"Duplicate","seeds":["genre:folk"]}}}
            ]}
        """.trimIndent()
        val shelves = fixture.homeData().pagedData.loadAll()
        val grid = suggestedWaves(shelves)
        val smartGrid = shelves.filterIsInstance<Shelf.Lists.Items>().single { it.id == "browse-smart" }
        assertEquals(Shelf.Lists.Type.Grid, grid.type)
        assertEquals(Shelf.Lists.Type.Grid, smartGrid.type)
        assertEquals(listOf("Rock", "Folk"), grid.list.map { it.title })

        fixture.layout = ShelfLayout.LINEAR
        val linearShelves = fixture.homeData().pagedData.loadAll()
        val linear = suggestedWaves(linearShelves)
        val smartLinear = linearShelves.filterIsInstance<Shelf.Lists.Items>().single { it.id == "browse-smart" }
        assertEquals(Shelf.Lists.Type.Linear, linear.type)
        assertEquals(Shelf.Lists.Type.Linear, smartLinear.type)
        assertEquals(grid.list, linear.list)
        assertEquals(smartGrid.list, smartLinear.list)
        val radio = grid.list.first() as Radio
        assertEquals("A mixed station", radio.subtitle)
        assertEquals("https://images.example.com/rock/400x400", (radio.cover as NetworkRequestImageHolder).request.url)
        val cached = Json.decodeFromString<Radio>(Json.encodeToString(radio))
        assertEquals("First track", fixture.play(cached))
        assertEquals(listOf("First"), smartTitles(shelves))
    }

    @Test fun shelfSettingDefaultsToGridAndPreservesThePreviousSelection() = runBlocking {
        val appearance = YandexMusicExtension().getSettingItems().filterIsInstance<SettingCategory>()
            .single { it.key == "appearance" }
        val setting = appearance.items.filterIsInstance<SettingList>().single { it.key == ShelfLayout.KEY }
        assertEquals(listOf("grid", "linear"), setting.entryValues)
        assertEquals("grid", setting.entryValues[requireNotNull(setting.defaultEntryIndex)])
        assertEquals(ShelfLayout.GRID, ShelfLayout.read { null })
        assertEquals(ShelfLayout.GRID, ShelfLayout.read { "unknown" })
        val legacy = mapOf("waveSuggestionsLayout" to "linear")
        assertEquals(ShelfLayout.LINEAR, ShelfLayout.read(legacy::get))
        val newSelection = legacy + (ShelfLayout.KEY to "grid")
        assertEquals(ShelfLayout.GRID, ShelfLayout.read(newSelection::get))
    }

    @Test fun wheelFailureDoesNotHideSmartPlaylists() = runBlocking {
        val fixture = SmartPlaylists()
        fixture.wheelResponse = 403 to "{}"
        val shelves = fixture.homeData().pagedData.loadAll()
        assertFalse(shelves.any { it.id == "browse-wave-suggestions" })
        assertEquals(listOf("First"), smartTitles(shelves))
    }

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
        @Volatile var wheelResponse = 200 to """{"items":[]}"""
        @Volatile var beforeResponse: () -> Unit = {}

        val session = YandexMusicSession().apply { user = testUser("1") }
        private val api = YandexMusicApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (status, body) = when (val path = request.url.encodedPath) {
                "/feed" -> response.also { beforeResponse() }
                "/wheel/new" -> {
                    assertEquals("api.music.yandex.ru", request.url.host)
                    assertEquals("POST", request.method)
                    assertEquals("DESKTOP_CLIENT", request.header("X-Yandex-Music-Client"))
                    val json = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    assertEquals(Json.parseToJsonElement("""{"context":{"type":"WAVE","data":{"seeds":["user:onyourwave"]}},"feedbacks":[]}"""),
                        Json.parseToJsonElement(json))
                    wheelResponse
                }
                "/rotor/session/new" -> {
                    val json = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    assertEquals(Json.parseToJsonElement("""{"seeds":["genre:rock","local-language:english"],"includeTracksInResponse":true,"interactive":true}"""),
                        Json.parseToJsonElement(json))
                    200 to """{"result":{"radioSessionId":"test","sequence":[{"track":{"id":"1","title":"First track"}}]}}"""
                }
                "/rotor/stations/dashboard" -> 200 to """{"result":{"stations":[]}}"""
                else -> error("Unexpected request: $path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test")
                .body(body.toResponseBody()).build()
        }.build())
        var layout = ShelfLayout.DEFAULT
        private val client = YandexMusicHomeClient(api, session, Feed.Buttons.EMPTY, YandexMusicWaveScreen(api.rotor, session)) { layout }

        fun respond(status: Int, body: String) {
            response = status to body
        }

        suspend fun loadHomeFeed() = client.loadHomeFeed()

        suspend fun homeData(): Feed.Data<Shelf> = loadHomeFeed().let { feed ->
            feed.getPagedData(feed.tabs.first())
        }

        suspend fun play(radio: Radio): String = YandexMusicRadioClient(api.rotor, session).loadTracks(radio)
            .getPagedData(null).pagedData.loadPage(null).data.single().title

        suspend fun titles() = smartTitles(homeData().pagedData.loadAll())
    }

    private companion object {
        fun suggestedWaves(shelves: List<Shelf>) = shelves.filterIsInstance<Shelf.Lists.Items>()
            .single { it.id == "browse-wave-suggestions" }

        fun smartTitles(shelves: List<Shelf>): List<String> = shelves
            .filterIsInstance<Shelf.Lists.Items>().filter { it.id == "browse-smart" }
            .flatMap { shelf -> shelf.list.map { it.title } }
        fun testUser(id: String) = User(id, "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))

        fun playlistResponse(title: String) =
            """{"result":{"generatedPlaylists":[{"data":{"kind":42,"title":"$title"}}]}}"""
    }
}
