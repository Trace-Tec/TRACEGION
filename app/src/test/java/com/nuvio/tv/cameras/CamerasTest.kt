package com.nuvio.tv.cameras

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.livetv.sync.DeviceSecret
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CamerasTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val saved get() = context.getSharedPreferences("launcher_cameras", Context.MODE_PRIVATE)
    private val realSecret = Cameras.secret

    /** Android's key store isn't there in a unit test. */
    private object Backwards : DeviceSecret {
        override fun lock(text: String) = text.reversed()
        override fun unlock(locked: String) = locked.reversed()
    }

    @After fun putBack() { Cameras.secret = realSecret }

    @Test
    fun keepsAReolinksLoginInItsLink() {
        val camera = reolinkFrom(" Porch ", " 192.168.1.20 ", "admin", "p@s:s/ w%")
        assertEquals("Porch", camera?.name)
        assertEquals(listOf("192.168.1.20", "admin", "p@s:s/ w%"), camera?.reolink?.run { listOf(host, user, password) })
        assertNull(Camera("Door", "rtsp://a:b@10.0.0.5/live").reolink)
    }

    @Test
    fun sendsAReolinksLoginOnlyIntoTheHomeNetwork() {
        for (address in listOf("8.8.8.8", "172.32.0.1", "192.168.1", "192.168.1.256", "192.168.1.020", "camera.example.com", "10.0.0.5:80", "")) {
            assertNull(address, reolinkFrom("", address, "admin", "x"))
        }
    }

    @Test
    fun locksWhatVersionsBeforeSavedOpen() {
        Cameras.secret = Backwards
        saved.edit().clear().putString("cameras", """[{"name":"Door","link":"rtsp://a:secret@10.0.0.5/live"}]""").putString("ha_token", "token").putString("ha_address", "http://ha").apply()
        Cameras.load(context)
        assertEquals(listOf(Camera("Door", "rtsp://a:secret@10.0.0.5/live")), Cameras.saved.value)
        assertEquals("token", Cameras.homeAssistant(context)?.token)
        assertFalse(saved.contains("cameras") || saved.contains("ha_token") || saved.all.values.any { "secret" in it.toString() })
    }

    @Test
    fun givesAReolinkAddedAgainItsNewLogin() {
        Cameras.secret = Backwards
        saved.edit().clear().apply()
        Cameras.load(context)
        for (password in listOf("old", "new")) Cameras.add(context, listOfNotNull(reolinkFrom("Porch", "10.0.0.7", "admin", password)))
        assertEquals(listOf("new"), Cameras.saved.value.map { it.reolink?.password })
    }

    @Test
    fun findsTheDecodersSetupInAKeyFrame() {
        val frame = byteArrayOf(0, 0, 0, 1, 0x67, 1, 2, 0, 0, 0, 1, 0x68, 3, 0, 0, 1, 0x65, 9, 0, 0, 1, 0x67, 7)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1, 0x67, 1, 2), ReolinkPlayer.headers(frame, false, 7))
        assertArrayEquals(byteArrayOf(0, 0, 0, 1, 0x68, 3), ReolinkPlayer.headers(frame, false, 8))
    }

    @Test
    fun takesOnlyStreamLinks() {
        assertEquals(Camera("Door", "rtsp://a:b@10.0.0.5/live"), cameraFrom(" Door ", " rtsp://a:b@10.0.0.5/live "))
        assertEquals("10.0.0.5", cameraFrom("", "rtsp://a:b@10.0.0.5/live")?.name)
        assertNull(cameraFrom("Door", "10.0.0.5"))
        assertNull(cameraFrom("Door", "file:///data/x"))
    }

    @Test
    fun picksTheSmallStreamWhereTheLinkShowsIt() {
        assertEquals("rtsp://h/cam/realmonitor?channel=1&subtype=1", lightLink("rtsp://h/cam/realmonitor?channel=1&subtype=0"))
        assertEquals("rtsp://h/Streaming/Channels/102", lightLink("rtsp://h/Streaming/Channels/101"))
        assertEquals("rtsp://h/live", lightLink("rtsp://h/live"))
    }

    @Test
    fun readsHomeAssistantsCameras() {
        val states = """[{"entity_id":"light.x","attributes":{}},{"entity_id":"camera.yard","attributes":{"friendly_name":"Yard"}},{"entity_id":"camera.b","attributes":{}}]"""
        assertEquals(listOf(Camera("camera.b", "ha://camera.b"), Camera("Yard", "ha://camera.yard")), HomeAssistantCameras.readStates(states))
        assertEquals("http://homeassistant.local:8123", HomeAssistantCameras.address(" homeassistant.local:8123/ "))
        assertNull(HomeAssistantCameras.address("  "))
    }

    @Test
    fun readsWhatACameraAnswers() {
        val found = OnvifCameras.readAnswer(
            "10.0.0.5",
            "<d:Scopes>onvif://www.onvif.org/type/video onvif://www.onvif.org/name/Front%20Door</d:Scopes><d:XAddrs>http://10.0.0.5/onvif/device_service</d:XAddrs>"
        )
        assertEquals("Front Door", found?.name)
        assertEquals("http://10.0.0.5/onvif/device_service", found?.service)
        assertNull(OnvifCameras.readAnswer("10.0.0.5", "<x/>"))
    }

    @Test
    fun playsTheBiggestStreamOfEveryInput() {
        fun profile(token: String, source: String, width: Int) = """<trt:Profiles token="$token" fixed="true"><tt:VideoSourceConfiguration token="v"><tt:SourceToken>$source</tt:SourceToken></tt:VideoSourceConfiguration><tt:VideoEncoderConfiguration token="e"><tt:Resolution><tt:Width>$width</tt:Width><tt:Height>100</tt:Height></tt:Resolution></tt:VideoEncoderConfiguration></trt:Profiles>"""
        assertEquals(listOf("main", "other"), OnvifCameras.mainStreams(profile("small", "1", 640) + profile("main", "1", 2560) + profile("other", "2", 640)))
    }

    @Test
    fun putsTheLoginInTheLink() {
        assertEquals("rtsp://admin:p%40ss%20w@10.0.0.5/live", OnvifCameras.withLogin("rtsp://10.0.0.5/live", "admin", "p@ss w"))
        assertEquals("rtsp://10.0.0.5/live", OnvifCameras.withLogin("rtsp://10.0.0.5/live", "", ""))
    }
}
