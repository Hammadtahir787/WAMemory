package com.wamemory.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.data.local.dao.MediaStorageSummary
import com.wamemory.app.ui.theme.CharcoalBorder
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.CyanAccent
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import com.wamemory.app.ui.theme.WhatsAppGreen

@Composable
fun StorageBar(
    summary: MediaStorageSummary,
    modifier: Modifier = Modifier
) {
    val totalBytes = summary.totalSizeBytes
    val imagesBytes = summary.imageSizeBytes
    val videoBytes = summary.videoSizeBytes
    val otherBytes = summary.audioSizeBytes + summary.docSizeBytes

    val imageWeight = if (totalBytes > 0) (imagesBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    val videoWeight = if (totalBytes > 0) (videoBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    val otherWeight = if (totalBytes > 0) (otherBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    val animatedImageWeight by animateFloatAsState(imageWeight, spring(stiffness = 450f), label = "storage images")
    val animatedVideoWeight by animateFloatAsState(videoWeight, spring(stiffness = 450f), label = "storage videos")
    val animatedOtherWeight by animateFloatAsState(otherWeight, spring(stiffness = 450f), label = "storage other")

    val accessibleStorageDescription = "Archived media space: ${formatBytes(totalBytes)} total. Images: ${formatBytes(imagesBytes)}, Videos: ${formatBytes(videoBytes)}, Audio and documents: ${formatBytes(otherBytes)}"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = accessibleStorageDescription
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Archived Media Space",
                fontSize = 13.sp,
                color = TextSecondary
            )
            Text(
                text = formatBytes(totalBytes),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        val imageColor = WhatsAppGreen
        val videoColor = Color(0xFF3B82F6)
        val otherColor = TextSecondary

        // Segmented progress bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(CharcoalSurfaceVariant)
        ) {
            if (animatedImageWeight > 0f) {
                Box(
                    modifier = Modifier
                        .weight(animatedImageWeight)
                        .height(6.dp)
                        .background(imageColor)
                )
            }
            if (animatedVideoWeight > 0f) {
                Box(
                    modifier = Modifier
                        .weight(animatedVideoWeight)
                        .height(6.dp)
                        .background(videoColor)
                )
            }
            if (animatedOtherWeight > 0f) {
                Box(
                    modifier = Modifier
                        .weight(animatedOtherWeight)
                        .height(6.dp)
                        .background(otherColor)
                )
            }
            if (totalBytes == 0L) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .background(CharcoalBorder)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Legend row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            LegendItem(color = imageColor, label = "Images (${formatBytes(imagesBytes)})")
            LegendItem(color = videoColor, label = "Videos (${formatBytes(videoBytes)})")
            LegendItem(color = otherColor, label = "Audio/Docs (${formatBytes(otherBytes)})")
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            color = TextMuted
        )
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format("%.2f GB", gb)
        mb >= 1.0 -> String.format("%.1f MB", mb)
        kb >= 1.0 -> String.format("%.1f KB", kb)
        else -> "$bytes B"
    }
}
