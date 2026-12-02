package com.amakann.ecmax10audio.session

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amakann.ecmax10audio.capture.CaptureEngine
import com.amakann.ecmax10audio.capture.CaptureException
import com.amakann.ecmax10audio.device.BitDepthOption
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.ConnectedUsbAudioDevice
import com.amakann.ecmax10audio.device.EcmAx10Profile
import com.amakann.ecmax10audio.device.FormatValidator
import com.amakann.ecmax10audio.device.OutputFormat
import com.amakann.ecmax10audio.device.RecordingParams
import com.amakann.ecmax10audio.device.SampleRateOption
import com.amakann.ecmax10audio.device.UsbDeviceMonitor
import com.amakann.ecmax10audio.encode.AudioEncoder
import com.amakann.ecmax10audio.encode.EncoderFactory
import com.amakann.ecmax10audio.service.RecordingForegroundService
import com.amakann.ecmax10audio.storage.RecordingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

enum class SessionPhase {
    Idle,
    Armed,
    Recording,
    Finalizing,
}

data class RecorderUiState(
    val phase: SessionPhase = SessionPhase.Idle,
    val params: RecordingParams = RecordingParams(),
    val usb: ConnectedUsbAudioDevice? = null,
    val levels: FloatArray = FloatArray(4) { -60f },
    val elapsedMs: Long = 0L,
    val statusMessage: String = "Ready",
    val lastSavedPath: String? = null,
    val validationMessage: String? = null,
    val canRecord: Boolean = false,
    val negotiatedLabel: String? = null,
    val aacSupported: Boolean = true,
    val opusSupported: Boolean = true,
    val hint: String? = null,
)

class RecordingSession(app: Application) : AndroidViewModel(app) {

    private val usbMonitor = UsbDeviceMonitor(app)
    private val capture = CaptureEngine(app)
    private val store = RecordingStore(app)

    private val _phase = MutableStateFlow(SessionPhase.Idle)
    private val _params = MutableStateFlow(RecordingParams())
    private val _elapsedMs = MutableStateFlow(0L)
    private val _status = MutableStateFlow("Ready")
    private val _lastSaved = MutableStateFlow<String?>(null)
    private val _negotiated = MutableStateFlow<String?>(null)
    private val encoderRef = AtomicReference<AudioEncoder?>(null)

    private var timerJob: Job? = null

    private val aacSupported = EncoderFactory.isAacAvailable()
    private val opusSupported = EncoderFactory.isOpusAvailable()

    private data class Core(
        val phase: SessionPhase,
        val params: RecordingParams,
        val usb: ConnectedUsbAudioDevice?,
        val levels: FloatArray,
    )

    private data class Meta(
        val elapsedMs: Long,
        val status: String,
        val lastSaved: String?,
        val negotiated: String?,
    )

    private val core = combine(
        _phase,
        _params,
        usbMonitor.device,
        capture.levels,
    ) { phase, params, usb, levels ->
        Core(phase, params, usb, levels)
    }

    private val meta = combine(
        _elapsedMs,
        _status,
        _lastSaved,
        _negotiated,
    ) { elapsed, status, last, negotiated ->
        Meta(elapsed, status, last, negotiated)
    }

