package de.tactics.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class LiveClockTest {
    private val context = RuntimeEnvironment.getApplication()
    private val minute = 60_000L
    private val start = 1_000_000_000L

    @Test
    fun clockCountsOnlyWhileRunning() {
        val running = LiveClock().toggled(start)
        assertTrue(running.running)
        assertEquals(20 * minute, running.elapsed(start + 20 * minute))

        val paused = running.toggled(start + 30 * minute)
        assertFalse(paused.running)
        assertEquals(30 * minute, paused.elapsed(start + 45 * minute))

        val second = paused.toggled(start + 45 * minute)
        assertEquals(35 * minute, second.elapsed(start + 50 * minute))
    }

    @Test
    fun settingTheTimeKeepsRunningState() {
        val now = start + 50 * minute
        val running = LiveClock().toggled(start).withElapsed(45 * minute, now)
        assertTrue(running.running)
        assertEquals(46 * minute, running.elapsed(now + minute))
        assertFalse(LiveClock().withElapsed(45 * minute, now).running)
        assertEquals(0L, LiveClock().withElapsed(-minute, now).elapsed(now))
    }

    @Test
    fun runningClockSurvivesRestart() {
        LiveClockStore(context).saveClock(7, LiveClock().toggled(start))
        // Neuer Speicher wie nach einem Neustart der App
        val restored = LiveClockStore(context).clock(7).recovered(start + 25 * minute, 90)
        assertEquals(25 * minute, restored.elapsed(start + 25 * minute))
        assertEquals(LiveClock(), LiveClockStore(context).clock(8))
    }

    @Test
    fun forgottenClockStopsAtMatchLength() {
        val clock = LiveClock().toggled(start).recovered(start + 48 * 60 * minute, 60)
        assertFalse(clock.running)
        assertEquals(60 * minute, clock.elapsed(start))
    }

    @Test
    fun lengthIsKeptPerMatchAndSuggestedForNext() {
        val store = LiveClockStore(context)
        assertEquals(90, store.length(1))
        store.saveLength(1, 60)
        store.saveLength(2, 80)
        assertEquals(60, store.length(1))
        assertEquals(80, store.length(3))
        store.clearAll()
        assertEquals(80, store.length(1))
    }
}
