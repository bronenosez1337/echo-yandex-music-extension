package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Feed.Companion.pagedDataOfFirst
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.TrackDetails
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicRadioApi
import dev.brahmkshatriya.echo.extension.clients.YandexMusicRadioClient
import dev.brahmkshatriya.echo.extension.radio.YandexMusicRadioFeedbackClient
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class YandexMusicRadioFeedbackTest {
    @Test(timeout = 10000)
    fun reportsOnlyActualRadioPlaybackWithBatchAndExcludesPausedTime() = runBlocking {
        val reports = mutableListOf<String>()
        val api = YandexMusicRadioApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (status, result) = when (request.url.encodedPath) {
                "/rotor/session/new" -> 200 to """{"radioSessionId":"session","batchId":"first","sequence":[{"track":{"id":"1","title":"First"}}]}"""
                "/rotor/session/session/tracks" -> 200 to """{"batchId":"second","sequence":[{"track":{"id":"2","title":"Second"}}]}"""
                "/rotor/session/session/feedback" -> {
                    val buffer = Buffer().also { request.body!!.writeTo(it) }
                    val body = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
                    val event = body.getValue("event").jsonObject
                    val fields = listOf(body["batchId"], event["type"], event["trackId"], event["totalPlayedSeconds"])
                    reports += fields.joinToString(":") { it?.jsonPrimitive?.content.orEmpty() }
                    // Even a rejected feedback request must not stop the next event.
                    when (event["type"]?.jsonPrimitive?.content) {
                        "radioStarted" -> 200 to "{}"
                        "skip" -> 500 to "false"
                        else -> 200 to "true"
                    }
                }
                else -> 404 to "false"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test")
                .body("""{"result":$result}""".toResponseBody()).build()
        }.build())
        val session = YandexMusicSession().apply {
            user = User("1", "Test", extras = mapOf(YandexMusicSession.TOKEN to "test"))
        }
        val radio = Radio("user:onyourwave", "Wave")
        val client = YandexMusicRadioClient(api, session)
        val pages = client.loadTracks(radio).pagedDataOfFirst()
        val firstPage = pages.loadPage(null)
        val resumed = client.radio(firstPage.data.single(), radio)
        val secondPage = client.loadTracks(resumed).pagedDataOfFirst().loadPage(null)
        val first = TrackDetails("test", firstPage.data.single(), radio, 0, 30_000)
        val second = TrackDetails("test", secondPage.data.first(), radio, 0, 10_000)
        var now = 0L
        val tracker = YandexMusicRadioFeedbackClient(api, session) { now }
        tracker.onPlayingStateChanged(first.copy(context = null), true)
        tracker.onTrackChanged(first)
        tracker.onPlayingStateChanged(first, false)
        assertEquals(emptyList<String>(), session.playedRadioTracks(session.accountEpoch, listOf(radio.id)))
        assertEquals(emptyList<String>(), reports)
        tracker.onPlayingStateChanged(first, true)
        assertEquals(listOf("1"), session.playedRadioTracks(session.accountEpoch, listOf(radio.id)))
        now = 2_000
        tracker.onPlayingStateChanged(first.copy(currentPosition = 2_000), false)
        now = 7_000
        tracker.onPlayingStateChanged(first.copy(currentPosition = 2_000), true)
        now = 8_000
        tracker.onTrackChanged(null)
        now = 8_500
        tracker.onTrackChanged(second)
        tracker.onPlayingStateChanged(second, true)
        now = 18_500
        tracker.onTrackChanged(null)
        assertEquals(listOf(
            "first:radioStarted::", "first:trackStarted:1:", "first:skip:1:3.0",
            "second:trackStarted:2:", "second:trackFinished:2:10.0",
        ), reports)
        session.user = null
        tracker.onPlayingStateChanged(first, true)
        assertEquals(5, reports.size)
    }
}
