package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal class YandexMusicHttpFailure(val status: Int, operation: String) :
    IllegalStateException("Yandex Music $operation failed (HTTP $status)")

/** Transport for the Music API. Endpoint classes decide which response shape to accept. */
internal class YandexMusicTransport(private val http: OkHttpClient) {
    private val base = "https://api.music.yandex.net/".toHttpUrl()

    fun endpoint(vararg segments: String) = base.newBuilder().apply {
        segments.forEach { addPathSegment(it) }
    }

    suspend fun text(request: Request, operation: String): String =
        execute(request, operation) { it.body.string() }

    suspend fun json(request: Request, operation: String): JsonElement =
        execute(request, operation) { decodeYandexJson(it.body.string()) }

    suspend fun result(request: Request, operation: String, logPath: String? = null): JsonElement? =
        execute(request, operation, logPath) { (decodeYandexJson(it.body.string()) as? JsonObject)?.get("result") }

    suspend fun requireSuccess(request: Request, operation: String) {
        execute(request, operation) { }
    }

    private suspend fun <T> execute(
        request: Request, operation: String, logPath: String? = null, read: (Response) -> T,
    ): T = http.newCall(request).await().use { response ->
        if (logPath != null) println("YandexMusicLibrary: ${request.method} $logPath HTTP ${response.code}")
        if (!response.isSuccessful) throw YandexMusicHttpFailure(response.code, operation)
        read(response)
    }
}
