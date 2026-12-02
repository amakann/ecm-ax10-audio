package com.amakann.ecmax10audio.capture

import android.content.Context
import android.hardware.usb.UsbManager
import android.media.AudioManager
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
     * Ambisonic uses UsbUac2 (throws Unsupported until iso lands).
     * Other modes use AudioRecord (working end-to-end).
     */
    fun open(
        params: RecordingParams,
        usbDevice: ConnectedUsbAudioDevice?,
        scope: CoroutineScope,
    ): NegotiatedFormat {
        close()

        val live: CaptureSource = when (params.channelMode) {
            ChannelMode.AMBISONIC -> {
                val device = usbDevice?.device
                    ?: throw CaptureException.OpenFailed("No USB device for Ambisonic capture")
                UsbUac2Capture(usbManager, device)
            }
            else -> {
                AudioRecordCapture.findUsbAudioInputs(
                    audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS),
                )
                AudioRecordCapture()
            }
        }

        val fmt = live.open(params)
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
}
