package com.amakann.ecmax10audio.capture

import android.content.Context
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.util.Log
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.ConnectedUsbAudioDevice
import com.amakann.ecmax10audio.device.NegotiatedFormat
import com.amakann.ecmax10audio.device.RecordingParams
import kotlin.math.pow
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
    private var openParams: RecordingParams? = null

    /** Linear gain from digital trim (≤ 1). Applied equally to all channels after capture. */
    @Volatile
    private var trimGain: Float = 1f

    private val _levels = MutableStateFlow(FloatArray(4) { -60f })
    val levels: StateFlow<FloatArray> = _levels.asStateFlow()

    private val _negotiated = MutableStateFlow<NegotiatedFormat?>(null)
    val negotiated: StateFlow<NegotiatedFormat?> = _negotiated.asStateFlow()

    val isOpen: Boolean get() = source != null

    var onPcmFrames: ((FloatArray, Int, Int) -> Unit)? = null

    fun setInputTrimDb(db: Float) {
        val clamped = db.coerceIn(-36f, 0f)
        trimGain = if (clamped >= -0.05f) {
            1f
        } else {
            10.0.pow(clamped / 20.0).toFloat()
        }
    }

    fun open(
        params: RecordingParams,
        usbDevice: ConnectedUsbAudioDevice?,
        scope: CoroutineScope,
    ): NegotiatedFormat {
        // Reuse existing stream if same mode already open (monitor → record)
        if (source != null && openParams?.channelMode == params.channelMode && _negotiated.value != null) {
            return _negotiated.value!!
        }
        close()

        val live: CaptureSource = when (params.channelMode) {
            ChannelMode.AMBISONIC -> {
                val device = usbDevice?.device
                    ?: throw CaptureException.OpenFailed("Connect ECM-AX10 for Ambisonic")
                UsbUac2Capture(usbManager, device)
            }
            else -> AudioRecordCapture(audioManager)
        }

        val fmt = live.open(params)
        if (params.channelMode == ChannelMode.AMBISONIC && fmt.channelCount < 4) {
            live.close()
            throw CaptureException.OpenFailed(
                "Ambisonic path opened ${fmt.channelCount}ch — need 4ch AmbiX.",
            )
        }

        source = live
        openParams = params
        setInputTrimDb(params.inputTrimDb)
        meter = MeterAnalyzer(fmt.channelCount)
        _negotiated.value = fmt
        startPump(scope, fmt.channelCount)
        Log.i(TAG, "Capture open via ${live.name}: $fmt")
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
                if (frames <= 0) {
                    kotlinx.coroutines.delay(2)
                    continue
                }
                val samples = frames * channelCount
                val g = trimGain
                if (g < 0.999f) {
                    for (i in 0 until samples) {
                        buf[i] *= g
                    }
                }
                m?.processInterleavedFloat(buf, frames)
                m?.peakDb()?.let { peaks ->
                    val out = FloatArray(4) { -60f }
                    for (i in peaks.indices) out[i] = peaks[i]
                    _levels.value = out
                }
                onPcmFrames?.invoke(buf.copyOf(samples), frames, channelCount)
            }
        }
    }

    fun close() {
        captureJob?.cancel()
        captureJob = null
        onPcmFrames = null
        runCatching { source?.close() }
        source = null
        openParams = null
        meter = null
        _levels.value = FloatArray(4) { -60f }
        _negotiated.value = null
    }

    companion object {
        private const val TAG = "CaptureEngine"
    }
}
