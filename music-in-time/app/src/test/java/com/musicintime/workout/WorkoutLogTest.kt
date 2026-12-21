package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class WorkoutLogTest {
    private class LogRig(settings: WorkoutSettings) {
        val time = FakeTime()
        val bells = RecordingBells(time)
        var wall = 1_700_000_000_000L
        val sessions = mutableListOf<WorkoutSession>()
        val timer = WorkoutTimerController(
            clock = { time.now },
            scheduler = time,
            bells = bells,
            settings = { settings.copy(preparationSec = 0) },
            wallClock = { wall + time.now },
            onSessionEnded = { sessions += it },
        )
    }

    @Test
    fun sessionCountsSetsAndLeavesOutPauses() {
        val r = LogRig(WorkoutSettings(intervalSec = 90, workoutSec = 30))
        val t0 = r.time.now
        r.timer.enable()
        r.time.advanceBy(130_000) // set 1 done at 30 s, cycle 2 started at 120 s
        r.timer.pause()
        r.time.advanceBy(600_000) // 10 min paused
        r.timer.resume()
        r.time.advanceBy(50_000)
        r.timer.disable()
        assertEquals(1, r.sessions.size)
        val s = r.sessions[0]
        assertEquals(180_000L, s.activeMs)
        assertEquals(r.wall + t0, s.startMs)
        assertEquals(r.wall + r.time.now, s.endMs)
        assertEquals(30, s.workoutSec)
        assertEquals(90, s.intervalSec)
        assertTrue(s.sets >= 1)
    }

    @Test
    fun resetSetsStillCountedInTheLog_undoTakesThemBack() {
        val r = LogRig(WorkoutSettings(intervalSec = 60))
        r.timer.enable()
        r.time.advanceBy(185_000) // 3 sets (gym sets: one per interval)
        assertEquals(3, r.timer.state.value.setsDone)
        r.timer.resetSets()
        r.time.advanceBy(130_000) // 2 more after the reset (preparation 0 → starts at once)
        val shown = r.timer.state.value.setsDone
        r.timer.disable()
        assertEquals(3 + shown, r.sessions.single().sets)

        val r2 = LogRig(WorkoutSettings(intervalSec = 60))
        r2.timer.enable()
        r2.time.advanceBy(125_000)
        r2.timer.resetSets()
        r2.timer.undoResetSets()
        r2.timer.disable()
        assertEquals(2, r2.sessions.single().sets)
    }

    @Test
    fun disableWhileOffLogsNothing_andShortEmptySessionIsNotWorthLogging() {
        val r = LogRig(WorkoutSettings(intervalSec = 60))
        assertFalse(r.timer.disable())
        assertTrue(r.sessions.isEmpty())
        r.timer.enable()
        r.time.advanceBy(10_000)
        r.timer.disable()
        assertFalse(r.sessions.single().worthLogging)
    }

    private val zone: ZoneId = ZoneOffset.UTC
    private fun at(date: String, hour: Int, sets: Int = 5, min: Long = 30) =
        LocalDate.parse(date).atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli().let {
            WorkoutSession(it, it + min * 60_000, min * 60_000, sets, 0, 90)
        }

    @Test
    fun statsWeekMonthStreakAndDays() {
        val list = listOf(
            at("2026-12-14", 18), // Monday
            at("2026-12-19", 9),
            at("2026-12-20", 19, sets = 10),
            at("2026-12-21", 7),
            at("2026-12-21", 20, sets = 3),
            at("2026-11-30", 18),
        )
        val today = LocalDate.parse("2026-12-21") // Monday
        assertEquals(WorkoutTotals(2, 8, 60 * 60_000L), WorkoutStats.thisWeek(list, today, zone))
        assertEquals(5, WorkoutStats.thisMonth(list, today, zone).sessions)
        assertEquals(3, WorkoutStats.streakDays(list, today, zone))
        // Streak survives until today's workout: on the 22nd with nothing yet it's still 3.
        assertEquals(3, WorkoutStats.streakDays(list, LocalDate.parse("2026-12-22"), zone))
        assertEquals(0, WorkoutStats.streakDays(list, LocalDate.parse("2026-12-23"), zone))
        val days = WorkoutStats.byDay(list, zone)
        assertEquals(LocalDate.parse("2026-12-21"), days.first().first)
        assertEquals(listOf(20, 7), days.first().second.map { java.time.Instant.ofEpochMilli(it.startMs).atZone(zone).hour })
        val csv = WorkoutStats.csv(list, zone).lines()
        assertEquals("date,start,end,active_min,sets,workout_sec,interval_sec", csv[0])
        assertEquals("2026-11-30,18:00,18:30,30.0,5,0,90", csv[1])
        assertEquals("1 h 05 min", WorkoutStats.duration(65 * 60_000L))
        assertEquals("12 min", WorkoutStats.duration(12 * 60_000L + 5_000))
    }
}
