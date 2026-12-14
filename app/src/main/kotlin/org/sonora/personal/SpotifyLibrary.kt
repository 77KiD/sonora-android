// Track and Catalog are still Java classes without a modifier, which Kotlin counts as less visible than the
// public functions here that take and give them. Once both are Kotlin this line has nothing left to silence.
@file:Suppress("EXPOSED_PARAMETER_TYPE", "EXPOSED_FUNCTION_RETURN_TYPE")

package org.sonora.personal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Read-only native spclient paging; incomplete reads never replace the saved library. */
object SpotifyLibrary {
    @JvmStatic
    @Throws(Exception::class)
    fun liked(context: Context): MutableList<Track> = SpotifyWeb.liked(context)

    @JvmStatic
    @Throws(Exception::class)
    fun playlists(context: Context): JSONArray = SpotifyWeb.playlists(context)

    @JvmStatic
    @Throws(Exception::class)
    fun playlist(context: Context, id: String): MutableList<Track> = SpotifyWeb.playlist(context, id)

    /** A home page made of what the Web API tells of the account. */
    @JvmStatic
    @Throws(Exception::class)
    fun home(context: Context): JSONObject = SpotifyWeb.home(context)
}
