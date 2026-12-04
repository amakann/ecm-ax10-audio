package com.amakann.ecmax10audio.capture

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import com.amakann.ecmax10audio.device.BitDepthOption
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.EcmAx10Profile
import com.amakann.ecmax10audio.device.NegotiatedFormat
import com.amakann.ecmax10audio.device.RecordingParams

/**
 * HAL / AudioRecord path for mono / stereo / binaural / Ambisonic (4ch index mask).
 *
 * Ambisonic: tries channel-index mask `0xF` so OEMs that expose 4ch USB PCM can record
 * AmbiX without exclusive UAC2. If the HAL only offers 2ch, open fails with a clear error.
 */
class AudioRecordCapture(
    private val audioManager: AudioManager? = null,
) : CaptureSource {

    override val name: String = "AudioRecord"

    private var recorder: AudioRecord? = null
    private var channelCount: Int = 2
    private var shortBuffer: ShortArray? = null
    private var floatBuffer: FloatArray? = null
    private var useFloat: Boolean = false

    override fun open(params: RecordingParams): NegotiatedFormat {
        val sampleRate = EcmAx10Profile.resolveSampleRateHz(params.sampleRate)
        channelCount = when (params.channelMode) {
            ChannelMode.MONO -> 1
            ChannelMode.AMBISONIC -> 4
            else -> 2
        }

        val encodingsToTry = encodingsFor(params.bitDepth)
        var lastError: Exception? = null
        val usbInputs = audioManager?.let {
            findUsbAudioInputs(it.getDevices(AudioManager.GET_DEVICES_INPUTS))
        }.orEmpty()

        for (encoding in encodingsToTry) {
            try {
                val ar = buildRecorder(sampleRate, channelCount, encoding, params.channelMode)
                    ?: continue
                preferUsbDevice(ar, usbInputs)
                ar.startRecording()
                if (ar.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    ar.release()
                    continue
                }
                recorder = ar
                useFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT
                val bytesPerSample = if (useFloat) 4 else 2
                val capacity = (ar.bufferSizeInFrames.takeIf { it > 0 } ?: 2048) * channelCount
                if (useFloat) {
                    floatBuffer = FloatArray(capacity)
                } else {
                    shortBuffer = ShortArray(capacity)
                }
                Log.i(
                    TAG,
                    "Opened ${params.channelMode} @ ${sampleRate}Hz " +
                        "${channelCount}ch ${encodingLabel(encoding)} " +
                        "routed=${ar.routedDevice?.productName}",
                )
                return NegotiatedFormat(
                    sampleRateHz = sampleRate,
                    channelCount = channelCount,
                    encodingLabel = encodingLabel(encoding) +
                        if (params.channelMode == ChannelMode.AMBISONIC) " · AmbiX try" else "",
                    pcmEncoding = encoding,
                )
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Open attempt failed: ${e.message}")
            }
        }

        val hint = if (params.channelMode == ChannelMode.AMBISONIC) {
            " Ambisonic needs 4ch from the USB HAL (SPATIAL switch). " +
                "If this keeps failing, exclusive UAC2 capture is required next."
        } else {
            ""
        }
        throw CaptureException.OpenFailed(
            "Failed to open AudioRecord for ${params.channelMode.label}.$hint",
            lastError,
        )
    }

    private fun buildRecorder(
        sampleRate: Int,
        channels: Int,
        encoding: Int,
        mode: ChannelMode,
    ): AudioRecord? {
        val formatBuilder = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(encoding)

        if (channels >= 4 || mode == ChannelMode.AMBISONIC) {
            // Channel index mask: bits 0..3 → W Y Z X (device order as presented by HAL)
            formatBuilder.setChannelIndexMask((1 shl channels) - 1)
        } else {
            val mask = if (channels == 1) {
                AudioFormat.CHANNEL_IN_MONO
            } else {
                AudioFormat.CHANNEL_IN_STEREO
            }
            formatBuilder.setChannelMask(mask)
        }

        val audioFormat = formatBuilder.build()
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            AudioFormat.ENCODING_PCM_16BIT -> 2
            else -> if (Build.VERSION.SDK_INT >= 31 &&
                encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED
            ) {
                3
            } else {
                2
            }
        }

        val maskForMin = when (channels) {
            1 -> AudioFormat.CHANNEL_IN_MONO
            2 -> AudioFormat.CHANNEL_IN_STEREO
            else -> AudioFormat.CHANNEL_IN_STEREO // size estimate only
        }
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, maskForMin, encoding)
        val estimated = if (minBuf > 0) {
            // Scale stereo min-buffer up for 4ch
            (minBuf / 2) * channels * 4
        } else {
            sampleRate / 10 * channels * bytesPerSample * 4
        }
        val bufferSize = maxOf(estimated, channels * bytesPerSample * 2048)

        return try {
            val ar = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.DEFAULT)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferSize)
                .build()
            if (ar.state != AudioRecord.STATE_INITIALIZED) {
                ar.release()
                null
            } else {
                ar
            }
        } catch (e: Exception) {
            Log.w(TAG, "Builder failed channels=$channels enc=$encoding: ${e.message}")
            null
        }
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

    private fun preferUsbDevice(ar: AudioRecord, usbInputs: List<AudioDeviceInfo>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val preferred = usbInputs.firstOrNull { info ->
            info.productName?.contains("AX10", ignoreCase = true) == true ||
                info.productName?.contains("ECM", ignoreCase = true) == true
        } ?: usbInputs.firstOrNull()
        if (preferred != null) {
            val ok = ar.setPreferredDevice(preferred)
            Log.i(TAG, "setPreferredDevice(${preferred.productName}) → $ok")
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
        private const val TAG = "AudioRecordCapture"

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
