package org.sonora.personal.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import org.sonora.personal.R
import org.sonora.personal.data.Prefs
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.settings.GeneralFacts
import org.sonora.personal.state.settings.SettingsViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.components.Rule
import org.sonora.personal.ui.components.Segmented
import org.sonora.personal.ui.components.ServiceMarks
import org.sonora.personal.ui.components.SettingGroup
import org.sonora.personal.ui.components.SettingRow
import org.sonora.personal.ui.components.SettingSection
import org.sonora.personal.ui.components.TintedIcon
import org.sonora.personal.ui.components.ToggleSwitch
import org.sonora.personal.ui.components.UrlArtwork
import org.sonora.personal.ui.components.ValueChevron
import org.sonora.personal.ui.components.ValueIcon
import org.sonora.personal.ui.components.ValueLink
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
const val SOURCE_URL = "https://github.com/sonorahq/sonora"
const val PORT_URL = "https://github.com/77KiD/sonora-android-port"
const val CONTRIBUTORS_URL = "https://github.com/sonorahq/sonora/graphs/contributors"
const val AI_URL = "https://sonorahq.org/docs/ai"

/** TEAM: the GitHub logins shown in the Team line. */
val TEAM: List<String> = listOf("nolight132", "zxsleebu", "fx-got", "Makakashan", "imizgun")

/** 11sp with three tenths more room between the lines than the font takes (setLineSpacing(0, 1.3f)). */
private val CopyrightStyle = AppType.text(11).copy(lineHeight = 1.57.em)

/** generalSettings(), main-4 §1.8: the services, the music folder, scrobbling, language, startup, audio capture,
 *  then the About part with the updates, the project's links, the diagnostics and the team. */
