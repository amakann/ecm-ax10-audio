package com.amakann.ecmax10audio.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.amakann.ecmax10audio.device.ChannelMode
import com.amakann.ecmax10audio.ui.theme.AmberHot
import com.amakann.ecmax10audio.ui.theme.AmberSignal
import com.amakann.ecmax10audio.ui.theme.ClipRed
import com.amakann.ecmax10audio.ui.theme.StageBlack
import kotlin.math.max

@Composable
fun LevelMeters(
    levelsDb: FloatArray,
    channelMode: ChannelMode,
    modifier: Modifier = Modifier,
) {
    val labels = when (channelMode) {
        ChannelMode.AMBISONIC -> listOf("W", "Y", "Z", "X")
        ChannelMode.MONO -> listOf("M")
        else -> listOf("L", "R")
    }
    val shape = RoundedCornerShape(20.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(180.dp)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                        StageBlack.copy(alpha = 0.55f),
                    ),
                ),
            )
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), shape)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        labels.forEachIndexed { i, label ->
            MeterBar(
                label = label,
                levelDb = levelsDb.getOrElse(i) { -60f },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun MeterBar(
    label: String,
    levelDb: Float,
    modifier: Modifier = Modifier,
) {
    val norm = ((levelDb + 60f) / 60f).coerceIn(0f, 1f)
    val animated by animateFloatAsState(norm, animationSpec = tween(110), label = "meter")
    val clip = levelDb > -1f
    val trough = RoundedCornerShape(12.dp)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(trough)
                .background(StageBlack.copy(alpha = 0.72f))
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), trough),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(max(0.04f, animated))
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                if (clip) ClipRed else AmberHot,
                                AmberSignal.copy(alpha = 0.85f),
                                AmberSignal.copy(alpha = 0.35f),
                            ),
                        ),
                    ),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = if (levelDb <= -59.5f) "—" else "%.0f".format(levelDb),
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = if (clip) ClipRed else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
