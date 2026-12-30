package com.focusinbox.app

import org.junit.Assert.*
import org.junit.Test

class WidgetModelTest {
    private val running=WidgetState("RUNNING",7,100_000,0,35,true,2,false,true)
    @Test fun actionsDependOnStateAndPendingWork() {
        assertEquals(WidgetAction.ANALYZE,running.primary)
        assertTrue(running.allows(WidgetAction.ANALYZE,7))
        assertFalse(running.copy(pending=0).primaryEnabled)
        assertFalse(running.copy(busy=true).allows(WidgetAction.ANALYZE,7))
        assertTrue(running.copy(busy=true).allows(WidgetAction.END,7))
        assertTrue(running.copy(pending=0).allows(WidgetAction.END,7))
        assertEquals(WidgetAction.RESUME,running.copy(timerState="PAUSED").primary)
        assertTrue(running.copy(timerState="PAUSED").allows(WidgetAction.RESUME,7))
        assertEquals(WidgetAction.START,running.copy(timerState="IDLE").primary)
        assertTrue(running.copy(timerState="IDLE").allows(WidgetAction.START,7))
        assertFalse(running.copy(timerState="IDLE").allows(WidgetAction.END,7))
    }
    @Test fun oldButtonsCannotChangeANewRound() {
        for(action in WidgetAction.entries) assertFalse(running.allows(action,6))
        assertFalse(running.allows(WidgetAction.START,7))
        assertFalse(running.allows(WidgetAction.RESUME,7))
    }
    @Test fun setupDoesNotSilentlyOpenAnActivityOrPreventStopping() {
        val missing=running.copy(ready=false)
        assertEquals(WidgetAction.SETUP,missing.primary)
        assertFalse(missing.allows(WidgetAction.ANALYZE,7))
        assertFalse(missing.allows(WidgetAction.SETUP,7))
        assertTrue(missing.allows(WidgetAction.END,7))
    }
    @Test fun rapidSecondTapOnlyBlocksTheReboundCommandOnTheSameWidget() {
        val guard=WidgetTapGuard()
        assertFalse(guard.blocks(15,7,1000))
        guard.changed(15,8,1000,fromPresetButton=true)
        assertTrue(guard.blocks(15,8,1449))
        assertTrue(guard.blocksLink(15,8,1200))
        assertFalse(guard.blocks(16,8,1200))
        assertFalse(guard.blocks(0,8,1200))
        assertFalse(guard.blocks(15,9,1200))
        assertFalse(guard.blocks(15,8,1450))
        assertFalse(guard.blocksLink(15,8,1450))
        guard.changed(16,9,1500)
        assertFalse(guard.blocksLink(16,9,1550))
        assertTrue(guard.blocks(16,9,1550))
    }
    @Test fun revokedAccessBlocksEveryStartButNeverTrapsAnActiveTimer() {
        val missing=running.copy(access=WidgetAccess.MISSING)
        val idle=missing.copy(timerState="IDLE")
        assertEquals(WidgetAction.SETUP,idle.primary)
        for(action in listOf(WidgetAction.START,WidgetAction.START_25,WidgetAction.START_35,WidgetAction.START_45))
            assertFalse(idle.allows(action,7))
        for(state in listOf(missing,running.copy(ready=false))) {
            assertFalse(state.allows(WidgetAction.ANALYZE,7))
            assertTrue(state.allows(WidgetAction.PAUSE,7))
            assertTrue(state.allows(WidgetAction.END,7))
            val paused=state.copy(timerState="PAUSED")
            assertEquals(WidgetAction.RESUME,paused.primary)
            assertTrue(paused.allows(WidgetAction.RESUME,7))
            assertTrue(paused.allows(WidgetAction.END,7))
        }
        // A service reconnect is transient. Pending notifications can still be analyzed.
        assertTrue(running.copy(access=WidgetAccess.DISCONNECTED).allows(WidgetAction.ANALYZE,7))
    }
    @Test fun countdownIsCalculatedFromDeadlineNotRefreshCount() {
        assertEquals(40_000L,running.remainingAt(60_000))
        assertEquals(0L,running.remainingAt(120_000))
        assertEquals(30_000L,running.copy(timerState="PAUSED",remaining=30_000).remainingAt(200_000))
        assertEquals(2_100_000L,running.copy(timerState="IDLE").remainingAt(200_000))
        assertEquals("180:00",WidgetState.time(10_800_000))
        assertEquals("00:01",WidgetState.time(1))
        assertEquals("00:00",WidgetState.time(-1))
    }
    @Test fun quickPresetsRequireIdleAndPauseRequiresTheCurrentRunningToken() {
        for(action in listOf(WidgetAction.START_25,WidgetAction.START_35,WidgetAction.START_45)) {
            assertTrue(running.copy(timerState="IDLE").allows(action,7))
            assertFalse(running.allows(action,7))
            assertFalse(running.copy(timerState="PAUSED").allows(action,7))
            assertFalse(running.copy(timerState="IDLE",ready=false).allows(action,7))
        }
        assertTrue(running.copy(busy=true,pending=0).allows(WidgetAction.PAUSE,7))
        assertFalse(running.allows(WidgetAction.PAUSE,6))
        assertFalse(running.copy(timerState="PAUSED").allows(WidgetAction.PAUSE,7))
        assertFalse(running.copy(timerState="IDLE").allows(WidgetAction.PAUSE,7))
    }

}
