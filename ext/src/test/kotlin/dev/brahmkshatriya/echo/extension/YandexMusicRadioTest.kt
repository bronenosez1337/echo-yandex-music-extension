package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed.Companion.pagedDataOfFirst
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.ImageHolder.ResourceUriImageHolder
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicRadioApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicRadioClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.extension.radio.YandexMusicWaveScreen
import dev.brahmkshatriya.echo.extension.radio.radioSeeds
import dev.brahmkshatriya.echo.extension.ui.ShelfLayout
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.extension.i18n.TextKey
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YandexMusicRadioTest {
    private val session = YandexMusicSession().apply {
        user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
    }

    @Test(timeout = 10000)
    fun combinesWaveChoicesAndKeepsRecommendedStationsIndependent() = runBlocking {
        val api = radioApi { request ->
            when (request.url.encodedPath) {
                "/rotor/wave/settings" -> {
                    assertEquals("user:onyourwave", request.url.queryParameter("seeds"))
                    """{"blocks":[{"type":"activity","items":[{"id":{"type":"context","tag":"work"},"name":"Work"}]}],
                    "settingRestrictions":{"language":{"possibleValues":[{"name":"Russian","serializedSeed":"settingLanguage:russian"}]}}}"""
                }
                "/rotor/stations/dashboard" -> """{"stations":[{"station":{"id":{"type":"genre","tag":"rock"},"name":"Rock"}}]}"""
                else -> error("Unexpected request")
            }
        }
        val wave = YandexMusicWaveScreen(api, session) { ShelfLayout.LINEAR }
        val playCard = wave.homeCard()
        val defaultWave = (playCard as Shelf.Item).media as Radio
        assertEquals(text(TextKey.MY_WAVE), defaultWave.title)
        assertEquals(listOf("user:onyourwave"), radioSeeds(defaultWave))
        assertNotNull(defaultWave.cover)
        val settings = wave.settingsData()
        assertTrue(settings.background is ResourceUriImageHolder)
        val overview = settings.pagedData.loadAll()
        val activities = overview.openWaveRow(text(TextKey.ACTIVITY))
        assertEquals(text(TextKey.SELECTED), activities.filterIsInstance<Shelf.Category>().single { it.title == text(TextKey.SELECTED_OPTION, text(TextKey.NO_ACTIVITY)) }.subtitle)
        val work = activities.openWaveRow("Work")
        assertEquals("Work", work.filterIsInstance<Shelf.Category>().single { it.title == text(TextKey.ACTIVITY) }.subtitle)
        val combined = work.openWaveRow(text(TextKey.LANGUAGE)).openWaveRow("Russian")
        assertEquals("Russian", combined.filterIsInstance<Shelf.Category>().single { it.title == text(TextKey.LANGUAGE) }.subtitle)
        assertEquals(text(TextKey.SELECTED), combined.openWaveRow(text(TextKey.LANGUAGE)).filterIsInstance<Shelf.Category>()
            .single { it.title == text(TextKey.SELECTED_OPTION, "Russian") }.subtitle)
        val play = combined.first() as Shelf.Item
        assertEquals(listOf("user:onyourwave", "context:work", "settingLanguage:russian"), radioSeeds(play.media as Radio))
        val stations = combined.filterIsInstance<Shelf.Lists.Items>().single()
        assertEquals(Shelf.Lists.Type.Linear, stations.type)
        assertEquals(listOf("genre:rock"), radioSeeds(stations.list.single() as Radio))
        val reset = combined.openWaveRow(text(TextKey.RESET_SETTINGS))
        assertEquals(listOf("user:onyourwave"), radioSeeds((reset.first() as Shelf.Item).media as Radio))
    }

    private suspend fun List<Shelf>.openWaveRow(title: String): List<Shelf> =
        checkNotNull(filterIsInstance<Shelf.Category>().single { it.title == title }.feed).pagedDataOfFirst().loadAll()

    @Test(timeout = 10000)
    fun paginatesSameSessionAndSkipsSeedDuplicatesAndUnavailableTracks() = runBlocking {
        val requests = mutableListOf<String>()
        val api = radioApi { request ->
            assertEquals("POST", request.method)
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val path = request.url.encodedPath.also { requests += it }
            if (path == "/rotor/session/new") {
                assertEquals(Json.parseToJsonElement("""{"seeds":["track:1"],"includeTracksInResponse":true,"interactive":true}"""),
                    Json.parseToJsonElement(body))
                """{"radioSessionId":"session-test","sequence":[{"track":{"id":"1","title":"Seed"}},
                    {"track":{"id":"2","title":"First"}},{"track":{"id":"3","title":"Unavailable","available":false}}]}"""
            } else {
                assertEquals("/rotor/session/session-test/tracks", path)
                assertEquals(Json.parseToJsonElement("""{"queue":["1","2"]}"""), Json.parseToJsonElement(body))
                """{"sequence":[{"track":{"id":"2","title":"Duplicate"}},{"track":{"id":"4","title":"Next"}}]}"""
            }
        }
        val client = YandexMusicRadioClient(api, session)
        val page = client.loadTracks(client.radio(Track("1:9", "Seed"), null)).pagedDataOfFirst()
        val first = page.loadPage(null)
        assertEquals(listOf("2"), first.data.map { it.id })
        val next = page.loadPage(checkNotNull(first.continuation))
        assertEquals(listOf("4"), next.data.map { it.id })
        assertNotNull(next.continuation)
        assertEquals(listOf("/rotor/session/new", "/rotor/session/session-test/tracks"), requests)
    }

    @Test(timeout = 10000)
    fun newWavePromotesOnlyFirstUnfamiliarTrackAndPreservesOrderWhenAllAreKnown() = runBlocking {
        val api = radioApi { request ->
            assertEquals("/rotor/session/new", request.url.encodedPath)
            """{"radioSessionId":"session-test","sequence":[{"track":{"id":"1","title":"First"}},{"track":{"id":"2","title":"Second"}},{"track":{"id":"3","title":"Third"}}]}"""
        }
        val wave = Radio("user:onyourwave", "My Wave")
        val client = YandexMusicRadioClient(api, session)
        suspend fun order(radio: Radio = wave) = client.loadTracks(radio).pagedDataOfFirst().loadAll().map { it.id }
        assertEquals(listOf("1", "2", "3"), order())
        val seeds = radioSeeds(wave)
        session.rememberWaveTrack(session.accountEpoch, seeds, "1")
        assertEquals(listOf("2", "1", "3"), order())
        assertEquals(listOf("1", "2", "3"), order(wave.copy(extras = mapOf("wave.language" to "settingLanguage:russian"))))
        session.rememberWaveTrack(session.accountEpoch, seeds, "2")
        session.rememberWaveTrack(session.accountEpoch, seeds, "3")
        assertEquals(listOf("1", "2", "3"), order())
    }

    @Test(timeout = 10000)
    fun endsBulkLoadingAndResumesWaveWithSameSession() = runBlocking {
        var starts = 0
        var trackId = 0
        val api = radioApi { request ->
            val track = """{"track":{"id":"${++trackId}","title":"Track"}}"""
            when (request.url.encodedPath) {
                "/rotor/session/new" -> {
                    starts++
                    """{"radioSessionId":"session-test","sequence":[$track]}"""
                }
                "/rotor/session/session-test/tracks" -> """{"sequence":[$track]}"""
                else -> error("Unexpected request")
            }
        }
        val client = YandexMusicRadioClient(api, session)
        val wave = Radio("user:onyourwave", "My Wave", extras = mapOf("wave.language" to "settingLanguage:russian"))
        val firstTracks = client.loadTracks(wave).pagedDataOfFirst().loadAll()
        assertEquals(listOf("1"), firstTracks.map { it.id })
        val resumed = client.radio(firstTracks.last(), wave)
        assertEquals(radioSeeds(wave), radioSeeds(resumed))
        assertEquals(listOf("2"), client.loadTracks(resumed).pagedDataOfFirst().loadPage(null).data.map { it.id })
        assertEquals(1, starts)
        session.user = null
        assertNull(client.radio(firstTracks.last(), wave).extras["yandex.radio.resume"])
    }

    private fun radioApi(result: (Request) -> String) = YandexMusicRadioApi(OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            assertEquals("OAuth test", request.header("Authorization"))
            assertNotNull(request.header("X-Yandex-Music-Client"))
            val body = try {
                result(request)
            } catch (e: AssertionError) {
                throw java.io.IOException("Unexpected radio request", e)
            } catch (e: IllegalStateException) {
                throw java.io.IOException("Unexpected radio request", e)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Test")
                .body("""{"result":$body}""".toResponseBody()).build()
        }.build())
}
