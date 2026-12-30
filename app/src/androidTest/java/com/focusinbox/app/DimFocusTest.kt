package com.focusinbox.app

import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DimFocusTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val context = ins.targetContext
    private val settings = Settings(context)
    private val previousMode = settings.focusMode
    private val previousMinutes = settings.minutes
    private val previouslyEnabled = settings.enabled
    private val previousAppearance = settings.appearance
    private val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
    private lateinit var activity: MainActivity

    @Before fun start() {
        settings.enabled = false
        settings.appearance = AppearanceMode.SYSTEM
        settings.focusMode = FocusMode.SINGLE
        settings.minutes = 35
        TimerEngine.rest(context)
        activity = ins.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        ins.waitForIdleSync()
    }

    @After fun close() {
        ins.runOnMainSync { activity.finish() }
        TimerEngine.rest(context)
        settings.focusMode = previousMode
        settings.minutes = previousMinutes
        settings.enabled = previouslyEnabled
        settings.appearance = previousAppearance
        ins.waitForIdleSync()
    }

    private fun enter(): DimFocusDialog {
        lateinit var dialog: DimFocusDialog
        ins.runOnMainSync {
            activity.findViewById<View>(R.id.dim_focus).performClick()
            val field = MainActivity::class.java.getDeclaredField("dimFocus").apply { isAccessible = true }
            dialog = field.get(activity) as DimFocusDialog
        }
        ins.waitForIdleSync()
        return dialog
    }

    private fun timer() = Store(context).use { it.timer() }
    private fun await(test: () -> Boolean) {
        // A deliberately unscheduled round can take one full UI tick after its deadline.
        val deadline = SystemClock.uptimeMillis() + 7000
        while (SystemClock.uptimeMillis() < deadline) {
            var done = false
            ins.runOnMainSync { done = test() }
            if (done) return
            SystemClock.sleep(40)
        }
        fail("Dim display did not follow the running timer")
    }

    @Test fun blackScreenCanBePeekedAndDismissedWithoutRestartingTheTimer() {
        val initialBrightness = activity.window.attributes.screenBrightness
        val dialog = enter()
        val first = timer()
        assertEquals("RUNNING", first.state)
        assertEquals(35 * 60_000L, first.interval)
        ins.runOnMainSync {
            val window = dialog.window!!
            assertTrue(window.attributes.flags and keepOn != 0)
            assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
            val clock = dialog.findViewById<TextView>(R.id.dim_clock)
            dialog.findViewById<View>(R.id.dim_toggle_clock).performClick()
            assertFalse(clock.isShown)
            assertFalse(dialog.findViewById<View>(R.id.round_note).isShown)
            assertFalse(dialog.findViewById<View>(R.id.round_progress).isShown)
            assertFalse(dialog.findViewById<View>(R.id.dim_controls).isShown)
            assertEquals(0f, window.attributes.screenBrightness, 0f)
            dialog.findViewById<View>(R.id.dim_screen).performClick()
            assertTrue(clock.isShown)
            dialog.findViewById<View>(R.id.dim_toggle_clock).performClick()
            assertTrue(clock.isShown)
            assertTrue(window.attributes.screenBrightness in 0.001f..0.05f)
            ins.callActivityOnPause(activity)
            assertEquals(0, window.attributes.flags and keepOn)
            ins.callActivityOnResume(activity)
            assertTrue(window.attributes.flags and keepOn != 0)
            dialog.findViewById<View>(R.id.dim_screen).performClick()
            dialog.findViewById<View>(R.id.dim_exit).performClick()
        }
        ins.waitForIdleSync()
        assertFalse(dialog.isShowing)
        assertEquals(0, dialog.window!!.attributes.flags and keepOn)
        assertEquals(initialBrightness, activity.window.attributes.screenBrightness, 0f)
        assertEquals(0, activity.window.attributes.flags and keepOn)
        assertEquals(first, timer())
        val second = enter()
        assertEquals(first, timer())
        ins.runOnMainSync { second.cancel() }
        assertEquals(first, timer())
    }

    @Test fun hidingDuringATickStopsTheRollAndPeekingDoesNotResizeTheClock() {
        val dialog=enter()
        val clock=dialog.findViewById<CountdownTextView>(R.id.dim_clock)
        await { clock.isLaidOut && clock.hasWindowFocus() && clock.text.isNotBlank() }
        val round=timer()
        ins.runOnMainSync {
            val size=clock.textSize
            assertNotNull(clock.paint.shader)
            clock.setCountdown("25:00",false)
            clock.setCountdown("24:59")
            assertEquals(android.animation.ValueAnimator.areAnimatorsEnabled(),clock.isTransitionRunning)
            dialog.findViewById<View>(R.id.dim_toggle_clock).performClick()
            assertFalse(clock.isTransitionRunning)
            assertFalse(clock.isShown)
            dialog.findViewById<View>(R.id.dim_screen).performClick()
            assertTrue(clock.isShown)
            assertEquals(size,clock.textSize,0f)
            dialog.dismiss()
        }
        assertEquals(round,timer())
    }

    @Test fun automaticThemeChangesKeepTheSameBlackWindowAndDeadline() {
        val dialog = enter()
        val initial = timer()
        ins.runOnMainSync {
            dialog.findViewById<View>(R.id.dim_toggle_clock).performClick()
            for (night in listOf(Configuration.UI_MODE_NIGHT_YES, Configuration.UI_MODE_NIGHT_NO)) {
                val config = Configuration(activity.baseContext.resources.configuration)
                config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                activity.onConfigurationChanged(config)
                assertTrue(dialog.isShowing)
                assertFalse(dialog.findViewById<TextView>(R.id.dim_clock).isShown)
                assertFalse(dialog.findViewById<View>(R.id.dim_controls).isShown)
                assertTrue(dialog.window!!.attributes.flags and keepOn != 0)
                assertEquals(0f, dialog.window!!.attributes.screenBrightness, 0f)
            }
            dialog.dismiss()
        }
        ins.waitForIdleSync()
        assertEquals(initial, timer())
        assertTrue(activity.findViewById<TextView>(R.id.focus_clock).text.isNotEmpty())
    }

    @Test fun reopeningTheFocusScreenKeepsTheHeaderAndNavigationClearOfSystemBars() {
        val dialog = enter()
        ins.runOnMainSync { dialog.dismiss() }
        ins.waitForIdleSync()
        fun verticalBounds(): Pair<Int, Int> {
            val header = activity.findViewById<View>(R.id.page_header)
            val nav = activity.findViewById<View>(R.id.page_navigation)
            val point = IntArray(2)
            header.getLocationOnScreen(point)
            val top = point[1]
            nav.getLocationOnScreen(point)
            return top to (point[1] + nav.height)
        }
        lateinit var initial: Pair<Int, Int>
        ins.runOnMainSync {
            initial = verticalBounds()
            ins.callActivityOnPause(activity)
            ins.callActivityOnNewIntent(activity, Intent(activity, MainActivity::class.java))
            ins.callActivityOnResume(activity)
        }
        ins.waitForIdleSync()
        ins.runOnMainSync { assertEquals(initial, verticalBounds()) }
    }

    @Test fun loopingUsesTheNextRoundAndAnExternalPauseReleasesTheDisplay() {
        TimerEngine.setMode(context, FocusMode.LOOP)
        val first = Store(context).use { it.startFocus(1, FocusMode.LOOP, System.currentTimeMillis() - 56_000L) }
        val dialog = enter()
        val note = dialog.findViewById<TextView>(R.id.round_note)
        val progress = dialog.findViewById<TextView>(R.id.round_progress)
        val initialNote = RoundNotes.read(activity.resources, first.noteIndex)
        await { note.text.toString() == initialNote && progress.text.toString() == first.roundProgress(activity.resources) }
        ins.runOnMainSync {
            val clock = dialog.findViewById<View>(R.id.dim_clock)
            val block = clock.parent as View
            assertTrue(progress.top >= block.paddingTop && progress.bottom <= clock.top)
            assertTrue(note.top >= clock.bottom && note.bottom <= block.height - block.paddingBottom)
            for (caption in listOf(progress, note)) {
                val visible = android.graphics.Rect()
                assertTrue(caption.getGlobalVisibleRect(visible))
                assertEquals(caption.height, visible.height())
            }
        }
        await { dialog.session.roundId != first.roundId }
        val next = timer()
        val nextNote = RoundNotes.read(activity.resources, next.noteIndex)
        assertNotEquals(initialNote, nextNote)
        assertEquals(1L, next.completedRounds)
        await { note.text.toString() == nextNote && progress.text.toString() == next.roundProgress(activity.resources) }
        assertEquals(next.roundId, dialog.session.roundId)
        assertEquals(first.end, next.start)
        assertTrue(dialog.isShowing)
        assertTrue(dialog.window!!.attributes.flags and keepOn != 0)
        TimerEngine.pause(context)
        await { !dialog.isShowing }
        ins.waitForIdleSync()
        assertEquals("PAUSED", timer().state)
        await { activity.findViewById<TextView>(R.id.round_note).text.toString() == nextNote }
        val resumed = enter()
        await { resumed.findViewById<TextView>(R.id.round_note).text.toString() == nextNote }
        assertEquals(next.roundId, timer().roundId)
        assertEquals("RUNNING", timer().state)
        ins.runOnMainSync { resumed.cancel() }
    }

    @Test fun singleWithNoMessagesLetsTheScreenSleepAsSoonAsItFinishes() {
        Store(context).use { it.startFocus(1, FocusMode.SINGLE, System.currentTimeMillis() - 57_000L) }
        val dialog = enter()
        await { dialog.session.finished }
        assertEquals("IDLE", timer().state)
        assertEquals(0, dialog.window!!.attributes.flags and keepOn)
        ins.runOnMainSync { dialog.findViewById<View>(R.id.dim_screen).performClick() }
        assertFalse(dialog.isShowing)
    }

    @Test fun pendingSummaryKeepsOnlyItsOwnRoundAwakeAndHasATimeLimit() {
        val name = "dim-focus-test.db"
        context.deleteDatabase(name)
        try {
            Store(context, name, emptySet()) { DeliveryTarget.LOCAL }.use { db ->
                val first = db.startFocus(1, FocusMode.SINGLE)
                db.insert(Notice(key="demo", pkg="chat", app="Chat", title="Sam", body="Meet at three?",
                    at=first.start+1, kind="private"))
                db.stopFocus(first.end)
                val batch = db.batches().single()
                assertTrue(db.hasPendingSummary(first.roundId))
                assertFalse(db.hasPendingSummary(first.roundId+1))
                ins.runOnMainSync {
                    val session = DimFocusDialog.Session(first.roundId)
                    val dialog = DimFocusDialog(activity, session)
                    dialog.show()
                    try {
                        dialog.render(db.timer(), db)
                        assertTrue(dialog.window!!.attributes.flags and keepOn != 0)
                        db.claimAnalysis(batch.id)
                        db.transition(batch.id, "ANALYZING", "WAITING_RETRY")
                        dialog.render(db.timer(), db)
                        assertFalse(session.finished)
                        session.processingSince = SystemClock.elapsedRealtime() - 181_000L
                        dialog.render(db.timer(), db)
                        assertEquals(0, dialog.window!!.attributes.flags and keepOn)
                    } finally { dialog.dismiss() }
                }
                db.claimAnalysis(batch.id, autoRetry=true)
                db.transition(batch.id, "RETRY_ANALYZING", "READY")
                db.transition(batch.id, "READY", "SENDING")
                assertTrue(db.hasPendingSummary(first.roundId))
                db.transition(batch.id, "SENDING", "DONE")
                assertFalse(db.hasPendingSummary(first.roundId))
            }
        } finally { context.deleteDatabase(name) }
    }
}
