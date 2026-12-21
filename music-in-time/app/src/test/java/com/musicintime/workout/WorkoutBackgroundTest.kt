package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Background execution: callbacks arriving late (CPU busy, screen off) or not at all
 * for a while (device asleep, process frozen) must not shift the bell grid.
 */
class WorkoutBackgroundTest {

    @Test
    fun lateCallbacksDoNotAccumulateDrift() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30), jitterMs = 37)
        r.enable()
        r.time.advanceTo(r.t0 + 100 * 150_000L + 1_000)
        val starts = r.bells.rung.filter { it.bell == Bell.START }.map { it.at - r.t0 }
        assertEquals(101, starts.size)
        starts.forEachIndexed { k, at ->
            val ideal = k * 150_000L
            // Each bell is late by at most one callback's jitter — never by k × jitter.
            assertTrue("bell $k at $at, ideal $ideal", at - ideal in 0..37)
        }
    }

    @Test
    fun deviceAsleep_missedBellsAreSkippedNotBurst_gridKept() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(1_000)
        r.time.freezeFor(1_000_000) // ~16 min with nothing running
        r.time.advanceBy(1)          // the pending callback finally fires, very late
        assertEquals("no stale bell, no burst", 1, r.bells.rung.size)
        // Still on the original grid: next bell at the next multiple of 120 s.
        val elapsed = r.time.now - r.t0
        val nextIdeal = (elapsed / 120_000 + 1) * 120_000
        r.time.advanceTo(r.t0 + nextIdeal)
        assertEquals(r.t0 + nextIdeal, r.bells.rung.last().at)
        assertEquals(2, r.bells.rung.size)
    }

    @Test
    fun shortlyLateBellStillRings() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(119_500)
        r.time.freezeFor(2_000) // tick due at 120 s delivered at 121.5 s
        r.time.advanceBy(1)
        assertEquals(2, r.bells.rung.size)
        assertEquals(Bell.START, r.bells.rung[1].bell)
    }

    @Test
    fun atMostOneScheduledCallbackAtAnyTime() {
        val r = Rig(WorkoutSettings(intervalSec = 30, workoutSec = 10))
        r.enable()
        repeat(200) {
            r.time.advanceBy(733)
            assertEquals(1, r.time.activeJobs)
            assertEquals(1, r.timer.pendingCallbacks)
        }
    }

    @Test
    fun timerIsIndependentOfMusic_onlyItsOwnClockDrivesIt() {
        // The controller has no player dependency at all: pausing, stopping, changing
        // tracks or Bluetooth (dis)connects can't reach it. Running for an hour with
        // nothing but the clock gives every bell.
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(3_600_000)
        assertEquals(31, r.bells.rung.size)
        assertTrue(r.timer.state.value.enabled)
    }
}
