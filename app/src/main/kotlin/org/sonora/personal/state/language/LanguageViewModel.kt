package org.sonora.personal.state.language

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.LANGUAGE_NAMES
import org.sonora.personal.data.LANGUAGE_TAGS
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.UiText
import org.sonora.personal.data.language.InstalledPack
import org.sonora.personal.data.language.PackStanding
import org.sonora.personal.data.language.PublishedPack
import org.sonora.personal.data.language.languages
import org.sonora.personal.data.plain
import org.sonora.personal.data.text

/** What a row of the language list does. */
@Immutable
sealed interface LanguagePick {
    /** setLanguage(tag): "" is the phone's own language. */
    data class Use(val tag: String) : LanguagePick
    /** moreLanguages(). */
    data object More : LanguagePick
    /** deleteLanguages(). */
    data object Delete : LanguagePick
}

/** The one dialog of the language picker that is up. The steps follow each other, one at a time, as the old
 *  dialogs did: each closes as a row is picked and the next one opens. */
@Immutable
sealed interface LanguageDialog {
    /** languageActions(): the phone's language, the six Sonora carries, the installed packs, more, and remove. */
    data class Choose(val labels: List<UiText>, val picks: List<LanguagePick>) : LanguageDialog
    /** deleteLanguages(): the installed packs, to remove one. */
    data class Remove(val packs: List<InstalledPack>, val labels: List<UiText>) : LanguageDialog
    /** confirmDelete(tag, name). */
    data class Confirm(val tag: String, val name: String) : LanguageDialog
    /** moreLanguages()' list: each published pack by name, marked when it is installed. */
    data class More(val packs: List<PublishedPack>, val labels: List<UiText>) : LanguageDialog
    /** packActions(pack) for a pack that is installed and current: Use or Remove. */
    data class PackChoice(val pack: PublishedPack) : LanguageDialog {
        val labels: List<UiText> = listOf(text(R.string.language_use), text(R.string.language_remove))
    }
}

/** The language picker and the language packs (main-3 §1.17). It lives as long as the activity's ViewModels,
 *  as the old activity's `languagesAsked` did: the overlay that opens the picker and the feature's background,
 *  which draws the dialogs, reach the same instance, so a list that arrives after its opener is gone is still
 *  shown, and a second "More languages…" while the list loads asks for nothing more. */
class LanguageViewModel(private val c: Container) : ViewModel() {
    private val languages = c.languages
    private val shown = MutableStateFlow<LanguageDialog?>(null)
    val dialog: StateFlow<LanguageDialog?> = shown.asStateFlow()

    /** languagesAsked: the published list is being fetched. */
    private var asked = false

    /** languageActions(). The current choice is not marked. */
    fun open() {
        val labels = ArrayList<UiText>()
        val picks = ArrayList<LanguagePick>()
        labels.add(text(R.string.language_system))
        picks.add(LanguagePick.Use(""))
        for (at in 1 until LANGUAGE_TAGS.size) {
            labels.add(plain(LANGUAGE_NAMES[at].orEmpty()))
            picks.add(LanguagePick.Use(LANGUAGE_TAGS[at]))
        }
        val packs = languages.installed()
        for (pack in packs) {
            labels.add(plain(pack.name))
            picks.add(LanguagePick.Use(pack.tag))
        }
        labels.add(text(R.string.language_more))
        picks.add(LanguagePick.More)
        // The six Sonora carries are part of it; only a downloaded one can go.
        if (packs.isNotEmpty()) {
            labels.add(text(R.string.language_delete))
            picks.add(LanguagePick.Delete)
        }
        shown.value = LanguageDialog.Choose(labels, picks)
    }

    /** The dialog went away: Cancel, back, a touch outside, or a row that was picked (before its action). */
    fun close() {
        shown.value = null
    }

    fun pick(choose: LanguageDialog.Choose, at: Int) {
        when (val pick = choose.picks.getOrNull(at) ?: return) {
            is LanguagePick.Use -> setLanguage(pick.tag)
            LanguagePick.More -> more()
            LanguagePick.Delete -> remove()
        }
    }

    /** deleteLanguages(): nothing when no pack is installed. */
    private fun remove() {
        val packs = languages.installed()
        if (packs.isEmpty()) return
        shown.value = LanguageDialog.Remove(packs, packs.map { plain(it.name) })
    }

    fun pickRemove(remove: LanguageDialog.Remove, at: Int) {
        val pack = remove.packs.getOrNull(at) ?: return
        shown.value = LanguageDialog.Confirm(pack.tag, pack.name)
    }

    /** confirmDelete's Remove key: removeLanguage(tag). A pack removed while it is the language chosen sends
     *  Sonora back to the phone's own; one that was on screen without being chosen is taken off the screen. */
    fun confirmRemove(confirm: LanguageDialog.Confirm) {
        val tag = confirm.tag
        val showing = tag.equals(languages.onScreen(), ignoreCase = true)
        languages.remove(tag)
        if (tag.equals(c.strings.language(), ignoreCase = true)) setLanguage("")
        else if (showing) c.platform.recreate()
    }

    /** moreLanguages(). The list can take a few seconds to come: the status line says it is on its way, and a
     *  second tap asks for nothing more. */
    private fun more() {
        if (asked) return
        asked = true
        c.messages.notice(text(R.string.loading))
        viewModelScope.launch {
            val found = languages.available()
            asked = false
            c.messages.notice(null)
            when (found) {
                is Outcome.Failed -> c.messages.toast(found.message)
                is Outcome.Done -> {
                    val packs = found.value
                    val labels = packs.map { pack ->
                        plain(
                            pack.name + when (languages.standing(pack)) {
                                PackStanding.Missing -> ""
                                PackStanding.Current -> "  \u2713"
                                PackStanding.Outdated -> "  \u21BB"
                            },
                        )
                    }
                    shown.value = LanguageDialog.More(packs, labels)
                }
            }
        }
    }

    /** packActions(pack): a pack that is missing, or older than GitHub's, is downloaded and used at once; a
     *  current one can be used or removed. */
    fun pickMore(more: LanguageDialog.More, at: Int) {
        val pack = more.packs.getOrNull(at) ?: return
        if (languages.standing(pack) != PackStanding.Current) install(pack)
        else shown.value = LanguageDialog.PackChoice(pack)
    }

    fun pickPack(choice: LanguageDialog.PackChoice, at: Int) {
        val pack = choice.pack
        if (at == 0) setLanguage(pack.tag)
        else shown.value = LanguageDialog.Confirm(pack.tag, pack.name)
    }

    /** installLanguage(pack): a newer copy of the language on screen shows at once; a new language is switched
     *  to. */
    private fun install(pack: PublishedPack) {
        c.messages.toast(text(R.string.language_installing, pack.name), long = false)
        viewModelScope.launch {
            when (val done = languages.install(pack)) {
                is Outcome.Failed -> c.messages.toast(done.message)
                is Outcome.Done -> {
                    if (pack.tag.equals(c.strings.language(), ignoreCase = true) ||
                        pack.tag.equals(languages.onScreen(), ignoreCase = true)
                    ) {
                        c.platform.recreate()
                    } else {
                        setLanguage(pack.tag)
                    }
                }
            }
        }
    }

    /** setLanguage(tag): below Android 13 the window is made again here; from 13 the system does it. */
    private fun setLanguage(tag: String) {
        if (c.strings.setLanguage(tag)) c.platform.recreate()
    }
}
