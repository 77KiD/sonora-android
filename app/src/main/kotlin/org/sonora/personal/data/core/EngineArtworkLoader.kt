package org.sonora.personal.data.core

import android.graphics.Bitmap
import android.widget.ImageView
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.withContext
import org.sonora.personal.Artwork
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.ArtworkLoader
import org.sonora.personal.data.Container

/** Pictures of songs and cards. The engine keeps doing the work it did: its memory cache, a picture decoded no
 *  larger than the view that shows it, and an answer dropped when the view was since given something else. */
internal class EngineArtworkLoader(private val c: Container) : ArtworkLoader {
    // The three workers the old window handed to every picture it asked for. They are made when the first
    // picture is asked for and do not keep the process alive.
    private val workers: Executor by lazy {
        Executors.newFixedThreadPool(3) { task -> Thread(task, "sonora-pictures").apply { isDaemon = true } }
    }

    override fun bind(view: ImageView, track: Track) {
        Artwork.load(c.app, view, track, workers)
    }

    override fun bind(view: ImageView, address: String) {
        Artwork.url(c.app, view, address, workers)
    }

    override fun clear(view: ImageView) {
        // The engine knows a late answer by the view's plain tag, and the song a view shows by artwork_key: with
        // both gone, a picture still on its way finds a view that no longer waits for it.
        view.tag = null
        view.setTag(R.id.artwork_key, null)
        view.setImageDrawable(null)
    }

    override suspend fun bitmap(track: Track): Bitmap? = withContext(c.scopes.io) { Artwork.bitmap(c.app, track) }

    override fun trim() {
        Artwork.trim()
    }
}
