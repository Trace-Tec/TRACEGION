package com.nuvio.tv.cameras

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraVoiceTest {
    private fun wav(channels: Int, samples: ShortArray, said: Int = samples.size * 2, bits: Int = 16, extra: Boolean = false): ByteArray {
        val file = ByteBuffer.allocate(44 + samples.size * 2 + if (extra) 12 else 0).order(ByteOrder.LITTLE_ENDIAN)
        file.put("RIFF".toByteArray()).putInt(0).put("WAVE".toByteArray())
        file.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(24_000).putInt(0).putShort(0).putShort(bits.toShort())
        if (extra) file.put("LIST".toByteArray()).putInt(3).put(ByteArray(4)) // an odd length has a byte after it
        file.put("data".toByteArray()).putInt(said)
        samples.forEach { file.putShort(it) }
        return file.array()
    }

    private fun bytes(vararg samples: Short) = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putShort(it) } }.array()

    @Test
    fun readsTheSamplesAndHowFastTheyGo() {
        val sound = spokenSound(wav(1, shortArrayOf(1, -2, 300)))!!
        assertEquals(24_000, sound.rate)
        assertArrayEquals(bytes(1, -2, 300), sound.samples)
    }

    @Test
    fun goesByTheFileWhenItsLengthIsWrongInTheHead() {
        for (said in listOf(0, -1, 9_999)) assertArrayEquals(bytes(5, 6), spokenSound(wav(1, shortArrayOf(5, 6), said))!!.samples)
    }

    @Test
    fun takesOneSideOfTwoAndStepsOverOtherParts() {
        assertArrayEquals(bytes(1, 3), spokenSound(wav(2, shortArrayOf(1, 2, 3, 4), extra = true))!!.samples)
    }

    @Test
    fun refusesWhatIsNotPlainSound() {
        assertNull(spokenSound(ByteArray(0)))
        assertNull(spokenSound(ByteArray(60)))
        assertNull(spokenSound(wav(1, shortArrayOf(1), bits = 8)))
        assertNull(spokenSound(wav(1, shortArrayOf())))
    }
}
