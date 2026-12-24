package org.sonora.personal.ui.accounts

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.Sources
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.accounts.AccountsState
import org.sonora.personal.state.accounts.AccountsViewModel
import org.sonora.personal.state.accounts.SERVER_KINDS
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.components.ArtPlaceholder
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.PillButton
import org.sonora.personal.ui.components.TintedIcon
import org.sonora.personal.ui.components.columnsFor
import org.sonora.personal.ui.components.gridItems
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.brandColor
import org.sonora.personal.ui.theme.brandMark
import org.sonora.personal.ui.theme.sourceLabel

/** The cards of the page, in the desktop's order: YouTube Music, Spotify, the servers, the phone, the computer. */
private val CARD_KINDS: List<String> =
    listOf(Sources.YOUTUBE, Sources.SPOTIFY) + SERVER_KINDS + listOf(Sources.LOCAL, Sources.DESKTOP)

/** 12sp with a fifth more room between the lines than the font takes (setLineSpacing(0, 1.2f)). */
private val NoteStyle = AppType.text(12).copy(lineHeight = 1.45.em)

/** The Streaming services page (accountsPage, main-3 §1.2): who is signed in, then a card for each service
 *  Sonora plays from, the sync status lines, two notes and the diagnostics button. It cannot be pulled. */
