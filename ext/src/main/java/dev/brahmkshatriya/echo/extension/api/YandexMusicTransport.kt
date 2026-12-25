package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.CookieJar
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

    suspend fun result(request: Request, operation: String, logPath: String? = null, logTag: String = "YandexMusicLibrary"): JsonElement? =
        execute(request, operation, logPath, logTag) { (decodeYandexJson(it.body.string()) as? JsonObject)?.get("result") }

    suspend fun requireSuccess(request: Request, operation: String) {
        execute(request, operation) { }
    }

    private suspend fun <T> execute(
        request: Request, operation: String, logPath: String? = null, logTag: String = "YandexMusicLibrary", read: (Response) -> T,
    ): T = http.withResponse(request) { response ->
        if (EXTENSION_DIAGNOSTICS_ENABLED && logPath != null) println("$logTag: ${request.method} $logPath HTTP ${response.code}")
        if (!response.isSuccessful) throw YandexMusicHttpFailure(response.code, operation)
        read(response)
    }
}

/** Clip player calls must not forward authorization on redirects or use session cookies. */
internal class YandexMusicClipTransport(http: OkHttpClient) {
    private val playerHttp = http.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES).build()

    suspend fun fetch(request: Request): PlayerResponse = playerHttp.withResponse(request) { response ->
        PlayerResponse(response.code, if (response.isSuccessful) response.body.string() else null)
    }

    class PlayerResponse(val status: Int, val body: String?)
}

private suspend fun <T> OkHttpClient.withResponse(request: Request, read: (Response) -> T): T =
    newCall(request).await().use(read)
