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
import dev.brahmkshatriya.echo.extension.radio.ROTOR_PLAYBACK_REF
import dev.brahmkshatriya.echo.extension.radio.RotorPlaybackRef
import dev.brahmkshatriya.echo.extension.radio.YandexMusicWaveScreen
import dev.brahmkshatriya.echo.extension.radio.radioSeeds
import dev.brahmkshatriya.echo.extension.ui.ShelfLayout
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.extension.i18n.TextKey
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    fun autoRadioKeepsOriginalSeedWhenEchoDropsResumeExtras() = runBlocking {
        var requestedSeeds: List<String>? = null
        val api = radioApi { request ->
            if (request.url.encodedPath == "/rotor/session/new") {
                val body = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
                requestedSeeds = body.getValue("seeds").jsonArray.map { it.jsonPrimitive.content }
                """{"radioSessionId":"new-session","sequence":[{"track":{"id":"8","title":"Other track"}}]}"""
            } else error("Unexpected request")
        }
        val original = Radio("artist:900", "Artist radio")
        val resumed = YandexMusicRadioClient(api, session).radio(Track("7", "Last radio track"), original)
        assertEquals("artist:900", resumed.id)
        YandexMusicRadioClient(api, session).loadTracks(resumed).pagedDataOfFirst().loadPage(null)
        assertEquals(listOf("artist:900"), requestedSeeds)
    }

    @Test(timeout = 10000)
    fun paginatesSameSessionAndKeepsRepeatsButSkipsSeedAndUnavailableTracks() = runBlocking {
        val requests = mutableListOf<String>()
        var nextTrackId = 4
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
                assertEquals(Json.parseToJsonElement("""{"queue":[]}"""), Json.parseToJsonElement(body))
                val id = (nextTrackId++).let { if (it < 6) 2 else it }
                """{"sequence":[{"track":{"id":"$id","title":"Next"}}]}"""
            }
        }
        val client = YandexMusicRadioClient(api, session)
        val page = client.loadTracks(client.radio(Track("1:9", "Seed"), null)).pagedDataOfFirst()
        val first = page.loadPage(null)
        assertEquals(listOf("2"), first.data.map { it.id })
        val next = page.loadPage(checkNotNull(first.continuation))
        assertEquals(listOf("2", "2", "6", "7", "8"), next.data.map { it.id })
        assertNotNull(next.continuation)
        assertEquals(listOf("/rotor/session/new", "/rotor/session/session-test/tracks",
            "/rotor/session/session-test/tracks", "/rotor/session/session-test/tracks",
            "/rotor/session/session-test/tracks", "/rotor/session/session-test/tracks"), requests)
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
        session.rememberRadioTrack(session.accountEpoch, seeds, "1")
        assertEquals(listOf("2", "1", "3"), order())
        assertEquals(listOf("1", "2", "3"), order(wave.copy(extras = mapOf("wave.language" to "settingLanguage:russian"))))
        session.rememberRadioTrack(session.accountEpoch, seeds, "2")
        session.rememberRadioTrack(session.accountEpoch, seeds, "3")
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
        assertEquals(listOf("2", "3", "4", "5", "6"), client.loadTracks(resumed).pagedDataOfFirst().loadPage(null).data.map { it.id })
        assertEquals(1, starts)
        session.user = null
        assertNull(client.radio(firstTracks.last(), wave).extras["yandex.radio.resume"])
    }

    @Test(timeout = 10000)
    fun restoresExpiredWaveWithPlayedHistoryAndUsesNewSessionForPlaybackAndResume() = runBlocking {
        var starts = 0
        val wave = Radio("user:onyourwave", "My Wave", extras = mapOf("wave.language" to "settingLanguage:russian"))
        val seeds = radioSeeds(wave)
        var nextTrackId = 4
        val api = radioApi { request ->
            val body = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
            when (request.url.encodedPath) {
                "/rotor/session/new" -> if (++starts == 1) {
                    assertNull(body["queue"])
                    """{"radioSessionId":"old","sequence":[{"track":{"id":"1","title":"Played"}},{"track":{"id":"2","title":"Only loaded"}}]}"""
                } else {
                    assertEquals(seeds, body.getValue("seeds").jsonArray.map { it.jsonPrimitive.content })
                    assertEquals(Json.parseToJsonElement("""["1"]"""), body["queue"])
                    """{"radioSessionId":"new","batchId":"new-batch","sequence":[{"track":{"id":"2","title":"Already loaded"}},{"track":{"id":"3","title":"New track"}}]}"""
                }
                "/rotor/session/old/tracks" -> {
                    assertEquals(Json.parseToJsonElement("""["1"]"""), body["queue"])
                    """{"unknownSession":true,"sequence":[{"track":{"id":"99","title":"Stale"}}]}"""
                }
                "/rotor/session/new/tracks" -> {
                    val id = nextTrackId++
                    """{"sequence":[{"track":{"id":"$id","title":"Next track"}}]}"""
                }
                else -> error("Unexpected request")
            }
        }
        val client = YandexMusicRadioClient(api, session)
        suspend fun page(radio: Radio) = client.loadTracks(radio).pagedDataOfFirst().loadPage(null)
        val first = page(wave)
        assertNull(first.continuation)
        assertEquals(listOf("1", "2"), first.data.map { it.id })
        session.rememberRadioTrack(session.accountEpoch, seeds, "1")
        val restored = page(client.radio(first.data.last(), wave))
        assertNull(restored.continuation)
        assertEquals(listOf("2", "3", "4", "5", "6", "7"), restored.data.map { it.id })
        val track = restored.data[1]
        val ref = Json.decodeFromString<RotorPlaybackRef>(track.extras.getValue(ROTOR_PLAYBACK_REF))
        assertEquals("new", ref.sessionId)
        assertEquals("new-batch", ref.batchId)
        assertEquals(listOf("8", "9", "10", "11", "12"), page(client.radio(track, wave)).data.map { it.id })
        assertEquals(2, starts)
    }

    @Test(timeout = 10000)
    fun stopsIfReplacementAlsoExpiresDuringStationPagination() = runBlocking {
        var starts = 0
        val api = radioApi { request ->
            when (request.url.encodedPath) {
                "/rotor/session/new" -> if (++starts == 1) {
                    """{"radioSessionId":"old","sequence":[{"track":{"id":"1","title":"First"}}]}"""
                } else {
                    """{"radioSessionId":"new","sequence":[{"track":{"id":"1","title":"Unavailable","available":false}}]}"""
                }
                "/rotor/session/old/tracks", "/rotor/session/new/tracks" -> """{"unknownSession":true}"""
                else -> error("Unexpected request")
            }
        }
        val client = YandexMusicRadioClient(api, session)
        val pages = client.loadTracks(Radio("genre:rock", "Rock")).pagedDataOfFirst()
        val first = pages.loadPage(null)
        val next = pages.loadPage(checkNotNull(first.continuation))
        assertTrue(next.data.isEmpty())
        assertNull(next.continuation)
        assertEquals(2, starts)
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
