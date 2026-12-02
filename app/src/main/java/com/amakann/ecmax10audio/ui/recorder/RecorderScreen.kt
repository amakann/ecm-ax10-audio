package com.amakann.ecmax10audio.ui.recorder

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amakann.ecmax10audio.device.BitDepthOption
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.FormatValidator
import com.amakann.ecmax10audio.device.OutputFormat
import com.amakann.ecmax10audio.device.SampleRateOption
import com.amakann.ecmax10audio.session.RecorderUiState
import com.amakann.ecmax10audio.session.RecordingSession
import com.amakann.ecmax10audio.session.SessionPhase
import com.amakann.ecmax10audio.ui.components.LevelMeters
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable
fun RecorderScreen(session: RecordingSession) {
    val state by session.uiState.collectAsStateWithLifecycle()
    RecorderContent(
        state = state,
        onRequestUsb = session::requestUsbPermission,
        onProbe = session::probeUsb,
        onChannel = session::setChannelMode,
        onBitDepth = session::setBitDepth,
        onSampleRate = session::setSampleRate,
        onFormat = session::setFormat,
        onRecord = session::startRecording,
        onStop = session::stopRecording,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecorderContent(
    state: RecorderUiState,
    onRequestUsb: () -> Unit,
    onProbe: () -> Unit,
    onChannel: (ChannelMode) -> Unit,
    onBitDepth: (BitDepthOption) -> Unit,
    onSampleRate: (SampleRateOption) -> Unit,
    onFormat: (OutputFormat) -> Unit,
    onRecord: () -> Unit,
    onStop: () -> Unit,
) {
    val recording = state.phase == SessionPhase.Recording
    val bg = Brush.verticalGradient(
        listOf(
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.surface,
            Color(0xFFB7C9D4).copy(alpha = 0.35f),
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "ECM-AX10",
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Audio-only field recorder",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f),
        )

        DeviceStrip(state, onRequestUsb, onProbe)

        LevelMeters(
            levelsDb = state.levels,
            channelMode = state.params.channelMode,
        )

        Text(
            text = formatElapsed(state.elapsedMs),
            style = MaterialTheme.typography.headlineMedium,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (recording) {
                Button(onClick = onStop) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Stop")
                }
            } else {
                Button(onClick = onRecord, enabled = state.canRecord) {
                    Icon(Icons.Default.FiberManualRecord, contentDescription = null, tint = Color(0xFFC23B3B))
                    Spacer(Modifier.padding(4.dp))
                    Text("Record")
                }
            }
        }

        Text(text = state.statusMessage, style = MaterialTheme.typography.labelLarge)
        state.negotiatedLabel?.let {
            Text(text = "Negotiated: $it", style = MaterialTheme.typography.bodyLarge)
        }
        state.validationMessage?.let {
            Text(text = it, color = MaterialTheme.colorScheme.error)
        }
        AnimatedVisibility(visible = state.params.channelMode == ChannelMode.AMBISONIC, enter = fadeIn(), exit = fadeOut()) {
            Text(
                text = state.ambisonicStubNote.orEmpty(),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
            )
        }

        PickerSection(title = "Channel") {
            ChannelMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.params.channelMode == mode,
                    onClick = { onChannel(mode) },
                    label = { Text(mode.label) },
                )
            }
        }

        PickerSection(title = "Bit depth") {
            BitDepthOption.entries.forEach { depth ->
                FilterChip(
                    selected = state.params.bitDepth == depth,
                    onClick = { onBitDepth(depth) },
                    label = { Text(depth.label) },
                )
            }
        }

        val rates = FormatValidator.allowedSampleRates(
            state.usb?.supportedSampleRatesHz
                ?: listOf(48_000),
        )
        PickerSection(title = "Sample rate (device-supported only)") {
            rates.forEach { rate ->
                FilterChip(
                    selected = state.params.sampleRate == rate,
                    onClick = { onSampleRate(rate) },
                    label = { Text(rate.label) },
                )
            }
        }

        val formats = FormatValidator.allowedFormats(state.params.channelMode)
            .filter {
                when (it) {
                    OutputFormat.M4A -> state.aacSupported
                    OutputFormat.OPUS -> state.opusSupported
                    else -> true
                }
            }
        PickerSection(title = "Format") {
            formats.forEach { format ->
                FilterChip(
                    selected = state.params.format == format,
                    onClick = { onFormat(format) },
                    label = { Text(format.label) },
                )
            }
        }

        state.lastSavedPath?.let {
            Text(text = "Last file", style = MaterialTheme.typography.titleLarge)
            Text(text = it, style = MaterialTheme.typography.bodyLarge)
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DeviceStrip(
    state: RecorderUiState,
    onRequestUsb: () -> Unit,
    onProbe: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Usb, contentDescription = null)
            val usb = state.usb
            Text(
                text = when {
                    usb == null -> "No USB audio device"
                    !usb.hasPermission -> "${usb.displayName} — permission needed"
                    else -> "${usb.displayName}  (${"%04X".format(usb.vendorId)}:${"%04X".format(usb.productId)})"
                },
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.usb != null && state.usb?.hasPermission == false) {
                Button(onClick = onRequestUsb) { Text("Grant USB") }
            }
            if (state.usb != null) {
                OutlinedButton(onClick = onProbe) { Text("Probe UAC") }
            }
            AssistChip(
                onClick = {},
                label = {
                    Text(
                        if (state.usb?.isEcmAx10 == true) "AX10 profile"
                        else "Generic USB audio",
                    )
                },
            )
        }
        Text(
            text = "Hardware tip: set SPATIAL for Ambisonic/Binaural, STEREO for conventional stereo.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickerSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}

private fun formatElapsed(ms: Long): String {
    val h = TimeUnit.MILLISECONDS.toHours(ms)
    val m = TimeUnit.MILLISECONDS.toMinutes(ms) % 60
    val s = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
