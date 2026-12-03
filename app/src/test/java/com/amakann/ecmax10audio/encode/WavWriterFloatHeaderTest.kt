package com.amakann.ecmax10audio.encode

import com.amakann.ecmax10audio.device.BitDepthOption
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Confirms Ambisonic DEFAULT/BIT_32 WAV is WAVE_FORMAT_EXTENSIBLE IEEE float32,
 * not integer PCM mislabeled as float.
 */
class WavWriterFloatHeaderTest {

    @Test
    fun ambisonicDefaultWritesIeeeFloatExtensible() {
        val file = File.createTempFile("ambix-float", ".wav")
        try {
            val writer = WavWriter(
                file = file,
                sampleRateHz = 48_000,
                channelCount = 4,
                bitDepth = BitDepthOption.BIT_32,
                ambisonic = true,
            )
            val frame = FloatArray(4) { 0.25f }
            writer.writeFrames(frame, 1)
            writer.finish()

            val bytes = file.readBytes()
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            assertEquals("RIFF", String(bytes, 0, 4))
            assertEquals("WAVE", String(bytes, 8, 4))
            assertEquals("fmt ", String(bytes, 12, 4))
            assertEquals(40, bb.getInt(16)) // extensible fmt chunk
            assertEquals(0xFFFE.toShort(), bb.getShort(20)) // WAVE_FORMAT_EXTENSIBLE
            assertEquals(4.toShort(), bb.getShort(22))
            assertEquals(48_000, bb.getInt(24))
            assertEquals(32.toShort(), bb.getShort(34)) // bits per sample
            assertEquals(22.toShort(), bb.getShort(36)) // cbSize
            assertEquals(32.toShort(), bb.getShort(38)) // valid bits

            // KSDATAFORMAT_SUBTYPE_IEEE_FLOAT
            val expectedGuid = byteArrayOf(
                0x03, 0x00, 0x00, 0x00,
                0x00, 0x00,
                0x10, 0x00,
                0x80.toByte(), 0x00, 0x00, 0xaa.toByte(), 0x00, 0x38, 0x9b.toByte(), 0x71,
            )
            val guid = bytes.copyOfRange(44, 60)
            assertArrayEquals(expectedGuid, guid)

            assertEquals("data", String(bytes, 60, 4))
            assertEquals(16, bb.getInt(64)) // 1 frame × 4 ch × 4 bytes

            // Sample payload is IEEE float 0.25f LE
            assertEquals(0.25f, bb.getFloat(68), 0f)
        } finally {
            file.delete()
        }
    }
}
