package com.nuvio.tv.cameras

import com.nuvio.tv.cameras.CameraAlert.Seen
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraMomentsTest {
    private fun one(from: String, to: String, kind: String) = """{"From":"2027-01-01 $from","To":"2027-01-01 $to","Kind":"$kind"}"""

    @Test
    fun onlyPeopleAndNotAllDayFiles() {
        val read = CameraMoment.read("[" + listOf(
            one("23:25:00", "23:25:30", "people, md"), one("22:00:00", "22:00:20", "md"),
            one("21:00:00", "21:00:20", "visitor, people"), one("10:00:00", "11:00:00", "sched, people")
        ).joinToString(",") + "]")
        assertEquals(listOf(Seen.PERSON, Seen.VISITOR), read.map { it.what })
        assertTrue(CameraMoment.read("nonsense").isEmpty())
    }

    @Test
    fun clipHasAFewSecondsAroundAndAnEnd() {
        val at = LocalDateTime.of(2027, 1, 1, 23, 25)
        assertEquals(CameraClip("2027-01-01 23:24:55", "2027-01-01 23:25:25"), CameraMoment(at, at, Seen.PERSON).clip())
        assertEquals("2027-01-01 23:28:00", CameraMoment(at, at.plusMinutes(8), Seen.PERSON).clip().to)
    }

    @Test
    fun theSameMomentShowsOnce() {
        val at = LocalDateTime.of(2027, 1, 1, 23, 25)
        fun person(from: LocalDateTime) = CameraMoment(from, from.plusSeconds(20), Seen.PERSON)
        val both = CameraMoment.together(listOf(person(at), person(at.minusHours(1))), listOf(person(at.plusSeconds(40)), person(at.plusMinutes(30))))
        assertEquals(listOf(at.plusMinutes(30), at, at.minusHours(1)), both.map { it.from })
    }

    @Test
    fun remembersWhoWasSeen() {
        var kept = CameraAlerts.withSeen(null, 1_000_000, Seen.PERSON)
        assertEquals(kept, CameraAlerts.withSeen(kept, 1_030_000, Seen.PERSON)) // still there
        kept = CameraAlerts.withSeen(kept, 2_000_000, Seen.VISITOR)
        assertEquals(listOf(2_000_000L to Seen.VISITOR, 1_000_000L to Seen.PERSON), CameraAlerts.readSeen(kept))
        for (i in 3..60) kept = CameraAlerts.withSeen(kept, i * 1_000_000L, Seen.PERSON)
        assertEquals(30, CameraAlerts.readSeen(kept).size)
    }
}
