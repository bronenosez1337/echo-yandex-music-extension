package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.Shelf
import kotlinx.coroutines.CancellationException
import java.io.IOException
import dev.brahmkshatriya.echo.extension.api.YandexMusicRadioApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.objects
import dev.brahmkshatriya.echo.extension.mapping.recommendedStations
import dev.brahmkshatriya.echo.extension.mapping.stationSeed
import dev.brahmkshatriya.echo.extension.mapping.text
import kotlinx.serialization.json.JsonObject

internal const val WAVE = "user:onyourwave"
private enum class WaveFilter(val key: String, val title: String, val defaultLabel: String) {
    ACTIVITY("activity", "Занятие", "Без занятия"),
    MOOD("moodEnergy", "Настроение", "Любое"),
    LANGUAGE("language", "Язык", "Любой"),
    DIVERSITY("diversity", "Разнообразие", "По умолчанию"),
}

internal fun radioSeeds(radio: Radio): List<String> = if (radio.id != WAVE) listOf(radio.id) else
    (listOf(WAVE) + WaveFilter.entries.mapNotNull { radio.extras["wave.${it.key}"] }).distinct()

internal class YandexMusicWaveScreen(
    private val api: YandexMusicRadioApi,
    private val session: YandexMusicSession,
) {
    fun homeCards(): List<Shelf> = listOf(
        Shelf.Item(waveRadio(emptyMap(), title = "Моя волна", defaultSubtitle = "Играть без фильтров")),
        Shelf.Category(
            id = "my-wave-settings",
            title = "Настройки волны",
            subtitle = "Занятие, настроение, язык",
            image = WaveArtwork.settings,
            //backgroundColor = "#A365EF",
            feed = Screen().overview(emptyMap()),
        ),
    )

    private data class Choice(val title: String, val seed: String)

    private inner class Screen {
        private val account = session.snapshot
        private val settings = PagedData.Single { listOf(api.waveSettings(account.requireToken())) }
        private val stations = PagedData.Single {
            api.recommended(account.requireToken()).recommendedStations().filter { it.id != WAVE }
        }

        fun overview(selected: Map<String, Choice>): Feed<Shelf> = feed {
            val recommended = optionalRadioData { stations.loadAll() }
            buildList {
                add(Shelf.Item(waveRadio(selected, title = "Запустить Мою волну")))
                for (filter in WaveFilter.entries) {
                    add(Shelf.Category(
                        id = "wave-filter:${filter.key}:${selectionId(selected)}",
                        title = filter.title,
                        subtitle = selected[filter.key]?.title ?: filter.defaultLabel,
                        feed = picker(filter, selected),
                    ))
                }
                if (selected.isNotEmpty()) {
                    add(Shelf.Category("wave-reset", "Сбросить настройки", feed = overview(emptyMap())))
                }
                if (!recommended.isNullOrEmpty()) {
                    add(Shelf.Lists.Items("wave-stations", "Рекомендованные станции", recommended))
                } else {
                    val message = if (recommended == null) "Не удалось загрузить станции" else "Нет рекомендаций"
                    add(Shelf.Category("wave-stations-unavailable", "Рекомендованные станции", subtitle = message))
                }
            }
        }

        private fun picker(filter: WaveFilter, selected: Map<String, Choice>): Feed<Shelf> = feed {
            val options = choices(settings.loadAll().single(), filter)
            if (options.isEmpty()) {
                listOf(Shelf.Category("wave-no-options:${filter.key}", "Нет доступных вариантов"))
            } else {
                (listOf(null) + options).mapIndexed { index, choice ->
                    val checked = choice?.seed == selected[filter.key]?.seed
                    val updated = if (choice == null) selected - filter.key else selected + (filter.key to choice)
                    val label = choice?.title ?: filter.defaultLabel
                    Shelf.Category(
                        id = "wave-option:${filter.key}:$index:${selectionId(updated)}",
                        title = if (checked) "✓ $label" else label,
                        subtitle = if (checked) "Выбрано" else null,
                        feed = overview(updated),
                    )
                }
            }
        }

        private fun feed(load: suspend () -> List<Shelf>): Feed<Shelf> = Feed(emptyList()) {
            Feed.Data(PagedData.Single {
                check(session.accountEpoch == account.epoch) { "Откройте «Мою волну» заново после смены аккаунта" }
                load()
            }, Feed.Buttons.EMPTY)
        }
    }

    private fun selectionId(selected: Map<String, Choice>): String =
        WaveFilter.entries.joinToString("|") { selected[it.key]?.seed.orEmpty() }

    private suspend fun <T> optionalRadioData(load: suspend () -> T): T? = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    private fun waveRadio(
        selected: Map<String, Choice>, title: String, defaultSubtitle: String? = null,
    ) = Radio(
        id = WAVE,
        title = title,
        cover = WaveArtwork.play,
        subtitle = selected.values.joinToString(" · ") { it.title }.ifEmpty { defaultSubtitle },
        extras = selected.map { (key, value) -> "wave.$key" to value.seed }.toMap(),
        isShareable = false,
    )

    private fun choices(settings: JsonObject, filter: WaveFilter): List<Choice> = if (filter == WaveFilter.ACTIVITY) {
        settings.objects("blocks").flatMap { it.objects("items") }.mapNotNull { station ->
            val seed = station.stationSeed()?.takeIf { it != WAVE } ?: return@mapNotNull null
            val label = station.text("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Choice(label, seed)
        }.distinctBy { it.seed }
    } else {
        settings.obj("settingRestrictions")?.obj(filter.key)?.objects("possibleValues").orEmpty()
            .mapNotNull { option ->
                if (option.text("unspecified") == "true") return@mapNotNull null
                val seed = option.text("serializedSeed")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = option.text("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Choice(label, seed)
            }.distinctBy { it.seed }
    }
}
