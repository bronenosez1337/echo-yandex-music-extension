package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class YandexMusicRadioApi(private val http: OkHttpClient) {
    class HttpFailure(val status: Int, operation: String) :
        IllegalStateException("Yandex Music $operation failed (HTTP $status)")

    private val base = "https://api.music.yandex.net/rotor/".toHttpUrl()

    suspend fun recommended(token: String) = call(token, "recommended stations", "stations", "dashboard")

    suspend fun waveSettings(token: String) = call(
        token, "wave settings", "wave", "settings", waveSeed = "user:onyourwave",
    )

    suspend fun start(token: String, seeds: List<String>) =
        call(token, "start radio", "session", "new", body = buildJsonObject {
            putJsonArray("seeds") { seeds.forEach { add(it) } }
            put("includeTracksInResponse", true)
            put("interactive", true)
        })

    suspend fun next(token: String, id: String, queue: List<String>) =
        call(token, "next radio tracks", "session", id, "tracks", body = buildJsonObject {
            putJsonArray("queue") { queue.forEach { add(it) } }
        })

    suspend fun feedback(
        token: String, id: String, batchId: String?, type: String, timestamp: String,
        trackId: String? = null, playedSeconds: Double? = null,
    ): Boolean = result(token, "radio feedback", arrayOf("session", id, "feedback"), body = buildJsonObject {
        if (batchId != null) put("batchId", batchId)
        put("event", buildJsonObject {
            put("type", type)
            put("timestamp", timestamp)
            if (trackId != null) put("trackId", trackId)
            if (playedSeconds != null) put("totalPlayedSeconds", playedSeconds)
        })
    }) == JsonPrimitive(true)

    private suspend fun call(
        token: String, operation: String, vararg path: String, waveSeed: String? = null,
        body: JsonObject? = null,
    ): JsonObject = result(token, operation, path, waveSeed, body) as? JsonObject
        ?: error("Invalid Yandex Music $operation response")

    private suspend fun result(
        token: String, operation: String, path: Array<out String>, waveSeed: String? = null,
        body: JsonObject? = null,
    ): JsonElement? {
        val url = base.newBuilder().apply {
            path.forEach { addPathSegment(it) }
            if (waveSeed != null) addQueryParameter("seeds", waveSeed)
        }.build()
        val request = Request.Builder().url(url)
            .header("Authorization", "OAuth $token")
            .header("X-Yandex-Music-Client", "YandexMusicAndroid/24023621")
            .header("Accept-Language", "ru")
            .apply { if (body != null) post(body.toString().toRequestBody("application/json".toMediaType())) }
            .build()
        return http.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw HttpFailure(response.code, operation)
            // Don't include excerpts of service responses (or signed URLs) in parsing errors.
            val parsed = try {
                Json.parseToJsonElement(response.body.string()) as? JsonObject
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
            parsed?.get("result")
        }
    }
}
