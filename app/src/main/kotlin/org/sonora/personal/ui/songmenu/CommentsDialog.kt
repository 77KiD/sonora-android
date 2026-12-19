package org.sonora.personal.ui.songmenu

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.songmenu.Comment
import org.sonora.personal.data.text
import org.sonora.personal.state.songmenu.SongMenuViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.Pill
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** A fifth more room between the lines of a comment than the font takes (the old line spacing x1.2). */
private val BodyStyle = AppType.text(14).copy(lineHeight = 1.45.em)

/** comments(track), main-2 §1.10: what people wrote under a YouTube song, a page at a time. Reading only: Sonora
 *  writes nothing there. */
@Composable
internal fun CommentsDialog(vm: SongMenuViewModel, onDismiss: () -> Unit) {
    // The first page is read as soon as the dialog opens.
    LaunchedEffect(vm) { vm.startComments() }
    val state by vm.comments.collectAsStateWithLifecycle()
    AppDialog(
        onDismiss,
        title = stringResource(R.string.comments_of, vm.track.title),
        negative = DialogButton(text(R.string.close)),
    ) {
        // Read inside the dialog: opened from the full screen player, the dialog has the theme's own colours.
        val palette = SonoraTheme.palette
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = PaddingValues(start = 22.dp, top = 4.dp, end = 22.dp, bottom = 4.dp),
        ) {
            // The comments come in the order received; their place in the list is their key.
            itemsIndexed(state.comments, key = { index, _ -> index }) { _, comment -> CommentItem(comment) }
            val status = state.status
            if (status != null) {
                item(key = "status") {
                    Text(
                        stringResource(status),
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        color = palette.muted,
                        style = AppType.text(13),
                    )
                }
            }
            item(key = "foot") {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp)) {
                    if (state.more) {
                        Pill(stringResource(R.string.comments_more), primary = false, modifier = Modifier.height(38.dp),
                            onClick = vm::moreComments)
                    }
                }
            }
        }
    }
}

/** One comment: who and when, what they wrote (selectable), and the likes and replies when there are any. */
@Composable
private fun CommentItem(comment: Comment) {
    val palette = SonoraTheme.palette
    Column(Modifier.fillMaxWidth()) {
        Text(
            comment.author + if (comment.time.isEmpty()) "" else " \u00B7 " + comment.time,
            Modifier.padding(top = 12.dp, bottom = 3.dp),
            color = palette.muted,
            style = AppType.text(11),
        )
        SelectionContainer {
            Text(comment.text, color = palette.text, style = BodyStyle)
        }
        val replies = if (comment.replies.isEmpty()) "" else stringResource(R.string.comments_replies, comment.replies)
        val counts = (if (comment.likes.isEmpty()) "" else "\u2665 " + comment.likes) +
            (if (comment.replies.isEmpty()) "" else (if (comment.likes.isEmpty()) "" else "   ") + replies)
        if (counts.isNotEmpty()) {
            Text(counts, Modifier.padding(top = 4.dp), color = palette.muted, style = AppType.text(11))
        }
    }
}
