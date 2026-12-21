package dev.brahmkshatriya.echo.extension.api

import okhttp3.HttpUrl
import okhttp3.Request
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal class YandexMusicPlaybackApi(private val transport: YandexMusicTransport) {
    suspend fun fileInfo(token: String, trackId: String): String {
        val ts = System.currentTimeMillis() / 1000
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(FILE_INFO_SIGN_KEY.toByteArray(Charsets.UTF_8), algorithm))
        }
        val message = "$ts${trackId}lossless${FILE_CODECS.replace(",", "")}encraw"
        val sign = java.util.Base64.getEncoder().withoutPadding().encodeToString(mac.doFinal(message.toByteArray(Charsets.UTF_8)))
        val url = transport.endpoint("get-file-info")
            .addQueryParameter("ts", ts.toString())
            .addQueryParameter("trackId", trackId)
            .addQueryParameter("quality", "lossless")
            .addQueryParameter("codecs", FILE_CODECS)
            .addQueryParameter("transports", "encraw")
            .addQueryParameter("sign", sign)
            .build()
        val request = YandexMusicRequests.request(token, url).build()
        return transport.text(request, "lossless lookup")
    }

    suspend fun downloadInfo(token: String, trackId: String): String {
        val url = transport.endpoint("tracks", trackId, "download-info").build()
        val request = Request.Builder().url(url)
            .header("Authorization", "OAuth $token")
            .header("User-Agent", MP3_USER_AGENT)
            .header("Content-Type", "application/json")
            .build()
        return transport.text(request, "stream lookup")
    }

    suspend fun legacyDownloadInfo(url: HttpUrl): String =
        transport.text(Request.Builder().url(url).header("User-Agent", MP3_USER_AGENT).build(), "stream resolution")

    private companion object {
        const val MP3_USER_AGENT = "Yandex-Music-API"
        const val FILE_CODECS = "flac,flac-mp4,mp3,aac,he-aac,aac-mp4,he-aac-mp4"
        const val FILE_INFO_SIGN_KEY = "p93jhgh689SBReK6ghtw62"
    }
}
