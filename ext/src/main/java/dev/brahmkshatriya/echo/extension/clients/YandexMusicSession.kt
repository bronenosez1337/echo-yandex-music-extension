package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.models.User

internal class YandexMusicSession {
    var user: User? = null
    val token: String? get() = user?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
    val canLikeTracks: Boolean get() = token != null

    fun requireAccount(errorMessage: String): Pair<String, String> {
        val account = user ?: error(errorMessage)
        val token = account.extras[TOKEN]?.takeIf { it.isNotBlank() } ?: error(errorMessage)
        return account.id to token
    }

    fun playbackToken(): String = token ?: error("Sign in to Yandex Music to play tracks")

    companion object {
        const val TOKEN = "token"
    }
}
