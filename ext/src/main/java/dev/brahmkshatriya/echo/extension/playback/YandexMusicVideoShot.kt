package dev.brahmkshatriya.echo.extension.playback

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Streamable.Media.Companion.toBackgroundMedia
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object YandexMusicVideoShot {
    const val EXTRA = "yandexBackgroundVideo"
    const val DISABLE_KEY = "disableVideoShots"

    fun url(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { if ("://" in it) it else "https://${it.removePrefix("//")}" }
        ?.toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.username.isEmpty() && it.password.isEmpty()
        }?.toString()

    fun background(trackId: String, value: String?): Streamable? = url(value)?.let {
        Streamable.background("yandex-video:$trackId", 0, text(TextKey.VIDEO_SHOT), mapOf(EXTRA to it))
    }

    fun resolve(stream: Streamable): Streamable.Media.Background =
        requireNotNull(url(stream.extras[EXTRA])) { "Missing Yandex Music video shot" }.toBackgroundMedia()
}
