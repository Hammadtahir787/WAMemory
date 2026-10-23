package com.wamemory.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wamemory.app.R
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.theme.CharcoalDarkest

/**
 * Reusable official platform badge composable.
 * Displays official WhatsApp, Instagram, or WhatsApp Business logo with original brand colors.
 * Positioned on avatars with a 2dp surface ring and ContentScale.Fit.
 */
@Composable
fun PlatformBadge(
    packageName: String?,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    ringWidth: Dp = 2.dp,
    ringColor: Color = CharcoalDarkest,
    showRing: Boolean = true
) {
    val (drawableRes, contentDesc) = when {
        packageName == NotificationMessageEntity.PKG_INSTAGRAM ||
        packageName?.contains("instagram", ignoreCase = true) == true -> {
            R.drawable.ic_instagram to "Instagram chat"
        }
        packageName == NotificationMessageEntity.PKG_WHATSAPP_BUSINESS ||
        packageName?.contains("w4b", ignoreCase = true) == true ||
        packageName?.contains("business", ignoreCase = true) == true -> {
            R.drawable.ic_whatsapp_business to "WhatsApp Business chat"
        }
        else -> {
            R.drawable.ic_whatsapp to "WhatsApp chat"
        }
    }

    val boxModifier = if (showRing) {
        modifier
            .size(size)
            .clip(CircleShape)
            .background(ringColor)
            .border(ringWidth, ringColor, CircleShape)
    } else {
        modifier
            .size(size)
            .clip(CircleShape)
    }

    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = drawableRes),
            contentDescription = contentDesc,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
        )
    }
}
