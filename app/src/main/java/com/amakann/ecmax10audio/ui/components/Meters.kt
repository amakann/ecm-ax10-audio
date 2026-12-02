package com.amakann.ecmax10audio.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.amakann.ecmax10audio.device.ChannelMode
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
    val count = labels.size

    Row(
        modifier = modifier.fillMaxWidth().height(140.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (i in 0 until count) {
            val db = levelsDb.getOrElse(i) { -60f }
            MeterBar(
                label = labels[i],
                levelDb = db,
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
    val animated by animateFloatAsState(norm, animationSpec = tween(80), label = "meter")
    val clip = levelDb > -1f

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(max(0.02f, animated))
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                if (clip) Color(0xFFC23B3B) else Color(0xFF1FA6A0),
                                Color(0xFF0E7C78),
                            ),
                        ),
                    ),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