    val uiState: StateFlow<RecorderUiState> = combine(core, meta) { c, m ->
        val validation = FormatValidator.validate(
            params = c.params,
            deviceConnected = c.usb != null,
            deviceRatesHz = c.usb?.supportedSampleRatesHz
                ?: EcmAx10Profile.supportedSampleRatesHz,
            aacSupported = aacSupported,
            opusSupported = opusSupported,
        )
        val canRecord = validation.valid &&
            c.phase != SessionPhase.Recording &&
            c.phase != SessionPhase.Finalizing

        val hint = when {
            c.usb == null -> "Plug in ECM-AX10 over USB-C / OTG"
            c.usb?.hasPermission == false -> "Tap Grant USB to allow access"
            c.params.channelMode == ChannelMode.AMBISONIC ->
                "SPATIAL switch · exclusive USB AmbiX (W Y Z X). Close Camera/SAV Tool."
            c.params.channelMode == ChannelMode.BINAURAL ->
                "Set mic switch to SPATIAL for binaural"
            c.params.channelMode == ChannelMode.STEREO ->
                "Set mic switch to STEREO"
            else -> null
        }

        RecorderUiState(
            phase = c.phase,
            params = c.params,
            usb = c.usb,
            levels = c.levels,
            elapsedMs = m.elapsedMs,
            statusMessage = m.status,
            lastSavedPath = m.lastSaved,
            validationMessage = validation.message,
            canRecord = canRecord,
            negotiatedLabel = m.negotiated,
            aacSupported = aacSupported,
            opusSupported = opusSupported,
            hint = hint,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RecorderUiState())

    init {
        usbMonitor.start()
    }

    fun requestUsbPermission() {
        val device = usbMonitor.device.value?.device ?: return
        usbMonitor.requestPermission(device)
    }

    fun setChannelMode(mode: ChannelMode) {
        _params.update { p ->
            val formats = FormatValidator.allowedFormats(mode)
            val format = if (p.format in formats) p.format else formats.first()
            p.copy(channelMode = mode, format = format)
        }
    }

    fun setBitDepth(depth: BitDepthOption) {
        _params.update { it.copy(bitDepth = depth) }
    }

    fun setSampleRate(rate: SampleRateOption) {
        _params.update { it.copy(sampleRate = rate) }
    }

    fun setFormat(format: OutputFormat) {
        _params.update { it.copy(format = format) }
    }

    fun probeUsb() {
        val usb = usbMonitor.device.value ?: run {
            _status.value = "No USB audio device"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val hints = capture.probeUac2(usb)
            _status.value = "USB OK · ${hints.size} audio endpoints"
        }
    }

    fun startRecording() {
        val params = _params.value
        val usb = usbMonitor.device.value
        val validation = FormatValidator.validate(
            params = params,
            deviceConnected = usb != null,
            deviceRatesHz = usb?.supportedSampleRatesHz
                ?: EcmAx10Profile.supportedSampleRatesHz,
            aacSupported = aacSupported,
            opusSupported = opusSupported,
        )
        if (!validation.valid) {
            _status.value = validation.message ?: "Invalid settings"
            return
        }

        viewModelScope.launch {
            try {
                _phase.value = SessionPhase.Armed
                _status.value = "Starting…"
                RecordingForegroundService.start(getApplication())

                val fmt = withContext(Dispatchers.IO) {
                    capture.open(params, usb, viewModelScope)
                }
                _negotiated.value =
                    "${fmt.sampleRateHz / 1000} kHz · ${fmt.channelCount} ch · ${fmt.encodingLabel}"

                val temp = store.createTempFile(params.channelMode, params.format)
                val encoder = EncoderFactory.create(
                    format = params.format,
                    file = temp,
                    sampleRateHz = fmt.sampleRateHz,
                    channelCount = fmt.channelCount,
                    channelMode = params.channelMode,
                    bitDepth = params.bitDepth,
                )
                encoderRef.set(encoder)

                capture.onPcmFrames = { floats, frames, _ ->
                    encoderRef.get()?.writeFrames(floats, frames)
                }

                _phase.value = SessionPhase.Recording
                _status.value = "Recording"
                _elapsedMs.value = 0L
                timerJob?.cancel()
                timerJob = viewModelScope.launch {
                    val start = System.currentTimeMillis()
                    while (isActive && _phase.value == SessionPhase.Recording) {
                        _elapsedMs.value = System.currentTimeMillis() - start
                        delay(200)
                    }
                }
            } catch (e: CaptureException) {
                RecordingForegroundService.stop(getApplication())
                _phase.value = SessionPhase.Idle
                _status.value = e.message ?: "Capture failed"
            } catch (e: Exception) {
                RecordingForegroundService.stop(getApplication())
                _phase.value = SessionPhase.Idle
                _status.value = e.message ?: "Failed to start"
            }
        }
    }

    fun stopRecording() {
        if (_phase.value != SessionPhase.Recording) return
        viewModelScope.launch {
            _phase.value = SessionPhase.Finalizing
            _status.value = "Saving…"
            timerJob?.cancel()
            capture.onPcmFrames = null
            withContext(Dispatchers.IO) { capture.close() }

            val encoder = encoderRef.getAndSet(null)
            val saved = withContext(Dispatchers.IO) {
                try {
                    val file = encoder?.finish()
                    if (file != null) {
                        val uri = store.publishToMediaStore(
                            file,
                            store.mimeFor(_params.value.format),
                        )
                        uri?.toString() ?: file.absolutePath
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    encoder?.cancel()
                    throw e
                }
            }

            RecordingForegroundService.stop(getApplication())
            _lastSaved.value = saved
            _phase.value = SessionPhase.Idle
            _status.value = if (saved != null) "Saved" else "Stopped"
        }
    }

    override fun onCleared() {
        timerJob?.cancel()
        capture.close()
        usbMonitor.stop()
        RecordingForegroundService.stop(getApplication())
        super.onCleared()
    }
}
