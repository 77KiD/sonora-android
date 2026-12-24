package org.sonora.personal.data.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.sonora.personal.data.Container
import org.sonora.personal.data.PermissionAnswer
import org.sonora.personal.data.PlatformBridge

/** The window's side of pickers, consent screens and permissions, over the Activity Result API. The question
 *  being asked is kept here and not in the window, so its answer still finds the one who asked after the window
 *  was made anew: the new window registers under the same keys and is handed what the old one was waiting for. */
internal class ActivityBridge(private val c: Container) : PlatformBridge {
    private val results = Kind(
        "org.sonora.personal.bridge.result", ActivityResultContracts.StartActivityForResult(),
        ActivityResult(Activity.RESULT_CANCELED, null),
    )
    private val consents = Kind(
        "org.sonora.personal.bridge.consent", ActivityResultContracts.StartIntentSenderForResult(),
        ActivityResult(Activity.RESULT_CANCELED, null),
    )
    private val permissions = Kind("org.sonora.personal.bridge.permission", AskPermission(), PermissionAnswer.Unanswered)
    private val kinds = listOf(results, consents, permissions)

    // Every window there is, the newest last. Nearly always that is one; a second can be opened over a picker,
    // from the notification or the widget, and then both live for a while.
    private val attached = ArrayList<ComponentActivity>()

    // Read from any thread (texts and colours are asked for off the main thread too); written on the main one.
    @Volatile private var current: ComponentActivity? = null

    private val watch = LifecycleEventObserver { window, event ->
        if (event == Lifecycle.Event.ON_PAUSE) {
            for (kind in kinds) kind.paused(window)
        } else if (event == Lifecycle.Event.ON_RESUME) {
            // Of two windows the one in front is the one that asks and is recreated.
            if (window is ComponentActivity && window in attached) current = window
        }
    }

    override suspend fun forResult(intent: Intent): ActivityResult? = results.ask(intent)

    override suspend fun consent(sender: IntentSender): Boolean = consentAnswer(sender) == true

    override suspend fun consentAnswer(sender: IntentSender): Boolean? {
        val answer = consents.ask(IntentSenderRequest.Builder(sender).build()) ?: return null
        // A screen that could not be sent comes back as a cancel that carries the reason: the old catch around
        // startIntentSenderForResult, not a refusal.
        val failed = ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION
        if (answer.data?.hasExtra(failed) == true) return null
        return answer.resultCode == Activity.RESULT_OK
    }

    // What is granted already is not asked for, as every old call looked before it asked.
    override suspend fun permission(name: String): Boolean = granted(name) || request(name) == PermissionAnswer.Granted

    override suspend fun request(name: String): PermissionAnswer = permissions.ask(name) ?: PermissionAnswer.Unanswered

    override fun granted(name: String): Boolean = c.app.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED

    override fun rationale(name: String): Boolean = withActivity { it.shouldShowRequestPermissionRationale(name) } ?: false

    override fun start(intent: Intent): Boolean = withActivity {
        try {
            it.startActivity(intent)
            true
        } catch (refused: Exception) {
            false
        }
    } ?: false

    override fun recreate() {
        withActivity { it.recreate() }
    }

    override fun <T> withActivity(use: (Activity) -> T): T? = current?.let(use)

    override fun attach(activity: ComponentActivity) {
        if (activity in attached) return
        attached.add(activity)
        current = activity
        for (kind in kinds) kind.attach(activity)
        activity.lifecycle.addObserver(watch)
    }

    override fun detach(activity: ComponentActivity) {
        if (!attached.remove(activity)) return
        activity.lifecycle.removeObserver(watch)
        for (kind in kinds) kind.detach(activity)
        if (current === activity) current = attached.lastOrNull()
    }

