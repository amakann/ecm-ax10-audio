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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

enum class SessionPhase {
    Idle,
    Monitoring,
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
    val hint: String? = null,
)

class RecordingSession(app: Application) : AndroidViewModel(app) {

    private val usbMonitor = UsbDeviceMonitor(app)
    private val capture = CaptureEngine(app)
    private val store = RecordingStore(app)

    private val _phase = MutableStateFlow(SessionPhase.Idle)
    private val _params = MutableStateFlow(
        RecordingParams(
            channelMode = ChannelMode.AMBISONIC,
            bitDepth = BitDepthOption.DEFAULT,
            sampleRate = SampleRateOption.DEFAULT,
            format = OutputFormat.WAV,
        ),
    )
    private val _elapsedMs = MutableStateFlow(0L)
    private val _status = MutableStateFlow("Ready")
    private val _lastSaved = MutableStateFlow<String?>(null)
    private val _negotiated = MutableStateFlow<String?>(null)
    private val encoderRef = AtomicReference<AudioEncoder?>(null)

    private var timerJob: Job? = null
    private var monitorJob: Job? = null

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
        )
        val canRecord = validation.valid &&
            c.phase != SessionPhase.Recording &&
            c.phase != SessionPhase.Finalizing &&
            c.phase != SessionPhase.Armed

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
            hint = null,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RecorderUiState())

    init {
        usbMonitor.start()
        // Live meters whenever USB is ready and we're not recording.
        // Key only on channelMode so input gain never reopens the UAC stream.
        monitorJob = viewModelScope.launch {
            combine(
                usbMonitor.device,
                _params.map { it.channelMode }.distinctUntilChanged(),
                _phase,
            ) { usb, mode, phase ->
                Triple(usb, mode, phase)
            }
                .distinctUntilChanged()
                .collect { (usb, _, phase) ->
                    val recordingLike = phase == SessionPhase.Recording ||
                        phase == SessionPhase.Armed ||
                        phase == SessionPhase.Finalizing
                    if (usb == null || !usb.hasPermission) {
                        if (recordingLike) {
                            abortCaptureForUsbLoss(disconnected = usb == null)
                        } else {
                            ensureMonitoring(usb, _params.value)
                        }
                        return@collect
                    }
                    if (recordingLike) return@collect
                    ensureMonitoring(usb, _params.value)
                }
        }
        viewModelScope.launch {
            _params.map { it.inputTrimDb }.distinctUntilChanged().collect { db ->
                capture.setInputTrimDb(db)
            }
        }
    }

    /** Called from MainActivity onNewIntent / cold USB attach — no Activity recreate. */
    fun onUsbAttachIntent() {
        usbMonitor.refresh()
    }

    private suspend fun abortCaptureForUsbLoss(disconnected: Boolean) {
        timerJob?.cancel()
        capture.onPcmFrames = null
        encoderRef.getAndSet(null)?.cancel()
        withContext(Dispatchers.IO) { runCatching { capture.close() } }
        RecordingForegroundService.stop(getApplication())
        _phase.value = SessionPhase.Idle
        _negotiated.value = null
        _status.value = if (disconnected) "USB disconnected" else "USB permission needed"
    }

    private suspend fun ensureMonitoring(
        usb: ConnectedUsbAudioDevice?,
        params: RecordingParams,
    ) {
        if (usb == null || !usb.hasPermission) {
            withContext(Dispatchers.IO) { runCatching { capture.close() } }
            _phase.value = SessionPhase.Idle
            _negotiated.value = null
            _status.value = if (usb == null) "No device" else "USB permission needed"
            return
        }
        try {
            val fmt = withContext(Dispatchers.IO) {
                capture.open(params, usb, viewModelScope)
            }
            capture.onPcmFrames = null // meter only
            _negotiated.value =
                "${fmt.sampleRateHz / 1000} kHz · ${fmt.channelCount} ch · ${fmt.encodingLabel}"
            _phase.value = SessionPhase.Monitoring
            if (_status.value == "Ready" || _status.value.startsWith("No ") ||
                _status.value.contains("permission") || _status.value == "Saved" ||
                _status.value == "Stopped" || _status.value.startsWith("Monitor")
            ) {
                _status.value = "Monitoring"
            }
        } catch (e: Exception) {
            _phase.value = SessionPhase.Idle
            _status.value = e.message ?: "Monitor failed"
            _negotiated.value = null
        }
    }

    fun requestUsbPermission() {
        val device = usbMonitor.device.value?.device ?: return
        usbMonitor.requestPermission(device)
    }

    fun setChannelMode(mode: ChannelMode) {
        // Restart monitor with new mode
        viewModelScope.launch {
            if (_phase.value == SessionPhase.Monitoring || _phase.value == SessionPhase.Idle) {
                withContext(Dispatchers.IO) { capture.close() }
            }
            _params.update {
                it.copy(
                    channelMode = mode,
                    format = OutputFormat.WAV,
                    bitDepth = BitDepthOption.DEFAULT,
                    sampleRate = SampleRateOption.DEFAULT,
                )
            }
        }
    }

    /** Digital attenuator only (0…−36 dB). Same gain on all channels — AmbiX-safe. */
    fun setInputTrimDb(db: Float) {
        val clamped = db.coerceIn(-36f, 0f)
        _params.update { it.copy(inputTrimDb = clamped) }
        capture.setInputTrimDb(clamped)
    }

    fun startRecording() {
        val params = _params.value
        val usb = usbMonitor.device.value
        val validation = FormatValidator.validate(
            params = params,
            deviceConnected = usb != null,
            deviceRatesHz = usb?.supportedSampleRatesHz
                ?: EcmAx10Profile.supportedSampleRatesHz,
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
                    // Reuses monitor stream when already open for same mode
                    capture.open(params, usb, viewModelScope)
                }
                _negotiated.value =
                    "${fmt.sampleRateHz / 1000} kHz · ${fmt.channelCount} ch · ${fmt.encodingLabel}"

                val temp = store.createTempFile(params.channelMode, params.format)
                // File format is always IEEE float32 WAV for DEFAULT/BIT_32 (Ambisonic path).
                // USB wire format may be PCM24/float32; native decode → float, then WavWriter
                // writes WAVE_FORMAT_EXTENSIBLE + KSDATAFORMAT_SUBTYPE_IEEE_FLOAT.
                val wavBitDepth = when (params.bitDepth) {
                    BitDepthOption.BIT_16, BitDepthOption.BIT_24 -> params.bitDepth
                    else -> BitDepthOption.BIT_32
                }
                val encoder = EncoderFactory.create(
                    format = params.format,
                    file = temp,
                    sampleRateHz = fmt.sampleRateHz,
                    channelCount = fmt.channelCount,
                    channelMode = params.channelMode,
                    bitDepth = wavBitDepth,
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
                // Try to restore monitoring
                ensureMonitoring(usbMonitor.device.value, _params.value)
            } catch (e: Exception) {
                RecordingForegroundService.stop(getApplication())
                _phase.value = SessionPhase.Idle
                _status.value = e.message ?: "Failed to start"
                ensureMonitoring(usbMonitor.device.value, _params.value)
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
            _status.value = if (saved != null) "Saved" else "Stopped"
            // Keep capture open for live meters
            _phase.value = SessionPhase.Idle
            ensureMonitoring(usbMonitor.device.value, _params.value)
        }
    }

    override fun onCleared() {
        monitorJob?.cancel()
        timerJob?.cancel()
        capture.close()
        usbMonitor.stop()
        RecordingForegroundService.stop(getApplication())
        super.onCleared()
    }
}
