package org.sonora.personal.ui.servers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.servers.ChooseLibrariesViewModel
import org.sonora.personal.ui.components.MultiChoiceDialog
import org.sonora.personal.ui.pageViewModel

/** chooseLibraries(kind): which of a server's music libraries are read. Nothing is drawn while the server is
 *  asked ("Loading…" stands in the status line); then one box per library, ticked when it is read now. Save
 *  stores the choice and reads the server again. */
@Composable
fun ChooseLibrariesDialog(kind: String, onDismiss: () -> Unit) {
    val model = pageViewModel { ChooseLibrariesViewModel(it, kind) }
    val state by model.state.collectAsStateWithLifecycle()
    if (state.done) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val libraries = state.libraries ?: return
    val labels = remember(libraries) { libraries.map { plain(it.name) } }
    val checked = remember(libraries) { libraries.indices.filterTo(HashSet()) { libraries[it].chosen } }
    MultiChoiceDialog(text(R.string.server_libraries), labels, checked, onDismiss, onDone = model::save)
}
