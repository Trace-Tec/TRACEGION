package com.nuvio.tv.cameras

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.cameras.ReolinkFinder.Answer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReolinkFinderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** The home: which password each camera takes, and its name. 10.0.0.9 listens but is no Reolink. */
    private val home = mapOf(
        "10.0.0.2" to ("one" to "Porch"), "10.0.0.3" to ("two" to "Camera1"), "10.0.0.4" to ("one" to "Camera1"),
        "10.0.0.5" to ("other" to "Shed"), "10.0.0.6" to ("two" to "")
    )

    private fun find(vararg passwords: String, tried: MutableList<String> = mutableListOf()) = runBlocking {
        ReolinkFinder.find((1..20).map { "10.0.0.$it" }, "admin", passwords.toList(), { it in home || it == "10.0.0.9" }) { login ->
            synchronized(tried) { tried += "${login.host} ${login.password}" }
            home[login.host]?.let { (password, name) -> if (login.password == password) Answer.Yes(name) else Answer.WrongLogin } ?: Answer.None
        }
    }

    @Test
    fun addsEveryCameraThatTakesEitherPassword() {
        val found = find("one", "two")
        assertEquals(listOf("Porch", "Camera1 (3)", "Camera1 (4)", "10.0.0.6"), found.cameras.map { it.name })
        assertEquals(listOf("one", "two", "one", "two"), found.cameras.map { it.reolink?.password })
        assertEquals(listOf("10.0.0.5"), found.refused)
    }

    @Test
    fun triesTheSecondPasswordOnlyWhereTheFirstIsWrong() {
        val tried = mutableListOf<String>()
        find("one", "two", tried = tried)
        assertFalse("10.0.0.2 two" in tried)
        assertTrue("10.0.0.3 two" in tried)
        assertFalse("10.0.0.9 two" in tried)
    }

    @Test
    fun tellsWhatItFound() {
        val words = find("one", "two").words(context)
        assertTrue(words, "Porch" in words && "10.0.0.5" in words)
        assertTrue("No Reolink" in ReolinkFinder.Found(emptyList(), emptyList()).words(context))
    }

    @Test
    fun readsWhatTheHelperSays() {
        assertEquals("Front Door", (ReolinkFinder.read("NAME Front Door") as Answer.Yes).name)
        assertEquals("", (ReolinkFinder.read("NAME ") as Answer.Yes).name)
        assertEquals(Answer.WrongLogin, ReolinkFinder.read("LOGIN"))
        for (other in listOf("ACCOUNT", "LOCKED 403")) assertEquals(Answer.WrongLogin, ReolinkFinder.read(other))
        assertEquals(Answer.None, ReolinkFinder.read("UNREACHABLE"))
    }
}
