package com.wamemory.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen

@Composable
fun LaunchLoader(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "launch loader")

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalDarkest),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text("WAMemory", color = WhatsAppGreen, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                LoaderBar(transition, 0)
                LoaderBar(transition, 1)
                LoaderBar(transition, 2)
            }
            Text("Preparing your private archive", color = TextSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LoaderBar(
    transition: androidx.compose.animation.core.InfiniteTransition,
    index: Int
) {
    val pulse by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, delayMillis = index * 250, easing = LinearEasing)
        ),
        label = "launch loader bar $index"
    )
    val baseHeight = if (index == 1) 35.dp else 20.dp
    Box(
        modifier = Modifier
            .width(3.dp)
            .height(baseHeight)
            .graphicsLayer {
                scaleY = if (pulse > 1.25f) 2.5f - pulse else pulse
            }
            .background(
                WhatsAppGreen.copy(alpha = (0.38f + (pulse.coerceAtMost(1f) * 0.62f))),
                RoundedCornerShape(10.dp)
            )
    )
}
