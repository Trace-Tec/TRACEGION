package com.nuvio.tv.cameras

import com.nuvio.tv.cameras.CameraAlert.Seen
import com.nuvio.tv.cameras.CameraAlerts.Level
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraAlertsTest {
    @Test
    fun tellsOnlyWhatWasChosen() {
        assertFalse(CameraAlerts.tells(Seen.PERSON, Level.OFF, null, null))
        assertTrue(CameraAlerts.tells(Seen.PERSON, Level.PERSON, null, null))
        assertTrue(CameraAlerts.tells(Seen.VISITOR, Level.PERSON, null, null))
        assertFalse(CameraAlerts.tells(Seen.MOTION, Level.PERSON, null, null))
        for (other in listOf(Seen.MOTION, Seen.VEHICLE, Seen.ANIMAL)) {
            assertFalse(CameraAlerts.tells(other, Level.PERSON, null, null))
            assertTrue(CameraAlerts.tells(other, Level.ANY, null, null))
        }
    }

    @Test
    fun tellsOnceAMinuteUnlessItTurnsOutToBeAPerson() {
        assertFalse(CameraAlerts.tells(Seen.PERSON, Level.PERSON, Seen.PERSON, 5_000))
        assertTrue(CameraAlerts.tells(Seen.PERSON, Level.PERSON, Seen.PERSON, CameraAlerts.AGAIN_MS))
        assertTrue(CameraAlerts.tells(Seen.PERSON, Level.ANY, Seen.MOTION, 1_000))
        assertTrue(CameraAlerts.tells(Seen.PERSON, Level.ANY, Seen.VEHICLE, 1_000))
        assertFalse(CameraAlerts.tells(Seen.MOTION, Level.ANY, Seen.PERSON, 1_000))
        assertFalse(CameraAlerts.tells(Seen.VEHICLE, Level.ANY, Seen.PERSON, 1_000))
    }

    @Test
    fun knowsTheNightAndTheHelpersWords() {
        for (hour in listOf(22, 23, 0, 6)) assertTrue(CameraAlerts.isNight(LocalTime.of(hour, 30)))
        for (hour in listOf(7, 12, 21)) assertFalse(CameraAlerts.isNight(LocalTime.of(hour, 30)))
        assertEquals(Seen.PERSON, CameraAlerts.seen("person"))
        assertNull(CameraAlerts.seen(""))
    }
}
