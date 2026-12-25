package dev.brahmkshatriya.echo.extension.session

import dev.brahmkshatriya.echo.common.models.User
import java.util.UUID

internal class YandexMusicSession {
    private val radioHistory = linkedSetOf<PlayedRadioTrack>()

    @Synchronized
    fun rememberRadioTrack(epoch: String, seeds: List<String>, trackId: String) {
        if (epoch != accountEpoch) return
        val entry = PlayedRadioTrack(epoch, seeds, trackId.substringBefore(':'))
        radioHistory.remove(entry)
        radioHistory.add(entry)
        if (radioHistory.size > 20) radioHistory.remove(radioHistory.first())
    }

    @Synchronized
    fun playedRadioTracks(epoch: String, seeds: List<String>): List<String> = radioHistory
        .filter { it.epoch == epoch && it.seeds == seeds }.map { it.id }

    private data class PlayedRadioTrack(val epoch: String, val seeds: List<String>, val id: String)

    class AccountSnapshot(val user: User?, val epoch: String) {
        val token: String? = user?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }

        fun requireToken(message: String = "Sign in to Yandex Music to play tracks"): String =
            token ?: error(message)
    }

    @Volatile
    var snapshot = AccountSnapshot(null, UUID.randomUUID().toString())
        private set

    val accountEpoch: String get() = snapshot.epoch
    var user: User?
        get() = snapshot.user
        @Synchronized set(value) {
            val previous = snapshot
            val sameCredentials = previous.user?.id == value?.id &&
                previous.token == value?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
            if (!sameCredentials) radioHistory.clear()
            snapshot = AccountSnapshot(value, if (sameCredentials) previous.epoch else UUID.randomUUID().toString())
        }
    val token: String? get() = snapshot.token
    val canLikeTracks: Boolean get() = token != null

    fun requireAccount(errorMessage: String): Pair<String, String> {
        val account = snapshot
        return (account.user?.id ?: error(errorMessage)) to account.requireToken(errorMessage)
    }

    fun playbackAccount(): AccountSnapshot = snapshot.also { it.requireToken() }
    fun playbackToken(): String = snapshot.requireToken()

    companion object {
        const val TOKEN = "token"
    }
}
