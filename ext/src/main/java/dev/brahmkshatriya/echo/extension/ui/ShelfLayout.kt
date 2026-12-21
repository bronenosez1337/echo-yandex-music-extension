package dev.brahmkshatriya.echo.extension.ui

import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.settings.SettingList
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.extension.i18n.TextKey

internal enum class ShelfLayout(
    private val value: String,
    private val label: TextKey,
    private val shelfType: Shelf.Lists.Type,
) {
    GRID("grid", TextKey.SHELF_LAYOUT_GRID, Shelf.Lists.Type.Grid),
    LINEAR("linear", TextKey.SHELF_LAYOUT_LINEAR, Shelf.Lists.Type.Linear);

    fun applyTo(shelf: Shelf): Shelf = when (shelf) {
        is Shelf.Lists.Items -> shelf.copy(type = shelfType)
        is Shelf.Lists.Categories -> shelf.copy(type = shelfType)
        else -> shelf
    }

    companion object {
        const val KEY = "shelf"
        private const val LEGACY_KEY = "waveSuggestionsLayout"
        val DEFAULT = GRID

        private fun find(value: String?): ShelfLayout? = entries.firstOrNull { it.value == value }

        fun read(getString: (String) -> String?): ShelfLayout =
            find(getString(KEY)) ?: find(getString(LEGACY_KEY)) ?: DEFAULT

        fun setting(current: ShelfLayout) = SettingList(
            title = text(TextKey.SHELF_LAYOUT),
            key = KEY,
            summary = text(TextKey.SHELF_LAYOUT_DESCRIPTION),
            entryTitles = entries.map { text(it.label) },
            entryValues = entries.map { it.value },
            defaultEntryIndex = current.ordinal,
        )
    }
}