@Composable
fun AccountsPage() {
    val vm = pageViewModel { AccountsViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val picture by vm.picture.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val layout = LocalWindowLayout.current
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val open = remember { { next: Sheet -> sheet = next } }
    val columns = columnsFor(layout, 2, 220.dp)
    val palette = SonoraTheme.palette
    val settings = stringResource(R.string.settings)

    PageScaffold(refresh = false) {
        item(key = "crumb") {
            // Always Settings, whatever page this one was opened from.
            Text(
                "‹  $settings",
                Modifier
                    .fillMaxWidth()
                    .clickable { navigator.open(Destination.Settings) }
                    .padding(start = 2.dp, top = 14.dp),
                color = palette.muted,
                style = AppType.text(12),
            )
        }
        item(key = "title") { PageTitle(stringResource(R.string.streaming_services)) }
        val name = state.details.youtubeName
        if (state.signedIn(Sources.YOUTUBE) && name.isNotEmpty()) {
            item(key = "who") { Who(name, picture) { sheet = Sheet.Avatar } }
        }
        gridItems(CARD_KINDS.size, columns, key = { CARD_KINDS[it] }) { at ->
            val kind = CARD_KINDS[at]
            CardOf(kind, state) {
                when (kind) {
                    Sources.LOCAL -> navigator.show(Overlay.LocalActions)
                    Sources.DESKTOP -> navigator.show(Overlay.DesktopActions)
                    else -> vm.tapped(kind, open, navigator::show)
                }
            }
        }
        for (line in state.syncLines) {
            item(key = "status:" + line.source) {
                Text(
                    stringResource(sourceLabel(line.source)) + "\n" + line.status,
                    Modifier.fillMaxWidth().padding(start = 2.dp, top = 14.dp),
                    color = palette.muted,
                    style = NoteStyle,
                )
            }
        }
        if (state.signedIn(Sources.DEEZER) || state.signedIn(Sources.APPLEMUSIC)) {
            item(key = "previews") {
                Text(
                    stringResource(R.string.preview_only_detail),
                    Modifier.fillMaxWidth().padding(start = 2.dp, top = 16.dp),
                    color = palette.muted,
                    style = NoteStyle,
                )
            }
        }
        item(key = "limit") {
            Text(
                stringResource(R.string.youtube_login_limit),
                Modifier.fillMaxWidth().padding(start = 2.dp, top = 16.dp, bottom = 4.dp),
                color = palette.muted,
                style = NoteStyle,
            )
        }
        item(key = "diagnostics") {
            Row(Modifier.fillMaxWidth()) {
                PillButton(R.string.copy_sync_diagnostics, primary = false, onClick = vm::copyDiagnostics)
            }
        }
    }

    AccountsDialogs(vm, sheet) { sheet = it }
}

/** The "who" header: the listener's picture (or the user icon) in a 52dp circle, the YouTube Music profile's
 *  name and the service it is of. The picture opens the picture's choices. */
@Composable
private fun Who(name: String, picture: Bitmap?, onFace: () -> Unit) {
    val palette = SonoraTheme.palette
    val described = stringResource(R.string.avatar_custom)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val face = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onFace)
            .semantics { contentDescription = described }
        if (picture == null) {
            ArtPlaceholder("user", face, corner = 999.dp)
        } else {
            val image = remember(picture) { picture.asImageBitmap() }
            Box(face.background(palette.mutedBackground)) {
                Image(image, null, Modifier.size(52.dp), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.padding(start = 14.dp)) {
            Text(name, color = palette.text, style = AppType.text(18, semibold = true))
            Text(
                stringResource(R.string.youtube),
                Modifier.padding(top = 4.dp),
                color = palette.muted,
                style = AppType.text(12),
            )
        }
    }
}

/** The card of one service, with the words accountsPage gives it. */
@Composable
private fun CardOf(kind: String, state: AccountsState, onClick: () -> Unit) {
    val on: Boolean
    val active = kind != Sources.DESKTOP && state.filter == kind
    val name: String
    var line: String? = null
    var side: String? = null
    when (kind) {
        Sources.YOUTUBE, Sources.SPOTIFY -> {
            on = state.signedIn(kind)
            name = stringResource(if (kind == Sources.YOUTUBE) R.string.youtube else R.string.spotify)
            if (on) {
                line = stringResource(if (active) R.string.in_use else R.string.signed_in)
            } else {
                // While the Spotify account signs in, its card says how far it is instead of "Sign in".
                val spotify = state.services[Sources.SPOTIFY]
                val status = spotify?.status
                side = if (kind == Sources.SPOTIFY && spotify?.busy == true && status != null) {
                    status.resolve()
                } else {
                    stringResource(R.string.sign_in)
                }
            }
        }
        Sources.LOCAL -> {
            on = true
            name = stringResource(R.string.local)
            line = stringResource(R.string.song_count, state.localSongs)
        }
        Sources.DESKTOP -> {
            on = state.desktop.paired
            name = stringResource(R.string.desktop_link)
            if (on) line = state.desktop.name else side = stringResource(R.string.desktop_pair)
        }
        else -> {
            on = state.signedIn(kind)
            name = stringResource(sourceLabel(kind))
            if (on) {
                line = if (active) stringResource(R.string.in_use) else state.details.serverNames[kind] ?: ""
            } else {
                side = stringResource(R.string.sign_in)
            }
        }
    }
    ServiceCard(name, kind, on, active, line, side, onClick)
}

/** The corners of a service card. */
private val CardShape = RoundedCornerShape(12.dp)

/** serviceCard(name, kind, on, active, state, side, action): solid once signed in, outlined darker while its
 *  music shows, dashed with its side text while it waits for a sign-in. */
@Composable
private fun ServiceCard(
    name: String,
    kind: String,
    on: Boolean,
    active: Boolean,
    line: String?,
    side: String?,
    onClick: () -> Unit,
) {
    val palette = SonoraTheme.palette
    // The name, then the state and the side text, each after a full-width comma, as the old card was read out.
    val described = name + (if (line == null) "" else "，$line") + (if (side == null) "" else "，$side")
    val frame = if (on) {
        Modifier
            .background(palette.card, CardShape)
            .border(1.dp, if (active) palette.muted else palette.border, CardShape)
    } else {
        val stroke = palette.border
        Modifier
            .background(palette.background, CardShape)
            .drawBehind {
                // A 1dp line, 5dp drawn and 4dp left out, inside the card's edge.
                val width = 1.dp.toPx()
                val radius = 12.dp.toPx() - width / 2f
                drawRoundRect(
                    stroke,
                    topLeft = Offset(width / 2f, width / 2f),
                    size = Size(size.width - width, size.height - width),
                    cornerRadius = CornerRadius(radius, radius),
                    style = Stroke(width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                )
            }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(frame)
            .clip(CardShape)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = described
                role = Role.Button
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The old 24dp mark stood in a 26dp image view, which drew it at the view's size.
        val tint = if (active) brandColor(kind, palette.text) else if (on) palette.text else palette.muted
        TintedIcon(brandMark(kind), tint, 26.dp, if (on) Modifier else Modifier.alpha(0.7f))
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
            Text(
                name,
                color = if (on) palette.text else palette.muted,
                style = AppType.text(15, semibold = true),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!line.isNullOrEmpty()) {
                Text(
                    line,
                    Modifier.padding(top = 2.dp),
                    color = palette.muted,
                    style = AppType.text(11),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!side.isNullOrEmpty()) {
            Text(side, color = palette.muted, style = AppType.text(13), maxLines = 1)
        } else if (active) {
            TintedIcon(R.drawable.up_external, palette.text, 18.dp)
        }
    }
}
