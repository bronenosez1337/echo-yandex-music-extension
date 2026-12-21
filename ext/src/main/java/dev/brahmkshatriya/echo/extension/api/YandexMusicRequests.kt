package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.Request

internal object YandexMusicRequests {
    private const val USER_AGENT = "Yandex-Music-API"

    fun mediaRequest(url: HttpUrl) = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)

    fun authenticatedRequest(token: String, url: HttpUrl) = mediaRequest(url)
        .header("Authorization", "OAuth $token")
        // OkHttp uses the body media type for requests that carry a body.
        .header("Content-Type", "application/json")

    fun request(token: String, url: HttpUrl) = authenticatedRequest(token, url)
        .header("Accept-Language", MenuLocalization.languageCode())
        .header("X-Yandex-Music-Client", "DESKTOP_CLIENT")
        //.header("X-Yandex-Music-Client", "YandexMusicAndroid/24023621")
}

internal fun decodeYandexJson(body: String) = try {
    Json.parseToJsonElement(body)
} catch (_: SerializationException) {
    error("Invalid Yandex response JSON")
}
