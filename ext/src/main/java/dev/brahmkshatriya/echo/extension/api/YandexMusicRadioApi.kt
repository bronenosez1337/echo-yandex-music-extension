package dev.brahmkshatriya.echo.extension.api

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

internal class YandexMusicRadioApi(private val transport: YandexMusicTransport) {
    constructor(http: OkHttpClient) : this(YandexMusicTransport(http))

    suspend fun waveSuggestions(token: String, seed: String): JsonObject {
        // The Wheel web endpoint returns its items at the root, not under result.
        val url = transport.endpoint("wheel", "new").host("api.music.yandex.ru").build()
        val body = buildJsonObject {
            put("context", buildJsonObject {
                put("type", "WAVE")
                put("data", buildJsonObject { putJsonArray("seeds") { add(seed) } })
            })
            putJsonArray("feedbacks") { }
        }
        val request = YandexMusicRequests.request(token, url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return transport.json(request, "wave suggestions") as? JsonObject
            ?: error("Invalid Yandex Music wave suggestions response")
    }

    suspend fun recommended(token: String) = call(token, "recommended stations", "stations", "dashboard")

    suspend fun waveSettings(token: String) = call(
        token, "wave settings", "wave", "settings", waveSeed = "user:onyourwave",
    )

    suspend fun start(token: String, seeds: List<String>, played: List<String> = emptyList()) =
        call(token, "start radio", "session", "new", body = buildJsonObject {
            putJsonArray("seeds") { seeds.forEach { add(it) } }
            if (played.isNotEmpty()) putJsonArray("queue") { played.forEach { add(it) } }
            put("includeTracksInResponse", true)
            put("interactive", true)
        })

    suspend fun next(token: String, id: String, played: List<String>) =
        call(token, "next radio tracks", "session", id, "tracks", body = buildJsonObject {
            putJsonArray("queue") { played.forEach { add(it) } }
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
    }).let { it == JsonPrimitive(true) || it is JsonObject }

    private suspend fun call(
        token: String, operation: String, vararg path: String, waveSeed: String? = null,
        body: JsonObject? = null,
    ): JsonObject = result(token, operation, path, waveSeed, body) as? JsonObject
        ?: error("Invalid Yandex Music $operation response")

    private suspend fun result(
        token: String, operation: String, path: Array<out String>, waveSeed: String? = null,
        body: JsonObject? = null,
    ): JsonElement? {
        val url = transport.endpoint("rotor", *path).apply {
            if (waveSeed != null) addQueryParameter("seeds", waveSeed)
        }.build()
        val request = YandexMusicRequests.request(token, url)
            .apply { if (body != null) post(body.toString().toRequestBody("application/json".toMediaType())) }
            .build()
        val logPath = when {
            path.contentEquals(arrayOf("session", "new")) -> "/rotor/session/new"
            path.size == 3 && path[0] == "session" -> "/rotor/session/{sessionId}/${path[2]}"
            else -> "/rotor/{endpoint}"
        }
        return transport.result(request, operation, logPath, "YandexRotor")
            ?: error("Missing Yandex Music $operation result")
    }
}
