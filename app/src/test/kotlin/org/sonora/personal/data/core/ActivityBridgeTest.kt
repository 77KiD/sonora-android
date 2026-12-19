package org.sonora.personal.data.core

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.sonora.personal.data.PermissionAnswer

/** The window's side of pickers and permissions: who gets which answer, and what a window made anew keeps.
 *  Answers are handed to the window the way the phone hands them, through the calls the test library marks as
 *  old. */
@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityBridgeTest {
    /** A window that joins and leaves the bridge as MainActivity does. */
    open class Window : ComponentActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            bridge.attach(this)
            super.onCreate(savedInstanceState)
        }

        override fun onDestroy() {
            super.onDestroy()
            bridge.detach(this)
        }
    }

    /** A window that joins only once what it kept has been read back. */
    class LateWindow : ComponentActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            bridge.attach(this)
        }

        override fun onDestroy() {
            super.onDestroy()
            bridge.detach(this)
        }
    }

    companion object {
        internal lateinit var bridge: ActivityBridge
    }

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val c = TestContainer(app).also { bridge = it.platform as ActivityBridge }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    /** Asks and hands back where the answer will be found. */
    private fun ask(intent: Intent): Pair<Job, Array<ActivityResult?>> {
        val answer = arrayOfNulls<ActivityResult>(1)
        val job = c.scopes.app.launch { answer[0] = bridge.forResult(intent) }
        settle()
        return job to answer
    }

    @Test fun withoutAWindowNothingIsAskedOrStarted() {
        val (job, answer) = ask(Intent("org.sonora.test.PICK"))
        assertTrue(job.isCompleted)
        assertNull(answer[0])
        assertFalse(bridge.start(Intent("org.sonora.test.OPEN")))
        assertFalse(bridge.rationale(Manifest.permission.RECORD_AUDIO))
        assertNull(bridge.withActivity { it })
    }

    @Test fun anAnswerGoesToTheOneWhoAsked() {
        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        assertSame(window, bridge.withActivity { it })

        val pick = Intent("org.sonora.test.PICK")
        val (job, answer) = ask(pick)
        assertFalse(job.isCompleted)
        val opened = shadowOf(window).nextStartedActivityForResult
        assertEquals("org.sonora.test.PICK", opened.intent.action)

        val data = Intent().putExtra("picked", 7)
        shadowOf(window).callOnActivityResult(opened.requestCode, Activity.RESULT_OK, data)
        settle()
        assertTrue(job.isCompleted)
        assertEquals(Activity.RESULT_OK, answer[0]!!.resultCode)
        assertEquals(7, answer[0]!!.data!!.getIntExtra("picked", 0))
    }

    @Test fun aSecondQuestionWaitsForTheFirst() {
        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        val (first, firstAnswer) = ask(Intent("org.sonora.test.ONE"))
        val (second, secondAnswer) = ask(Intent("org.sonora.test.TWO"))
        val one = shadowOf(window).nextStartedActivityForResult
        assertEquals("org.sonora.test.ONE", one.intent.action)
        assertNull(shadowOf(window).nextStartedActivityForResult)

        shadowOf(window).callOnActivityResult(one.requestCode, Activity.RESULT_CANCELED, null)
        settle()
        assertTrue(first.isCompleted)
        assertEquals(Activity.RESULT_CANCELED, firstAnswer[0]!!.resultCode)
        assertFalse(second.isCompleted)

        val two = shadowOf(window).nextStartedActivityForResult
        assertEquals("org.sonora.test.TWO", two.intent.action)
        shadowOf(window).callOnActivityResult(two.requestCode, Activity.RESULT_OK, null)
        settle()
        assertTrue(second.isCompleted)
        assertEquals(Activity.RESULT_OK, secondAnswer[0]!!.resultCode)
    }

    @Test fun whoeverLeavesWhileWaitingForATurnOpensNothing() {
        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        val (first, _) = ask(Intent("org.sonora.test.ONE"))
        val (second, _) = ask(Intent("org.sonora.test.TWO"))
        val one = shadowOf(window).nextStartedActivityForResult
        second.cancel()
        settle()

        shadowOf(window).callOnActivityResult(one.requestCode, Activity.RESULT_OK, null)
        settle()
        assertTrue(first.isCompleted)
        assertNull(shadowOf(window).nextStartedActivityForResult)

        // The turn was given back: a third question opens.
        val (third, _) = ask(Intent("org.sonora.test.THREE"))
        assertFalse(third.isCompleted)
        assertEquals("org.sonora.test.THREE", shadowOf(window).nextStartedActivityForResult.intent.action)
    }

    @Test fun anAnswerFindsTheOneWhoAskedAfterTheWindowWasMadeAnew() {
        val controller = Robolectric.buildActivity(Window::class.java).setup()
        val before = controller.get()
        val (job, answer) = ask(Intent("org.sonora.test.PICK"))
        val opened = shadowOf(before).nextStartedActivityForResult

        controller.recreate()
        val after = controller.get()
        assertTrue(before !== after)
        assertSame(after, bridge.withActivity { it })
        assertFalse(job.isCompleted)

        shadowOf(after).callOnActivityResult(opened.requestCode, Activity.RESULT_OK, Intent().putExtra("picked", 9))
        settle()
        assertTrue(job.isCompleted)
        assertEquals(9, answer[0]!!.data!!.getIntExtra("picked", 0))
    }

    @Test fun anAnswerFindsTheOneWhoAskedWhenTheNewWindowJoinsLate() {
        val controller = Robolectric.buildActivity(LateWindow::class.java).setup()
        val (job, answer) = ask(Intent("org.sonora.test.PICK"))
        val opened = shadowOf(controller.get()).nextStartedActivityForResult

        controller.recreate()
        assertFalse(job.isCompleted)
        shadowOf(controller.get()).callOnActivityResult(opened.requestCode, Activity.RESULT_OK, Intent().putExtra("picked", 4))
        settle()
        assertTrue(job.isCompleted)
        assertEquals(4, answer[0]!!.data!!.getIntExtra("picked", 0))
    }

    @Test fun aWindowClosedForGoodAnswersAsIfThePickerWasLeft() {
        val controller = Robolectric.buildActivity(Window::class.java).setup()
        val (job, answer) = ask(Intent("org.sonora.test.PICK"))
        assertFalse(job.isCompleted)

        controller.get().finish()
        controller.pause().stop().destroy()
        settle()
        assertTrue(job.isCompleted)
        assertEquals(Activity.RESULT_CANCELED, answer[0]!!.resultCode)
        assertNull(bridge.withActivity { it })
    }

    @Test fun aQuestionThatCanNoLongerBeAnsweredIsLetGoWhenTheNextIsAsked() {
        val controller = Robolectric.buildActivity(Window::class.java).setup()
        val window = controller.get()
        val (first, firstAnswer) = ask(Intent("org.sonora.test.ONE"))
        shadowOf(window).nextStartedActivityForResult
        // The picker came and went and no answer was brought back.
        controller.pause().resume()
        settle()
        assertFalse(first.isCompleted)

        val (second, _) = ask(Intent("org.sonora.test.TWO"))
        assertTrue(first.isCompleted)
        assertEquals(Activity.RESULT_CANCELED, firstAnswer[0]!!.resultCode)
        assertFalse(second.isCompleted)
        assertEquals("org.sonora.test.TWO", shadowOf(window).nextStartedActivityForResult.intent.action)
    }

    @Test fun nothingThatTakesTheQuestionIsNoAnswerAtAll() {
        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        shadowOf(app).checkActivities(true)
        val (job, answer) = ask(Intent("org.sonora.test.NOBODY"))
        assertTrue(job.isCompleted)
        assertNull(answer[0])
        assertFalse(bridge.start(Intent("org.sonora.test.NOBODY")))

        // The turn was given back.
        shadowOf(app).checkActivities(false)
        val (next, _) = ask(Intent("org.sonora.test.PICK"))
        assertFalse(next.isCompleted)
        assertNotNull(shadowOf(window).nextStartedActivityForResult)
        assertTrue(bridge.start(Intent("org.sonora.test.OPEN")))
    }

    @Test fun aPermissionIsAskedForOnlyWhileItIsNotGranted() {
        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        val name = Manifest.permission.RECORD_AUDIO
        assertFalse(bridge.granted(name))

        val answer = arrayOfNulls<Boolean>(1)
        val job = c.scopes.app.launch { answer[0] = bridge.permission(name) }
        settle()
        val request = shadowOf(window).lastRequestedPermission
        assertEquals(listOf(name), request.requestedPermissions.toList())
        if (!job.isCompleted) {
            window.onRequestPermissionsResult(request.requestCode, arrayOf(name), intArrayOf(PackageManager.PERMISSION_DENIED))
            settle()
        }
        assertTrue(job.isCompleted)
        assertEquals(false, answer[0])

        shadowOf(app).grantPermissions(name)
        assertTrue(bridge.granted(name))
        val again = c.scopes.app.launch { answer[0] = bridge.permission(name) }
        settle()
        assertTrue(again.isCompleted)
        assertEquals(true, answer[0])
    }

    /** Asks for a permission and hands back where the answer will be found. */
    private fun request(name: String): Pair<Job, Array<PermissionAnswer?>> {
        val answer = arrayOfNulls<PermissionAnswer>(1)
        val job = c.scopes.app.launch { answer[0] = bridge.request(name) }
        settle()
        return job to answer
    }

    @Test fun aPermissionAnswerTellsARefusalFromABreakOffAndFromNoAnswer() {
        val name = Manifest.permission.RECORD_AUDIO
        // No window: nothing is asked and no answer comes, as onRequestPermissionsResult never ran.
        val (alone, unanswered) = request(name)
        assertTrue(alone.isCompleted)
        assertEquals(PermissionAnswer.Unanswered, unanswered[0])

        // A window takes one permission question at a time until Android itself has answered it, so each
        // answer here is handed to a window of its own.
        val first = Robolectric.buildActivity(Window::class.java).setup().get()
        val (refusedJob, refused) = request(name)
        first.onRequestPermissionsResult(
            shadowOf(first).lastRequestedPermission.requestCode, arrayOf(name), intArrayOf(PackageManager.PERMISSION_DENIED),
        )
        settle()
        assertTrue(refusedJob.isCompleted)
        assertEquals(PermissionAnswer.Refused, refused[0])

        // An answer that names no permission was broken off (grants.length == 0).
        val second = Robolectric.buildActivity(Window::class.java).setup().get()
        val (cancelledJob, cancelled) = request(name)
        assertFalse(cancelledJob.isCompleted)
        second.onRequestPermissionsResult(shadowOf(second).lastRequestedPermission.requestCode, emptyArray(), IntArray(0))
        settle()
        assertTrue(cancelledJob.isCompleted)
        assertEquals(PermissionAnswer.Cancelled, cancelled[0])

        val third = Robolectric.buildActivity(Window::class.java).setup().get()
        val (grantedJob, granted) = request(name)
        assertFalse(grantedJob.isCompleted)
        third.onRequestPermissionsResult(
            shadowOf(third).lastRequestedPermission.requestCode, arrayOf(name), intArrayOf(PackageManager.PERMISSION_GRANTED),
        )
        settle()
        assertTrue(grantedJob.isCompleted)
        assertEquals(PermissionAnswer.Granted, granted[0])

        // What is held already is granted without a question.
        shadowOf(app).grantPermissions(name)
        val (heldJob, held) = request(name)
        assertTrue(heldJob.isCompleted)
        assertEquals(PermissionAnswer.Granted, held[0])
    }

    /** Asks for a consent and hands back where the answer will be found. */
    private fun consent(): Pair<Job, Array<Boolean?>> {
        val sender = PendingIntent.getActivity(app, 0, Intent("org.sonora.test.CONSENT"), PendingIntent.FLAG_IMMUTABLE)
            .intentSender
        val answer = arrayOfNulls<Boolean>(1)
        val job = c.scopes.app.launch { answer[0] = bridge.consentAnswer(sender) }
        settle()
        return job to answer
    }

    @Test fun aConsentScreenThatCannotBeShownIsNoRefusal() {
        // No window: nothing could be shown.
        val (alone, none) = consent()
        assertTrue(alone.isCompleted)
        assertNull(none[0])

        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        val (allowedJob, allowed) = consent()
        assertFalse(allowedJob.isCompleted)
        shadowOf(window).callOnActivityResult(shadowOf(window).lastIntentSenderRequest.requestCode, Activity.RESULT_OK, null)
        settle()
        assertEquals(true, allowed[0])

        val (refusedJob, refused) = consent()
        assertFalse(refusedJob.isCompleted)
        shadowOf(window).callOnActivityResult(shadowOf(window).lastIntentSenderRequest.requestCode, Activity.RESULT_CANCELED, null)
        settle()
        assertEquals(false, refused[0])

        // Sending the screen failed: the answer is a cancel that carries the reason, and it is told apart.
        shadowOf(window).setThrowIntentSenderException(true)
        val (failedJob, failed) = consent()
        settle()
        assertTrue(failedJob.isCompleted)
        assertNull(failed[0])
    }
}
