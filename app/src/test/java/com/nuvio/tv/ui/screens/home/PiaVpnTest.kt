package com.nuvio.tv.ui.screens.home

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Home bar's PIA button sends PIA's own connect and disconnect requests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PiaVpnTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val pia = ComponentName("com.privateinternetaccess.android", "com.kape.vpn.MainActivity")

    private fun install() = shadowOf(app.packageManager).run {
        addActivityIfNotPresent(pia)
        addIntentFilterForActivity(pia, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
    }

    @Test fun `without PIA nothing opens`() {
        assertFalse(PiaVpn.installed(app))
        PiaVpn.switch(app, on = true)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `on asks PIA to connect and off to disconnect`() {
        install()
        assertTrue(PiaVpn.installed(app))
        listOf(true to "connection-screen", false to "connection-screen-disconnect").forEach { (on, action) ->
            PiaVpn.switch(app, on)
            val sent = shadowOf(app).nextStartedActivity
            assertEquals(action, sent.action)
            assertEquals(pia, sent.component)
        }
    }
}
