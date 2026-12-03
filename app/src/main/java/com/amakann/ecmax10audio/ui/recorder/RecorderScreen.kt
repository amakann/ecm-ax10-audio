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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amakann.ecmax10audio.BuildConfig
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.EcmAx10Profile
import com.amakann.ecmax10audio.device.InputTrimOption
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
        onChannel = session::setChannelMode,
        onInputTrim = session::setInputTrim,
        onRecord = session::startRecording,
        onStop = session::stopRecording,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecorderContent(
    state: RecorderUiState,
    onRequestUsb: () -> Unit,
    onChannel: (ChannelMode) -> Unit,
    onInputTrim: (InputTrimOption) -> Unit,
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
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StatusHeader(state, onRequestUsb)

        LevelMeters(
            levelsDb = state.levels,
            channelMode = state.params.channelMode,
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = formatElapsed(state.elapsedMs),
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
            )
            RecordButton(
                recording = recording,
                enabled = recording || state.canRecord,
                onClick = if (recording) onStop else onRecord,
            )
            Text(
                text = state.statusMessage,
                style = MaterialTheme.typography.labelLarge,
                color = when {
                    recording -> ClipRed
                    state.validationMessage != null -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            state.validationMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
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

        SettingsBlock(title = "INPUT TRIM") {
            InputTrimOption.entries.forEach { trim ->
                ChoiceChip(
                    label = trim.label,
                    selected = state.params.inputTrim == trim,
                    onClick = { onInputTrim(trim) },
                )
            }
        }
        Text(
            text = "Digital attenuator only (never boosts). Prefer mic ATT pad 0 / 10 / 20 dB " +
                "for loud sources — clipped ADC samples cannot be repaired in software.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        state.lastSavedPath?.let { path ->
            InfoRow(
                label = "Last file",
                value = path.substringAfterLast('/').ifEmpty { path },
            )
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun StatusHeader(
    state: RecorderUiState,
    onRequestUsb: () -> Unit,
) {
    val usb = state.usb
    val connected = usb != null
    val permitted = usb?.hasPermission == true
    val peak = state.levels.maxOrNull() ?: -60f
    val capturePath = when (state.params.channelMode) {
        ChannelMode.AMBISONIC -> "UAC2 exclusive · 4ch AmbiX"
        else -> "HAL AudioRecord · ${state.params.channelMode.channelCount}ch"
    }
    val hwSwitch = when (state.params.channelMode) {
        ChannelMode.AMBISONIC, ChannelMode.BINAURAL -> "Set hardware switch → SPATIAL"
        ChannelMode.STEREO -> "Set hardware switch → STEREO"
        ChannelMode.MONO -> "Derived mono from capture"
    }
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                recordingColor(state) -> ClipRed
                                connected && permitted -> SignalTeal
                                connected -> MaterialTheme.colorScheme.primary
                                else -> ClipRed
                            },
                        ),
                )
                Text(
                    text = when {
                        state.phase == SessionPhase.Recording -> "RECORDING"
                        state.phase == SessionPhase.Finalizing -> "SAVING"
                        state.phase == SessionPhase.Monitoring -> "MONITOR"
                        connected && permitted -> "LIVE"
                        connected -> "USB LOCKED"
                        else -> "NO DEVICE"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Usb, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = usb?.displayName ?: "ECM-AX10 not connected",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        usb == null -> "Plug USB-C / OTG"
                        !permitted -> "USB permission required"
                        else -> "VID:PID %04X:%04X · max %dch · %s"
                            .format(
                                usb.vendorId,
                                usb.productId,
                                usb.maxChannelsHint,
                                if (usb.isEcmAx10) "AX10 profile" else "USB audio",
                            )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        // Dense facts grid
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InfoRow("Mode", shortChannelLabel(state.params.channelMode))
            InfoRow("Capture", capturePath)
            InfoRow(
                "Write",
                "WAV · ${EcmAx10Profile.NATIVE_SAMPLE_RATE_HZ / 1000} kHz · 32-float default",
            )
            InfoRow(
                "Stream",
                state.negotiatedLabel ?: "Idle — tap Record to negotiate",
            )
            InfoRow("Trim", state.params.inputTrim.label)
            InfoRow(
                "Peak",
                if (peak <= -59.5f) "— dBFS" else String.format(Locale.US, "%.1f dBFS", peak),
            )
            InfoRow("Switch", hwSwitch)
            state.hint?.let { InfoRow("Tip", it) }
        }

        if (usb != null && !permitted) {
            Button(onClick = onRequestUsb) { Text("Grant USB") }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label.uppercase(Locale.US),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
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
            .height(56.dp)
            .fillMaxWidth(0.75f),
        shape = RoundedCornerShape(28.dp),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsBlock(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

private fun recordingColor(state: RecorderUiState): Boolean =
    state.phase == SessionPhase.Recording

private fun shortChannelLabel(mode: ChannelMode): String = when (mode) {
    ChannelMode.AMBISONIC -> "Ambisonic"
    ChannelMode.BINAURAL -> "Binaural"
    ChannelMode.STEREO -> "Stereo"
    ChannelMode.MONO -> "Mono"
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
