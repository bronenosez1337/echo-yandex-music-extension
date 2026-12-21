package dev.brahmkshatriya.echo.extension.api

import okhttp3.HttpUrl
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec


internal class YandexMusicPlaybackApi(
    private val transport: YandexMusicTransport,
    private val losslessSignKey: String,
) {
    suspend fun fileInfo(token: String, trackId: String, userUid: String? = null): String? {
        if (losslessSignKey.isBlank()) return null
        val url = buildFileInfoUrl(trackId, System.currentTimeMillis() / 1000)
        val request = YandexMusicRequests.authenticatedRequest(token, url)
            .header("User-Agent", FILE_INFO_USER_AGENT)
            .header("x-yandex-music-client", FILE_INFO_CLIENT)
            .header("x-yandex-music-without-invocation-info", "1")
            .header("Referer", FILE_INFO_REFERER)
            .header("Origin", FILE_INFO_ORIGIN)
            .apply {
                if (userUid?.toLongOrNull()?.let { it > 0 } == true) {
                    header("x-yandex-music-multi-auth-user-id", userUid)
                }
            }
            .build()
        return transport.text(request, "lossless lookup")
    }

    private fun buildFileInfoUrl(trackId: String, ts: Long): HttpUrl =
        transport.endpoint("get-file-info")
            .addQueryParameter("ts", ts.toString())
            .addQueryParameter("trackId", trackId)
            .addQueryParameter("quality", "lossless")
            .addQueryParameter("codecs", FILE_CODECS)
            .addQueryParameter("transports", FILE_TRANSPORT)
            .addQueryParameter("sign", signRequest(ts, trackId))
            .build()

    private fun signRequest(ts: Long, trackId: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(losslessSignKey.toByteArray(Charsets.UTF_8), algorithm))
        }
        val message = "$ts${trackId}lossless${FILE_CODECS.replace(",", "")}$FILE_TRANSPORT"
        return java.util.Base64.getEncoder().withoutPadding().encodeToString(mac.doFinal(message.toByteArray(Charsets.UTF_8)))
    }

    suspend fun downloadInfo(token: String, trackId: String): String {
        val url = transport.endpoint("tracks", trackId, "download-info").build()
        val request = YandexMusicRequests.authenticatedRequest(token, url).build()
        return transport.text(request, "stream lookup")
    }

    suspend fun legacyDownloadInfo(url: HttpUrl): String =
        transport.text(YandexMusicRequests.mediaRequest(url).build(), "stream resolution")

    internal companion object {
        internal const val FILE_INFO_SIGN_KEY = "7tvSmFbyf5hJnIHhCimDDD"
        private const val FILE_TRANSPORT = "raw"
        private const val FILE_INFO_USER_AGENT = "YandexMusicAPI/1.0.0"
        private const val FILE_INFO_CLIENT = "YandexMusicWebNext/1.0.0"
        private const val FILE_INFO_REFERER = "https://music.yandex.ru/"
        private const val FILE_INFO_ORIGIN = "https://music.yandex.ru"
        private const val FILE_CODECS = "flac,aac,he-aac,mp3,flac-mp4,aac-mp4,he-aac-mp4"
    }
}
