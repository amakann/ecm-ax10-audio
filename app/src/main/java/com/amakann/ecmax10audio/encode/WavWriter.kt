package com.amakann.ecmax10audio.encode

import com.amakann.ecmax10audio.device.BitDepthOption
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * PCM / IEEE-float WAV writer with optional Ambisonic (WAVEFORMATEXTENSIBLE) hints.
 */
class WavWriter(
    private val file: File,
    private val sampleRateHz: Int,
    private val channelCount: Int,
    private val bitDepth: BitDepthOption,
    private val ambisonic: Boolean,
) : AudioEncoder {

    private val raf = RandomAccessFile(file, "rw")
    private var dataBytes: Long = 0
    private val useFloat: Boolean =
        bitDepth == BitDepthOption.DEFAULT || bitDepth == BitDepthOption.BIT_32
    private val bitsPerSample: Int = when {
        useFloat -> 32
        bitDepth == BitDepthOption.BIT_24 -> 24
        else -> 16
    }
    private val blockAlign: Int = channelCount * (bitsPerSample / 8)
    private val extensible: Boolean = ambisonic || bitsPerSample == 24 || useFloat

    init {
        raf.setLength(0)
        writeHeaderPlaceholder()
    }

    override fun writeFrames(floatInterleaved: FloatArray, frameCount: Int) {
        val samples = frameCount * channelCount
        when {
            useFloat -> {
                val buf = ByteBuffer.allocate(samples * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until samples) {
                    buf.putFloat(floatInterleaved[i].coerceIn(-1f, 1f))
                }
                raf.write(buf.array())
                dataBytes += samples * 4L
            }
            bitsPerSample == 24 -> {
                val bytes = ByteArray(samples * 3)
                var o = 0
                for (i in 0 until samples) {
                    val v = (floatInterleaved[i].coerceIn(-1f, 1f) * 8388607f).toInt()
                    bytes[o++] = (v and 0xFF).toByte()
                    bytes[o++] = ((v shr 8) and 0xFF).toByte()
                    bytes[o++] = ((v shr 16) and 0xFF).toByte()
                }
                raf.write(bytes)
                dataBytes += bytes.size.toLong()
            }
            else -> {
                val buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until samples) {
                    val v = (floatInterleaved[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    buf.putShort(v)
                }
                raf.write(buf.array())
                dataBytes += samples * 2L
            }
        }
    }

    override fun finish(): File {
        patchHeader()
        raf.close()
        return file
    }

    override fun cancel() {
        runCatching { raf.close() }
        file.delete()
    }

    private fun writeHeaderPlaceholder() {
        // Fixed-size header; sizes patched in finish().
        val headerSize = if (extensible) 68 else 44
        raf.write(ByteArray(headerSize))
    }

    private fun patchHeader() {
        val bb = ByteBuffer.allocate(if (extensible) 68 else 44).order(ByteOrder.LITTLE_ENDIAN)
        val fmtChunkSize = if (extensible) 40 else 16
        val audioFormat = when {
            extensible -> 0xFFFE // WAVE_FORMAT_EXTENSIBLE
            useFloat -> 3
            else -> 1
        }
        val byteRate = sampleRateHz * blockAlign
        val riffSize = (bb.capacity() - 8) + dataBytes

        bb.put("RIFF".toByteArray())
        bb.putInt(riffSize.toInt())
        bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray())
        bb.putInt(fmtChunkSize)
        bb.putShort(audioFormat.toShort())
        bb.putShort(channelCount.toShort())
        bb.putInt(sampleRateHz)
        bb.putInt(byteRate)
        bb.putShort(blockAlign.toShort())
        bb.putShort(bitsPerSample.toShort())

        if (extensible) {
            bb.putShort(22) // cbSize
            bb.putShort(bitsPerSample.toShort()) // valid bits
            // Channel mask: Ambisonic FOA often uses 0; stereo SPEAKER_FRONT_LEFT|RIGHT
            val mask = when {
                ambisonic -> 0
                channelCount == 1 -> 0x4
                else -> 0x3
            }
            bb.putInt(mask)
            // SubFormat GUID
            if (useFloat) {
                // KSDATAFORMAT_SUBTYPE_IEEE_FLOAT
                bb.put(hexGuid("00000003-0000-0010-8000-00aa00389b71"))
            } else {
                // KSDATAFORMAT_SUBTYPE_PCM
                bb.put(hexGuid("00000001-0000-0010-8000-00aa00389b71"))
            }
        }

        bb.put("data".toByteArray())
        bb.putInt(dataBytes.toInt())

        raf.seek(0)
        raf.write(bb.array())

        // Optional Ambisonic cue in a simple 'axml' / iXML-ish comment chunk is phase-2;
        // WAVEFORMATEXTENSIBLE + 4ch is enough for many Ambix tools to map manually.
    }

    private fun hexGuid(dashed: String): ByteArray {
        val hex = dashed.replace("-", "")
        val out = ByteArray(16)
        // GUID byte order: Data1 (LE4), Data2 (LE2), Data3 (LE2), Data4 (BE8)
        fun b(i: Int) = hex.substring(i, i + 2).toInt(16).toByte()
        out[0] = b(6); out[1] = b(4); out[2] = b(2); out[3] = b(0)
        out[4] = b(10); out[5] = b(8)
        out[6] = b(14); out[7] = b(12)
        for (i in 0 until 8) out[8 + i] = b(16 + i * 2)
        return out
    }
}