fun LazyListScope.generalSettings(vm: SettingsViewModel, facts: GeneralFacts) {
    item(key = "g:providers") { SettingSection(R.string.service_providers) }
    item(key = "g:library") { SettingGroup(R.string.library) }
    item(key = "g:services") {
        val navigator = LocalNavigator.current
        SettingRow(stringResource(R.string.streaming_services), onClick = { navigator.open(Destination.Accounts) }) {
            ServiceMarks()
        }
    }
    item(key = "g:folder") {
        val navigator = LocalNavigator.current
        SettingRow(
            stringResource(R.string.music_folder),
            stringResource(R.string.music_folder_detail),
            onClick = { navigator.show(Overlay.LocalActions) },
        ) { ValueChevron(stringResource(R.string.song_count, facts.localSongs)) }
    }
    item(key = "g:scrobbling") {
        val navigator = LocalNavigator.current
        // The old row was read before it was drawn; until the first reading is in it says nothing, rather than
        // "Not connected" for a service that is linked.
        val linked = facts.scrobblers
        val value = when {
            linked == null -> ""
            linked.isEmpty() -> stringResource(R.string.scrobble_not_connected)
            else -> linked.joinToString(" · ")
        }
        SettingRow(stringResource(R.string.scrobbling), onClick = { navigator.open(Destination.Scrobbling) }) {
            ValueChevron(value)
        }
    }
    item(key = "g:general") { SettingSection(R.string.settings_general) }
    item(key = "g:language-group") { SettingGroup(R.string.language) }
    item(key = "g:language") {
        val navigator = LocalNavigator.current
        SettingRow(stringResource(R.string.language), onClick = { navigator.show(Overlay.LanguagePicker) }) {
            ValueChevron(facts.language)
        }
    }
    item(key = "g:startup") { SettingGroup(R.string.startup) }
    item(key = "g:start-page") {
        val start by Prefs.StartPage.collect()
        SettingRow(stringResource(R.string.open_on_start)) {
            Segmented(listOf(R.string.home, R.string.start_last), if (start == "last") 1 else 0) { pick ->
                vm.set(Prefs.StartPage, if (pick == 1) "last" else "home")
            }
        }
    }
    item(key = "g:now-playing") { SettingGroup(R.string.now_playing) }
    item(key = "g:wave-live") {
        val stored by Prefs.WaveLive.collect()
        // waveLive(): the setting AND the permission; while Android asks, the switch stays where the tap put it.
        val on = (stored && facts.microphone) || facts.askingMicrophone
        SettingRow(stringResource(R.string.wave_live), stringResource(R.string.wave_live_detail)) {
            ToggleSwitch(on, vm::setWaveLive)
        }
    }
    item(key = "g:about") { SettingSection(R.string.about_title) }
    item(key = "g:brand") { Brand() }
    item(key = "g:updates") { SettingGroup(R.string.updates) }
    item(key = "g:version") {
        val navigator = LocalNavigator.current
        SettingRow(
            "Sonora " + facts.version,
            stringResource(R.string.update_check),
            onClick = { navigator.show(Overlay.UpdateCheck) },
        ) { ValueChevron("") }
    }
    item(key = "g:update-auto") {
        val auto by Prefs.UpdateAuto.collect()
        SettingRow(stringResource(R.string.update_auto)) { ToggleSwitch(auto) { vm.set(Prefs.UpdateAuto, it) } }
    }
    item(key = "g:update-preview") {
        val previews by Prefs.UpdatePreview.collect()
        SettingRow(stringResource(R.string.update_preview), stringResource(R.string.update_preview_detail)) {
            ToggleSwitch(previews) { vm.set(Prefs.UpdatePreview, it) }
        }
    }
    item(key = "g:project") { SettingGroup(R.string.project) }
    item(key = "g:license") {
        val actions = LocalActions.current
        SettingRow(stringResource(R.string.license), onClick = { actions.openUrl(LICENSE_URL) }) {
            ValueLink(stringResource(R.string.license_value))
        }
    }
    // Sonora itself, then this Android port of it, each under its address.
    item(key = "g:source") {
        val actions = LocalActions.current
        SettingRow(stringResource(R.string.source_code), "github.com/sonorahq/sonora", onClick = { actions.openUrl(SOURCE_URL) }) {
            ValueIcon(R.drawable.up_external)
        }
    }
    item(key = "g:port") {
        val actions = LocalActions.current
        SettingRow(
            stringResource(R.string.source_code_port),
            "github.com/77KiD/sonora-android-port",
            onClick = { actions.openUrl(PORT_URL) },
        ) { ValueIcon(R.drawable.up_external) }
    }
    // The official core the app links. A tap starts it and asks what it can sign in to.
    item(key = "g:core") {
        val core = facts.core
        val detail = when {
            core.asking -> stringResource(R.string.official_core_asking)
            core.failure != null -> stringResource(R.string.official_core_failed, core.failure)
            core.services != null -> stringResource(R.string.official_core_ready, core.services.size, core.services.joinToString(", "))
            else -> stringResource(R.string.official_core_detail, core.revision.take(8))
        }
        SettingRow(stringResource(R.string.official_core), detail, onClick = vm::askCore) { ValueChevron("") }
    }
    item(key = "g:diagnostics") {
        SettingRow(stringResource(R.string.copy_sync_diagnostics), onClick = vm::copyDiagnostics) { ValueChevron("") }
    }
    item(key = "g:team-group") { SettingGroup(R.string.team) }
    item(key = "g:team") { Team() }
    item(key = "g:others") {
        val actions = LocalActions.current
        Text(
            stringResource(R.string.other_contributors),
            Modifier
                .fillMaxWidth()
                // The old line was plain text with a click on it: a press showed nothing.
                .clickable(interactionSource = null, indication = null) { actions.openUrl(CONTRIBUTORS_URL) }
                .padding(top = 10.dp, bottom = 4.dp),
            color = SonoraTheme.palette.muted,
            style = AppType.text(12),
            textAlign = TextAlign.Center,
        )
    }
    item(key = "g:ai") { AiNotice() }
    item(key = "g:rule") { Rule(color = SonoraTheme.palette.rowBorder) }
    item(key = "g:copyright") {
        Text(
            stringResource(R.string.copyright),
            Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 12.dp),
            color = SonoraTheme.palette.muted,
            style = CopyrightStyle,
        )
    }
}

/** The brand line of the About part: the app's mark and its name. */
@Composable
private fun Brand() {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_sonora), null, Modifier.size(60.dp))
        Text(
            "Sonora",
            Modifier.padding(start = 16.dp),
            color = SonoraTheme.palette.text,
            style = AppType.text(22, semibold = true),
        )
    }
}

/** The team line: a picture and a login in a cell of equal width for each one, each opening its GitHub page. */
@Composable
private fun Team() {
    val actions = LocalActions.current
    val palette = SonoraTheme.palette
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) {
        for (login in TEAM) {
            Column(
                Modifier
                    .weight(1f)
                    .clickable(role = Role.Button) { actions.openUrl("https://github.com/$login") }
                    // A screen reader says the login once, as the old cell's description did.
                    .clearAndSetSemantics { contentDescription = login },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UrlArtwork("https://avatars.githubusercontent.com/$login?s=128", Modifier.size(44.dp), corner = 999.dp)
                Text(
                    login,
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    color = palette.text,
                    style = AppType.text(11),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "See how we use AI in development", centred, with the external mark after it. */
@Composable
private fun AiNotice() {
    val actions = LocalActions.current
    val palette = SonoraTheme.palette
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Row(
            Modifier
                // Plain text with a click on it, as the old line was: a press showed nothing.
                .clickable(interactionSource = null, indication = null) { actions.openUrl(AI_URL) }
                .padding(top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.ai_notice),
                Modifier.weight(1f, fill = false),
                color = palette.muted,
                style = AppType.text(12),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.width(6.dp))
            TintedIcon(R.drawable.up_external, palette.muted, 13.dp)
        }
    }
}
