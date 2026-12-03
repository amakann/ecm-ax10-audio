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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.device.EcmAx10Profile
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
        onInputTrimDb = session::setInputTrimDb,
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
    onInputTrimDb: (Float) -> Unit,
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

        InputTrimSlider(
            trimDb = state.params.inputTrimDb,
            onTrimDb = onInputTrimDb,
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
    val connected = usb != null && usb.hasPermission
    val peak = state.levels.maxOrNull() ?: -60f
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (connected) SignalTeal else ClipRed),
            )
            Text(
                text = usb?.displayName ?: "ECM-AX10 not connected",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InfoRow(
                "File",
                "WAV · ${EcmAx10Profile.NATIVE_SAMPLE_RATE_HZ / 1000} kHz · 32-bit float",
            )
            InfoRow(
                "Stream",
                state.negotiatedLabel ?: "Waiting…",
            )
            InfoRow(
                "Peak",
                if (peak <= -59.5f) "— dBFS" else String.format(Locale.US, "%.1f dBFS", peak),
            )
        }

        if (usb != null && !usb.hasPermission) {
            Button(onClick = onRequestUsb) { Text("Grant USB") }
        }
    }
}

@Composable
private fun InputTrimSlider(
    trimDb: Float,
    onTrimDb: (Float) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "INPUT TRIM",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatTrimDb(trimDb),
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        // Left = unity (0 dB), right = max cut (−36 dB)
        Slider(
            value = -trimDb,
            onValueChange = { onTrimDb(-it) },
            valueRange = 0f..36f,
            modifier = Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "0 dB",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "−36 dB",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

private fun shortChannelLabel(mode: ChannelMode): String = when (mode) {
    ChannelMode.AMBISONIC -> "Ambisonic"
    ChannelMode.BINAURAL -> "Binaural"
    ChannelMode.STEREO -> "Stereo"
    ChannelMode.MONO -> "Mono"
}

private fun formatTrimDb(db: Float): String =
    if (db >= -0.05f) {
        "0 dB"
    } else {
        String.format(Locale.US, "%.0f dB", db)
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
