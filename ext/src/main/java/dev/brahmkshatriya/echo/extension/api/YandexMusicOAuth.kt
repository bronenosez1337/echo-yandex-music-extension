package dev.brahmkshatriya.echo.extension.api

import okhttp3.HttpUrl.Companion.toHttpUrl

internal object YandexMusicOAuth {
    fun implicitAuthorizationUrl(state: String): String {
        check(Config.CLIENT_ID.isNotBlank()) { "Yandex OAuth is not configured" }
        return "https://oauth.yandex.ru/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "token")
            .addQueryParameter("client_id", Config.CLIENT_ID)
            .addQueryParameter("redirect_uri", "https://music.yandex.ru/")
            .addQueryParameter("state", state)
            .build().toString()
    }



    private object Config {
        const val CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
    }
}
