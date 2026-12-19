package org.sonora.personal.ui.language

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.language.UpdateDownload
import org.sonora.personal.data.language.UpdateRelease
import org.sonora.personal.data.megabytes
import org.sonora.personal.data.text
import org.sonora.personal.state.language.UpdateViewModel
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.DialogMessage
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The key the update check's ViewModel is kept under in the activity's store, shared by the overlay that asks
 *  for a check and the background that checks on opening and draws the offer. */
internal const val UpdateKey = "language-updates:update"

@Composable
internal fun updateViewModel(): UpdateViewModel = appViewModel(UpdateKey) { UpdateViewModel(it) }

/** The offer of a newer release and, while one downloads, the download's dialog. */
@Composable
internal fun UpdateDialogs() {
    val update = updateViewModel()
    val offer by update.offer.collectAsStateWithLifecycle()
    val download by update.download.collectAsStateWithLifecycle()
    offer?.let { release -> OfferDialog(release, update) }
    download?.let { now -> DownloadDialog(now, update) }
}

/** The offer: what is published and what is installed, what is new when the release says, Later and Download
 *  and install. Dismissing it any other way writes nothing. */
@Composable
private fun OfferDialog(release: UpdateRelease, update: UpdateViewModel) {
    var message = stringResource(R.string.update_available, release.name, release.installedName)
    // What is new goes under the offer, where the release says.
    if (release.notes.isNotEmpty()) message += "\n\n" + stringResource(R.string.update_whats_new) + "\n" + release.notes
    AppDialog(
        onDismiss = update::closeOffer,
        title = stringResource(R.string.updates),
        negative = DialogButton(text(R.string.update_later)) { update.later(release) },
        positive = DialogButton(text(R.string.update_install)) { update.install(release) },
    ) {
        DialogMessage(message)
    }
}

/** installUpdate's dialog: a bar that turns until the size is known and then fills to the share downloaded, the
 *  megabytes under it, and Cancel. Back and a touch outside do nothing: only Cancel puts it away. */
@Composable
private fun DownloadDialog(now: UpdateDownload, update: UpdateViewModel) {
    val palette = SonoraTheme.palette
    AppDialog(
        onDismiss = {},
        title = stringResource(R.string.update_downloading),
        negative = DialogButton(text(R.string.cancel)) { update.cancel() },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp, end = 24.dp)) {
            // The platform's horizontal bar: a 4dp line in the middle of a 16dp high view, the part done in the
            // primary colour over a faint track.
            Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.Center) {
                val track = palette.muted.copy(alpha = palette.muted.alpha * 0.3f)
                if (now.reported && now.total > 0) {
                    val share = minOf(1000L, now.done * 1000L / now.total) / 1000f
                    LinearProgressIndicator(
                        progress = { share },
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.primary,
                        trackColor = track,
                        strokeCap = StrokeCap.Butt,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.primary,
                        trackColor = track,
                        strokeCap = StrokeCap.Butt,
                        gapSize = 0.dp,
                    )
                }
            }
            val count = when {
                !now.reported -> ""
                now.total > 0 -> megabytes(now.done) + " / " + megabytes(now.total) + " MB"
                else -> megabytes(now.done) + " MB"
            }
            Text(count, Modifier.padding(top = 8.dp), color = palette.muted, style = AppType.text(13))
        }
    }
}
