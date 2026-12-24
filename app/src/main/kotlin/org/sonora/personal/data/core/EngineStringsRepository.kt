package org.sonora.personal.data.core

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.sonora.personal.Languages
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.LANGUAGE_NAMES
import org.sonora.personal.data.LANGUAGE_TAGS
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.StringsRepository
import org.sonora.personal.data.UiText

/** Texts for code without a screen, and the language Sonora is shown in (the old `language()`, `setLanguage()`
 *  and `languageName()`). */
internal class EngineStringsRepository(private val c: Container) : StringsRepository {
    private val packs = MutableStateFlow(0)

    override val revision: StateFlow<Int> = packs.asStateFlow()

    override fun string(@StringRes id: Int, vararg args: Any): String {
        // While there is a window its resources answer, as getString did: before Android 13 the language chosen
        // in the app belongs to the window alone, and the application's own resources still speak the phone's.
        // Without a window the engine's way for code that has no screen is taken.
        return c.platform.withActivity { screen ->
            val resources = screen.resources
            if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
        } ?: Languages.string(c.app, id, *args)
    }

    override fun resolve(text: UiText): String = when (text) {
        is UiText.Plain -> text.value
        // Without arguments the text is taken as it stands; an argument that is itself a text is resolved first.
        is UiText.Res -> if (text.args.isEmpty()) string(text.id) else string(
            text.id, *Array(text.args.size) { at -> text.args[at].let { if (it is UiText) resolve(it) else it } },
        )
    }

    override fun language(): String {
        if (Build.VERSION.SDK_INT >= 33) {
            val chosen = c.app.getSystemService(LocaleManager::class.java)?.applicationLocales ?: return ""
            return if (chosen.isEmpty) "" else chosen[0].toLanguageTag()
        }
        return c.settings.get(Prefs.Language)
    }

    /** From Android 13 the system keeps the choice and applies it to the whole app, widget and notification
     *  included, and starts the window again itself; before that it is kept here and applies to the window,
     *  which the caller makes anew. */
    override fun setLanguage(tag: String): Boolean {
        if (tag.equals(language(), ignoreCase = true)) return false
        c.settings.set(Prefs.Language, tag)
        if (Build.VERSION.SDK_INT >= 33) {
            c.app.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
            return false
        }
        return true
    }

    override fun packsChanged() {
        packs.update { it + 1 }
    }

    override fun languageName(tag: String): String {
        for (at in 1 until LANGUAGE_TAGS.size) {
            if (LANGUAGE_TAGS[at].equals(tag, ignoreCase = true)) LANGUAGE_NAMES[at]?.let { return it }
        }
        Languages.name(c.app, tag)?.let { return it }
        // a tag the system settings gave in another spelling, such as zh-Hant-TW or de-AT
        if (tag.isNotEmpty()) {
            val locale = Locale.forLanguageTag(tag)
            val pack = Languages.tagFor(c.app, LocaleList(locale))
            if (pack != null) Languages.name(c.app, pack)?.let { return it }
            val traditional = locale.script == "Hant" ||
                (locale.script.isEmpty() && (locale.country == "TW" || locale.country == "HK" || locale.country == "MO"))
            for (at in 1 until LANGUAGE_TAGS.size) {
                if (Locale.forLanguageTag(LANGUAGE_TAGS[at]).language != locale.language) continue
                // the two kinds of Chinese part by script
                if (locale.language == "zh" && traditional != (LANGUAGE_TAGS[at] == "zh-TW")) continue
                LANGUAGE_NAMES[at]?.let { return it }
            }
        }
        return string(R.string.language_system)
    }
}

/** A downloaded language's words over the app's own (see Languages): Languages.Holder behind a name the
 *  activity may use. The activity keeps one and answers `getResources()` with it. */
class PackedResources {
    private val holder = Languages.Holder()

    /** [base] with the pack of the language in use over it, or [base] itself when no pack applies. */
    fun get(context: Context, base: Resources): Resources = holder.get(context, base)
}

/** For `attachBaseContext`. Before Android 13 the language chosen in the app is kept in view/language and is
 *  laid over [base] here; from 13 the system applies the choice itself and [base] is returned as it is. */
fun languageContext(base: Context): Context {
    val tag = if (Build.VERSION.SDK_INT >= 33) "" else base.getSharedPreferences("view", 0).getString("language", "").orEmpty()
    if (tag.isEmpty()) return base
    val to = Configuration(base.resources.configuration)
    to.setLocale(Locale.forLanguageTag(tag))
    return base.createConfigurationContext(to)
}
