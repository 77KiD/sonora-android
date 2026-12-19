package org.sonora.personal.data.downloads

import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.sonora.personal.Track
import org.sonora.personal.data.Container

/** clearDownloads' work (main-2 §1.13): takes off the phone exactly the songs the question counted, one at a
 *  time off the main thread, as the old code did with the list it read when the dialog opened. A song kept after
 *  the question was asked stays. The work runs to its end even when the page that asked for it is gone; the
 *  downloads repository reads the kept songs again after each one. */
suspend fun Container.removeKept(tracks: List<Track>) {
    val downloads = downloads
    scopes.app.async {
        withContext(scopes.io) { for (track in tracks) downloads.remove(track) }
    }.await()
}
