package com.amakann.ecmax10audio.capture

import android.content.Context
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.util.Log
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.ConnectedUsbAudioDevice
import com.amakann.ecmax10audio.device.NegotiatedFormat
import com.amakann.ecmax10audio.device.RecordingParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class CaptureEngine(private val context: Context) {

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var source: CaptureSource? = null
    private var meter: MeterAnalyzer? = null
    private var captureJob: Job? = null

    private val _levels = MutableStateFlow(FloatArray(4) { -60f })
    val levels: StateFlow<FloatArray> = _levels.asStateFlow()

    private val _negotiated = MutableStateFlow<NegotiatedFormat?>(null)
    val negotiated: StateFlow<NegotiatedFormat?> = _negotiated.asStateFlow()

    /** Called on the capture thread with interleaved float PCM. */
    var onPcmFrames: ((FloatArray, Int, Int) -> Unit)? = null

    /**
     * Opens capture for the selected mode.
     * All modes (including Ambisonic 4ch) use AudioRecord + USB preferred device first.
     * Exclusive UAC2 isochronous remains available for probe / future fallback.
     */
    fun open(
        params: RecordingParams,
        usbDevice: ConnectedUsbAudioDevice?,
        scope: CoroutineScope,
    ): NegotiatedFormat {
        close()

        if (params.channelMode == ChannelMode.AMBISONIC && usbDevice == null) {
            throw CaptureException.OpenFailed("Connect ECM-AX10 over USB for Ambisonic capture")
        }

        val live = AudioRecordCapture(audioManager)
        val fmt = try {
            live.open(params)
        } catch (halError: CaptureException) {
            if (params.channelMode == ChannelMode.AMBISONIC && usbDevice != null) {
                // Probe exclusive path for diagnostics, then rethrow HAL error with context.
                runCatching {
                    val hints = UsbUac2Capture(usbManager, usbDevice.device).probeDescriptors()
                    Log.w(TAG, "HAL Ambisonic failed; UAC2 has ${hints.size} IN endpoint(s). Iso stub still pending.")
                }
            }
            throw halError
        }

        if (params.channelMode == ChannelMode.AMBISONIC && fmt.channelCount < 4) {
            live.close()
            throw CaptureException.OpenFailed(
                "Ambisonic opened with ${fmt.channelCount}ch — need 4ch AmbiX. " +
                    "Set the mic switch to SPATIAL and retry.",
            )
        }

        source = live
        meter = MeterAnalyzer(fmt.channelCount)
        _negotiated.value = fmt
        startPump(scope, fmt.channelCount)
        return fmt
    }

    fun probeUac2(usbDevice: ConnectedUsbAudioDevice): List<UsbUac2Capture.UacAltSettingHint> =
        UsbUac2Capture(usbManager, usbDevice.device).probeDescriptors()

    private fun startPump(scope: CoroutineScope, channelCount: Int) {
        captureJob = scope.launch(Dispatchers.IO) {
            val buf = FloatArray(channelCount * 1024)
            val src = source ?: return@launch
            val m = meter
            while (isActive) {
                val frames = src.read(buf)
                if (frames <= 0) continue
                m?.processInterleavedFloat(buf, frames)
                m?.peakDb()?.let { peaks ->
                    val out = FloatArray(4) { -60f }
                    for (i in peaks.indices) out[i] = peaks[i]
                    _levels.value = out
                }
                onPcmFrames?.invoke(buf.copyOf(frames * channelCount), frames, channelCount)
            }
        }
    }

    fun close() {
        captureJob?.cancel()
        captureJob = null
        onPcmFrames = null
        runCatching { source?.close() }
        source = null
        meter = null
        _levels.value = FloatArray(4) { -60f }
        _negotiated.value = null
    }

    companion object {
        private const val TAG = "CaptureEngine"
    }
}
