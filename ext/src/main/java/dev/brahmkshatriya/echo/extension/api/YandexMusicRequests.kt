package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.Request

internal object YandexMusicRequests {
    fun request(token: String, url: HttpUrl) = Request.Builder()
        .url(url)
        .header("Authorization", "OAuth $token")
        .header("Accept-Language", MenuLocalization.languageCode())
        .header("X-Yandex-Music-Client", "YandexMusicAndroid/24023621")
}

internal fun decodeYandexJson(body: String) = try {
    Json.parseToJsonElement(body)
} catch (_: SerializationException) {
    error("Invalid Yandex response JSON")
}
