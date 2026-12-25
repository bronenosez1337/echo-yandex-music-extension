package dev.brahmkshatriya.echo.extension.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException

internal class YandexIdApi(private val transport: YandexMusicTransport) {
    suspend fun avatarUrl(token: String): String? {
        val lookup = withTimeoutOrNull(2_000) { lookupAvatar(token) } ?: Lookup("timeout")
        if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexIdAvatar: GET /info ${lookup.status}")
        return lookup.url
    }

    private suspend fun lookupAvatar(token: String): Lookup {
        val profile = try {
            val request = Request.Builder().url(PROFILE_URL)
                .header("Authorization", "OAuth $token").build()
            transport.json(request, "profile photo") as? JsonObject
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: YandexMusicHttpFailure) {
            return Lookup("HTTP=${failure.status}")
        } catch (_: IOException) {
            return Lookup("network_error")
        } catch (_: IllegalStateException) {
            return Lookup("invalid_response")
        } ?: return Lookup("invalid_response")

        if ((profile["is_avatar_empty"] as? JsonPrimitive)?.booleanOrNull == true) return Lookup("no_photo")
        val id = (profile["default_avatar_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() } ?: return Lookup("avatar_id_missing")
        if (!AVATAR_ID.matches(id)) return Lookup("avatar_id_invalid")
        val url = AVATAR_BASE.newBuilder().apply { id.split('/').forEach { addPathSegment(it) } }
            .addPathSegment("islands-200").build().toString()
        return Lookup("cover_ready", url)
    }

    private data class Lookup(val status: String, val url: String? = null)

    private companion object {
        val PROFILE_URL = "https://login.yandex.ru/info?format=json".toHttpUrl()
        val AVATAR_BASE = "https://avatars.yandex.net/get-yapic/".toHttpUrl()
        val AVATAR_ID = Regex("[A-Za-z0-9_-]{1,128}(?:/[A-Za-z0-9_-]{1,128})?")
    }
}
