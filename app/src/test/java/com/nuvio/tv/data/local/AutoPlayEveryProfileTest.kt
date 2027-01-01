package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AutoPlayEveryProfileTest {
    private val mode = stringPreferencesKey("stream_auto_play_mode")

    @Test
    fun aNewProfileAndOneOnManualPlayByThemselves() {
        for (before in listOf(mutablePreferencesOf(), mutablePreferencesOf(mode to "MANUAL"))) {
            turnOnAutoPlayOnce(before)
            assertEquals("QUALITY_RANK", before[mode])
        }
    }

    @Test
    fun anotherWayOfPlayingByItselfStays() {
        for (own in listOf("FIRST_STREAM", "REGEX_MATCH")) {
            val prefs = mutablePreferencesOf(mode to own)
            turnOnAutoPlayOnce(prefs)
            assertEquals(own, prefs[mode])
        }
    }

    @Test
    fun manualChosenAfterwardsStays() {
        val prefs = mutablePreferencesOf()
        turnOnAutoPlayOnce(prefs)
        prefs[mode] = "MANUAL"
        turnOnAutoPlayOnce(prefs)
        assertEquals("MANUAL", prefs[mode])
    }

    @Test
    fun theMarkTravelsWithTheSettings() = assertFalse(
        com.nuvio.tv.core.sync.shouldExcludePreferenceFromProfileSettingsSync("player_settings", "migration_auto_play_every_profile_done")
    )
}
