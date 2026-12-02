package com.amakann.ecmax10audio.capture

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import com.amakann.ecmax10audio.device.BitDepthOption
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.EcmAx10Profile
import com.amakann.ecmax10audio.device.NegotiatedFormat
import com.amakann.ecmax10audio.device.RecordingParams

/**
 * HAL / AudioRecord path for mono/stereo/binaural when Android enumerates the USB mic.
 * Ambisonic 4ch is generally unavailable here on stock USB audio — use [UsbUac2Capture].
 */
class AudioRecordCapture(
    private val preferredUsbAddress: Int? = null,
) : CaptureSource {

    override val name: String = "AudioRecord"

    private var recorder: AudioRecord? = null
    private var channelCount: Int = 2
    private var shortBuffer: ShortArray? = null
    private var floatBuffer: FloatArray? = null
    private var useFloat: Boolean = false

    override fun open(params: RecordingParams): NegotiatedFormat {
        if (params.channelMode == ChannelMode.AMBISONIC) {
            throw CaptureException.Unsupported(
                "AudioRecord path cannot guarantee 4ch AmbiX; use UsbUac2Capture.",
            )
        }

        val sampleRate = EcmAx10Profile.resolveSampleRateHz(params.sampleRate)
        channelCount = when (params.channelMode) {
            ChannelMode.MONO -> 1
            else -> 2
        }

        val channelMask = if (channelCount == 1) {
            AudioFormat.CHANNEL_IN_MONO
        } else {
            AudioFormat.CHANNEL_IN_STEREO
        }

        val encodingsToTry = encodingsFor(params.bitDepth)
        var lastError: Exception? = null

        for (encoding in encodingsToTry) {
            try {
                val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelMask, encoding)
                if (minBuf <= 0) continue
                val bufferSize = minBuf * 4
                val ar = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.DEFAULT)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(encoding)
                            .setChannelMask(channelMask)
                            .build(),
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .build()

                if (ar.state != AudioRecord.STATE_INITIALIZED) {
                    ar.release()
                    continue
                }

                preferUsbDevice(ar)
                ar.startRecording()
                recorder = ar
                useFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT
                if (useFloat) {
                    floatBuffer = FloatArray(bufferSize / 4)
                } else {
                    shortBuffer = ShortArray(bufferSize / 2)
                }

                return NegotiatedFormat(
                    sampleRateHz = sampleRate,
                    channelCount = channelCount,
                    encodingLabel = encodingLabel(encoding),
                    pcmEncoding = encoding,
                )
            } catch (e: Exception) {
                lastError = e
            }
        }

        throw CaptureException.OpenFailed(
            "Failed to open AudioRecord for ${params.channelMode.label}",
            lastError,
        )
    }

    override fun read(floatInterleaved: FloatArray): Int {
        val ar = recorder ?: return 0
        val framesWanted = floatInterleaved.size / channelCount
        return if (useFloat) {
            val buf = floatBuffer ?: return 0
            val toRead = minOf(buf.size, framesWanted * channelCount)
            val read = ar.read(buf, 0, toRead, AudioRecord.READ_BLOCKING)
            if (read <= 0) return 0
            System.arraycopy(buf, 0, floatInterleaved, 0, read)
            read / channelCount
        } else {
            val buf = shortBuffer ?: return 0
            val toRead = minOf(buf.size, framesWanted * channelCount)
            val read = ar.read(buf, 0, toRead)
            if (read <= 0) return 0
            for (i in 0 until read) {
                floatInterleaved[i] = buf[i] / 32768f
            }
            read / channelCount
        }
    }

    override fun close() {
        runCatching {
            recorder?.stop()
            recorder?.release()
        }
        recorder = null
        shortBuffer = null
        floatBuffer = null
    }

    private fun preferUsbDevice(ar: AudioRecord) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val devices = ar.getRoutedDevice()?.let { listOf(it) }
            ?: emptyList()
        // Best-effort: prefer USB device matching address if known.
        val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // AudioManager lookup happens via setPreferredDevice when available.
            null
        } else null
        @Suppress("UNUSED_VARIABLE")
        val unused = devices to all

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && preferredUsbAddress != null) {
            // No-op placeholder: callers can extend with AudioManager.getDevices.
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // Prefer any USB audio input if the API exposes it on the record instance later.
            ar.preferredDevice?.let { /* already set */ }
        }
    }

    private fun encodingsFor(bitDepth: BitDepthOption): List<Int> {
        val float = AudioFormat.ENCODING_PCM_FLOAT
        val pcm16 = AudioFormat.ENCODING_PCM_16BIT
        return when (bitDepth) {
            BitDepthOption.DEFAULT, BitDepthOption.BIT_32 -> listOf(float, pcm16)
            BitDepthOption.BIT_24 -> {
                if (Build.VERSION.SDK_INT >= 31) {
                    listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED, float, pcm16)
                } else {
                    listOf(float, pcm16)
                }
            }
            BitDepthOption.BIT_16 -> listOf(pcm16, float)
        }
    }

    private fun encodingLabel(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
        AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
        else -> if (Build.VERSION.SDK_INT >= 31 && encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
            "PCM 24-bit packed"
        } else {
            "PCM($encoding)"
        }
    }

    companion object {
        fun findUsbAudioInputs(audioDevices: Array<AudioDeviceInfo>): List<AudioDeviceInfo> =
            audioDevices.filter {
                it.isSource && (
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
                    )
            }
    }
}
