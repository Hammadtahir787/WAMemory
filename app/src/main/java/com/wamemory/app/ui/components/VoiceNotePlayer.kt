package com.wamemory.app.ui.components

import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Audio/voice note player card with play/pause controls and progress bar.
 */
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults

@Composable
fun VoiceNotePlayer(
    media: MediaFileEntity,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var isUserSeeking by remember { mutableStateOf(false) }
    var seekProgress by remember { mutableFloatStateOf(0f) }
    var durationText by remember { mutableStateOf("0:00") }
    var currentText by remember { mutableStateOf("0:00") }
    var isFileAccessible by remember { mutableStateOf(true) }

    val mediaPlayer = remember(media.id) {
        MediaPlayer().apply {
            try {
                val path = media.privateStoragePath
                if (!path.isNullOrBlank() && File(path).exists() && File(path).length() > 0L) {
                    setDataSource(path)
                    prepare()
                    isFileAccessible = true
                } else if (media.uriString.isNotBlank()) {
                    setDataSource(context, Uri.parse(media.uriString))
                    prepare()
                    isFileAccessible = true
                } else {
                    isFileAccessible = false
                }
            } catch (e: Exception) {
                android.util.Log.w("VoiceNotePlayer", "Cannot prepare audio: ${e.message}")
                isFileAccessible = false
            }
        }
    }

    DisposableEffect(media.id) {
        onDispose {
            try {
                if (mediaPlayer.isPlaying) mediaPlayer.stop()
                mediaPlayer.release()
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(isPlaying, isUserSeeking) {
        while (isPlaying && !isUserSeeking) {
            try {
                val cur = mediaPlayer.currentPosition
                val dur = mediaPlayer.duration.coerceAtLeast(1)
                progress = cur.toFloat() / dur.toFloat()
                currentText = formatDuration(cur)
                durationText = formatDuration(dur)
                if (!mediaPlayer.isPlaying) {
                    isPlaying = false
                    progress = 0f
                    currentText = "0:00"
                }
            } catch (_: Exception) {
                isPlaying = false
            }
            delay(200)
        }
    }

    // Initialize duration
    LaunchedEffect(isFileAccessible) {
        if (isFileAccessible) {
            try {
                val dur = mediaPlayer.duration
                if (dur > 0) {
                    durationText = formatDuration(dur)
                }
            } catch (_: Exception) {}
        }
    }

    val formattedDate = remember(media.dateAddedMillis) {
        if (media.dateAddedMillis > 0)
            SimpleDateFormat("dd MMM yyyy, h:mm a", Locale.getDefault()).format(Date(media.dateAddedMillis))
        else "Unknown"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CharcoalSurface)
            .padding(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            // Play/Pause button or disabled warning
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (isFileAccessible) TealAccent else CharcoalSurfaceVariant)
                    .clickable(enabled = isFileAccessible) {
                        try {
                            if (isPlaying) {
                                mediaPlayer.pause()
                                isPlaying = false
                            } else {
                                mediaPlayer.start()
                                isPlaying = true
                            }
                        } catch (_: Exception) {
                            isPlaying = false
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        !isFileAccessible -> Icons.Default.WarningAmber
                        isPlaying -> Icons.Default.Pause
                        else -> Icons.Default.PlayArrow
                    },
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = if (isFileAccessible) CharcoalDarkest else TextMuted,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.fileName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1
                )

                if (!isFileAccessible) {
                    Text(
                        text = "Real audio file is missing or inaccessible",
                        fontSize = 11.sp,
                        color = StatusDeletedNotice
                    )
                } else {
                    // Interactive Seek/Progress Slider
                    Slider(
                        value = if (isUserSeeking) seekProgress else progress,
                        onValueChange = { newPos ->
                            isUserSeeking = true
                            seekProgress = newPos
                            try {
                                val targetMs = (newPos * mediaPlayer.duration).toInt()
                                currentText = formatDuration(targetMs)
                            } catch (_: Exception) {}
                        },
                        onValueChangeFinished = {
                            try {
                                val targetMs = (seekProgress * mediaPlayer.duration).toInt()
                                mediaPlayer.seekTo(targetMs)
                                progress = seekProgress
                            } catch (_: Exception) {}
                            isUserSeeking = false
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = TealAccent,
                            activeTrackColor = TealAccent,
                            inactiveTrackColor = CharcoalSurfaceVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = currentText,
                            fontSize = 10.sp,
                            color = TextMuted
                        )
                        Text(
                            text = durationText,
                            fontSize = 10.sp,
                            color = TextMuted
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formattedDate,
                fontSize = 10.sp,
                color = TextMuted
            )
            Text(
                text = formatBytes(media.fileSizeBytes),
                fontSize = 10.sp,
                color = TextMuted
            )
        }
    }
}

private fun formatDuration(ms: Int): String {
    val seconds = ms / 1000
    val mins = seconds / 60
    val secs = seconds % 60
    return "$mins:${secs.toString().padStart(2, '0')}"
}
