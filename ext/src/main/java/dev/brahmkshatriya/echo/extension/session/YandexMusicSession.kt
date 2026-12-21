package dev.brahmkshatriya.echo.extension.session

import dev.brahmkshatriya.echo.common.models.User
import java.util.UUID

internal class YandexMusicSession {
    private val waveHistory = linkedSetOf<PlayedWaveTrack>()

    @Synchronized
    fun rememberWaveTrack(epoch: String, seeds: List<String>, trackId: String) {
        if (epoch != accountEpoch) return
        val entry = PlayedWaveTrack(epoch, seeds, trackId.substringBefore(':'))
        waveHistory.remove(entry)
        waveHistory.add(entry)
        if (waveHistory.size > 20) waveHistory.remove(waveHistory.first())
    }

    @Synchronized
    fun recentWaveTracks(epoch: String, seeds: List<String>): Set<String> = waveHistory
        .filter { it.epoch == epoch && it.seeds == seeds }.mapTo(mutableSetOf()) { it.id }

    private data class PlayedWaveTrack(val epoch: String, val seeds: List<String>, val id: String)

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
            if (!sameCredentials) waveHistory.clear()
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