    /** RequestPermission with its answer told apart: an answer that names no permission was broken off
     *  (the old grants.length == 0), which is not a refusal. */
    private inner class AskPermission : ActivityResultContract<String, PermissionAnswer>() {
        private val plain = ActivityResultContracts.RequestPermission()

        override fun createIntent(context: Context, input: String): Intent = plain.createIntent(context, input)

        override fun getSynchronousResult(
            context: Context,
            input: String,
        ): ActivityResultContract.SynchronousResult<PermissionAnswer>? =
            if (granted(input)) ActivityResultContract.SynchronousResult(PermissionAnswer.Granted) else null

        override fun parseResult(resultCode: Int, intent: Intent?): PermissionAnswer {
            val grants = intent?.getIntArrayExtra(
                ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
            )
            if (grants == null || grants.isEmpty()) return PermissionAnswer.Cancelled
            return if (grants[0] == PackageManager.PERMISSION_GRANTED) PermissionAnswer.Granted else PermissionAnswer.Refused
        }
    }

    /** One kind of question, asked one at a time under a key that stays the same from window to window.
     *  [unanswered] is what the one who asked is told when the screen that was opened can no longer answer.
     *  Everything but [ask] runs on the main thread. */
    private inner class Kind<I, O : Any>(
        private val key: String,
        private val contract: ActivityResultContract<I, O>,
        private val unanswered: O,
    ) {
        private val turn = Mutex()
        private val launchers = HashMap<ComponentActivity, ActivityResultLauncher<I>>()

        // The question that is open, the window it was asked from (null while that window is being made anew),
        // and whether that window has stepped back for the screen that was opened.
        private var waiting: CompletableDeferred<O>? = null
        private var asked: ComponentActivity? = null
        private var covered = false

        fun attach(activity: ComponentActivity) {
            // An answer that came while no window was listening is handed over right here.
            launchers[activity] = activity.activityResultRegistry.register(key, contract) { answer -> answered(answer) }
            if (waiting != null && asked == null) asked = activity
        }

        fun detach(activity: ComponentActivity) {
            launchers.remove(activity)?.unregister()
            if (asked !== activity) return
            // A window that is closed for good takes its picker's answer with it; one that is made anew gets it
            // once it is back.
            if (activity.isFinishing) {
                answered(unanswered)
                return
            }
            asked = null
            // A window made anew for a change of the phone's settings may come to the front for a moment even
            // under a picker that is still open, so that moment says nothing: it has to step back itself first.
            if (activity.isChangingConfigurations) covered = false
        }

        fun paused(window: Any) {
            if (waiting != null && asked === window) covered = true
        }

        /** An answer reaches a window before the window is in front again. So a question still open while its
         *  window, having stepped back for the screen that was opened, is in front once more and asks the next
         *  one, was never answered and never will be: it is let go, or it would keep every later one waiting. */
        private fun letGo() {
            val window = asked ?: return
            if (waiting == null || !covered || window !== current) return
            if (window.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) answered(unanswered)
        }

        /** Null when there is no window, or nothing on the phone took the question. A second question waits
         *  until the first is answered. */
        suspend fun ask(input: I): O? {
            withContext(Dispatchers.Main.immediate) { letGo() }
            // Whoever leaves while still waiting for a turn opens nothing.
            turn.lock()
            // Once a screen is open its turn lasts until that screen answers, even when the one who asked has
            // gone: the answer of one question must never be taken for the next one's.
            return c.scopes.app.async(Dispatchers.Main.immediate) {
                try {
                    open(input)
                } finally {
                    turn.unlock()
                }
            }.await()
        }

        private suspend fun open(input: I): O? {
            val from = current ?: return null
            val launcher = launchers[from] ?: return null
            val answer = CompletableDeferred<O>()
            waiting = answer
            asked = from
            covered = false
            try {
                launcher.launch(input)
            } catch (refused: Exception) {
                if (waiting === answer) forget()
                return null
            }
            return answer.await()
        }

        private fun answered(answer: O) {
            val to = waiting ?: return
            forget()
            to.complete(answer)
        }

        private fun forget() {
            waiting = null
            asked = null
            covered = false
        }
    }
}
