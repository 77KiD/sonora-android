package org.sonora.personal.data.core

import android.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.sonora.personal.Themes
import org.sonora.personal.data.Container
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.ThemeRepository
import org.sonora.personal.data.ThemeState
import org.sonora.personal.ui.theme.paletteOf

/** The chosen theme's colours (the old `themeId()` and the reading half of `applyPalette()`). Painting the
 *  window and its bars is the shell's part. */
internal class EngineThemeRepository(private val c: Container) : ThemeRepository {
    private val shown by lazy { MutableStateFlow(read()) }

    override val theme: StateFlow<ThemeState> get() = shown

    override fun choose(id: String) {
        c.settings.set(Prefs.Theme, id)
        shown.value = read()
    }

    override fun refresh() {
        shown.value = read()
    }

    override fun isLink(text: String): Boolean = Themes.isLink(text)

    private fun read(): ThemeState {
        val id = c.settings.get(Prefs.Theme)
        // The window's own context says whether the phone is dark, as it did when the activity read the palette
        // itself; before there is a window the application's does.
        val colors: Map<String, Int> = c.platform.withActivity { Themes.palette(it, id) } ?: Themes.palette(c.app, id)
        // A theme that names no background is drawn on grey, and grey is what its lightness is measured by.
        val light = Themes.light(colors["background"] ?: Color.GRAY)
        return ThemeState(id, paletteOf(colors, light))
    }
}
