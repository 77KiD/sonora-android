package org.sonora.personal.data

import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult

/** How a permission question ended. */
enum class PermissionAnswer {
    Granted,
    Refused,
    /** The question was broken off: the answer named no permission (grants.length == 0). */
    Cancelled,
    /** No window asked, or none got an answer: onRequestPermissionsResult never came. */
    Unanswered,
}

/** The activity's side of pickers, consent screens and permissions. One per process, implemented in data-core
 *  over the Activity Result API. A pending request survives a recreation of the activity; it is lost if the
 *  process dies meanwhile (as the old fields `deleting`, `retagging`, `exporting` were). */
interface PlatformBridge {
    /** startActivityForResult. Null result = no activity could take the intent. One at a time; a second waits. */
    suspend fun forResult(intent: Intent): ActivityResult?
    /** startIntentSenderForResult (MediaStore delete / write requests). True = RESULT_OK. */
    suspend fun consent(sender: IntentSender): Boolean
    /** [consent], told apart: null = the consent screen could not be shown (no window, or sending it failed),
     *  as the old catch around startIntentSenderForResult; else whether the listener allowed it. */
    suspend fun consentAnswer(sender: IntentSender): Boolean? = consent(sender)
    /** requestPermissions for one permission. */
    suspend fun permission(name: String): Boolean
    /** requestPermissions for one permission, with the answer told apart as onRequestPermissionsResult told it. */
    suspend fun request(name: String): PermissionAnswer =
        if (permission(name)) PermissionAnswer.Granted else PermissionAnswer.Refused
    fun granted(name: String): Boolean
    /** shouldShowRequestPermissionRationale(name). False right after a refusal = refused for good: the system
     *  will not ask again, so the caller shows the dialog that leads to the phone's settings (main-5 §1.11). */
    fun rationale(name: String): Boolean
    /** startActivity. False = ActivityNotFoundException or no activity. */
    fun start(intent: Intent): Boolean
    fun recreate()
    /** For data code that must hand the engine an Activity (SpotifyAccount.login, SpotifyRemote.authorize). */
    fun <T> withActivity(use: (Activity) -> T): T?
    // Called by MainActivity only, in onCreate (before super.onStart) and onDestroy.
    fun attach(activity: ComponentActivity)
    fun detach(activity: ComponentActivity)
}
