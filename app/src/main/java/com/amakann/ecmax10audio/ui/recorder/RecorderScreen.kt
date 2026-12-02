package com.amakann.ecmax10audio.ui.recorder

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.amakann.ecmax10audio.ui.theme.ClipRed
import com.amakann.ecmax10audio.ui.theme.SignalTeal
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
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Brand
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "ECM-AX10",
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Audio-only field recorder",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        DeviceCard(state, onRequestUsb, onProbe)

        LevelMeters(
            levelsDb = state.levels,
            channelMode = state.params.channelMode,
        )

        // Transport
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = formatElapsed(state.elapsedMs),
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            RecordButton(
                recording = recording,
                enabled = recording || state.canRecord,
                onClick = if (recording) onStop else onRecord,
            )
            StatusLine(state)
        }

        SettingsBlock(title = "CHANNEL") {
            ChannelMode.entries.forEach { mode ->
                ChoiceChip(
                    label = shortChannelLabel(mode),
                    selected = state.params.channelMode == mode,
                    onClick = { onChannel(mode) },
                )
            }
        }

        SettingsBlock(title = "BIT DEPTH") {
            BitDepthOption.entries.forEach { depth ->
                ChoiceChip(
                    label = shortBitLabel(depth),
                    selected = state.params.bitDepth == depth,
                    onClick = { onBitDepth(depth) },
                )
            }
        }

        val rates = FormatValidator.allowedSampleRates(
            state.usb?.supportedSampleRatesHz ?: listOf(48_000),
        )
        SettingsBlock(title = "SAMPLE RATE") {
            rates.forEach { rate ->
                ChoiceChip(
                    label = rate.label,
                    selected = state.params.sampleRate == rate,
                    onClick = { onSampleRate(rate) },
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
        SettingsBlock(title = "FORMAT") {
            formats.forEach { format ->
                ChoiceChip(
                    label = format.label,
                    selected = state.params.format == format,
                    onClick = { onFormat(format) },
                )
            }
        }

        state.lastSavedPath?.let { path ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "LAST FILE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = path.substringAfterLast('/').ifEmpty { path },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DeviceCard(
    state: RecorderUiState,
    onRequestUsb: () -> Unit,
    onProbe: () -> Unit,
) {
    val connected = state.usb != null
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (connected) SignalTeal else ClipRed),
            )
            Icon(
                Icons.Default.Usb,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.usb?.displayName ?: "No microphone",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = when {
                        state.usb == null -> "Waiting for USB"
                        !state.usb!!.hasPermission -> "USB permission needed"
                        else -> "%04X:%04X".format(state.usb!!.vendorId, state.usb!!.productId)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        state.hint?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.usb != null && state.usb?.hasPermission == false) {
                Button(onClick = onRequestUsb) { Text("Grant USB") }
            }
            if (state.usb != null) {
                TextButton(onClick = onProbe) { Text("Check USB") }
            }
        }
    }
}

@Composable
private fun RecordButton(
    recording: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (recording) 1.04f else 1f,
        animationSpec = tween(180),
        label = "recScale",
    )
    val container by animateColorAsState(
        targetValue = when {
            recording -> ClipRed
            enabled -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        label = "recColor",
    )
    val content = if (recording || enabled) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .scale(scale)
            .height(58.dp)
            .fillMaxWidth(0.72f),
        shape = RoundedCornerShape(29.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
    ) {
        if (recording) {
            Icon(Icons.Default.Stop, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("Stop", style = MaterialTheme.typography.titleLarge)
        } else {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(if (enabled) ClipRed else MaterialTheme.colorScheme.onSurfaceVariant),
            )
            Spacer(Modifier.size(10.dp))
            Text("Record", style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun StatusLine(state: RecorderUiState) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = state.statusMessage,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                state.phase == SessionPhase.Recording -> ClipRed
                state.validationMessage != null -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        state.negotiatedLabel?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.validationMessage?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsBlock(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        label = "chipBg",
    )
    val border by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
        },
        label = "chipBorder",
    )
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.5.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

private fun shortChannelLabel(mode: ChannelMode): String = when (mode) {
    ChannelMode.AMBISONIC -> "Ambisonic"
    ChannelMode.BINAURAL -> "Binaural"
    ChannelMode.STEREO -> "Stereo"
    ChannelMode.MONO -> "Mono"
}

private fun shortBitLabel(depth: BitDepthOption): String = when (depth) {
    BitDepthOption.DEFAULT -> "Default"
    BitDepthOption.BIT_16 -> "16-bit"
    BitDepthOption.BIT_24 -> "24-bit"
    BitDepthOption.BIT_32 -> "32-float"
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
