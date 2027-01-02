package com.nuvio.tv.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateNetworkTest {
    @Test
    fun theNewestVersionIsReadFromThePagesAddress() {
        assertEquals("v1.3.46", UpdateNetwork.tagOf("https://github.com/Trace-Tec/TRACEGION/releases/tag/v1.3.46"))
        assertNull(UpdateNetwork.tagOf("https://github.com/Trace-Tec/TRACEGION/releases"))
        assertNull(UpdateNetwork.tagOf("https://github.com/login?return_to=x"))
        assertNull(UpdateNetwork.tagOf(null))
    }
}
