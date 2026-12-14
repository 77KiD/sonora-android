package org.sonora.personal.data.core

import android.Manifest
import android.app.Activity
import android.app.Application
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
}
