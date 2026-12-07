package com.wamemory.app.ui.components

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
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.CharcoalSurfaceVariant
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.util.DateFormatters
import kotlinx.coroutines.delay
import java.io.File

/**
 * Audio/voice note player card powered by Media3 ExoPlayer (.opus, .ogg, .m4a, .aac, .mp3)
 * with play/pause controls, seek slider, and speed selector.
 */
@Composable
fun VoiceNotePlayer(
    media: MediaFileEntity,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var isPlaying by remember(media.id, media.privateStoragePath) { mutableStateOf(false) }
    var progress by remember(media.id, media.privateStoragePath) { mutableFloatStateOf(0f) }
    var isUserSeeking by remember(media.id, media.privateStoragePath) { mutableStateOf(false) }
    var seekProgress by remember(media.id, media.privateStoragePath) { mutableFloatStateOf(0f) }
    var durationMs by remember(media.id, media.privateStoragePath) { mutableLongStateOf(0L) }
    var durationText by remember(media.id, media.privateStoragePath) { mutableStateOf("0:00") }
    var currentText by remember(media.id, media.privateStoragePath) { mutableStateOf("0:00") }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    val resolvedUri = remember(media.id, media.privateStoragePath, media.uriString) {
        val path = media.privateStoragePath
        val localFile = if (!path.isNullOrBlank()) File(path) else null
        val targetName = localFile?.name ?: media.fileName
        if (com.wamemory.app.util.NotificationMediaExtractor.isNonAudioImagePath(targetName)) {
            null
        } else {
            when {
                localFile != null && localFile.exists() && localFile.length() > 0L -> Uri.fromFile(localFile)
                media.uriString.isNotBlank() -> Uri.parse(media.uriString)
                else -> null
            }
        }
    }

    var isFileAccessible by remember(resolvedUri) { mutableStateOf(resolvedUri != null) }

    val exoPlayer = remember(resolvedUri) {
        if (resolvedUri == null) null
        else {
            try {
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri(resolvedUri))
                    prepare()
                }
            } catch (e: Exception) {
                android.util.Log.w("VoiceNotePlayer", "Cannot initialize ExoPlayer: ${e.message}")
                isFileAccessible = false
                null
            }
        }
    }

    DisposableEffect(exoPlayer) {
        if (exoPlayer == null) {
            onDispose {}
        } else {
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) {
                        val dur = exoPlayer.duration
                        if (dur > 0L) {
                            durationMs = dur
                            durationText = formatDuration(dur)
                        }
                    } else if (state == Player.STATE_ENDED) {
                        exoPlayer.pause()
                        exoPlayer.seekTo(0L)
                        isPlaying = false
                        progress = 0f
                        currentText = "0:00"
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    android.util.Log.w("VoiceNotePlayer", "ExoPlayer playback error: ${error.message}")
                    isFileAccessible = false
                    isPlaying = false
                }
            }
            exoPlayer.addListener(listener)
            onDispose {
                exoPlayer.removeListener(listener)
                try {
                    exoPlayer.release()
                } catch (_: Exception) {}
            }
        }
    }

    LaunchedEffect(exoPlayer, isPlaying, isUserSeeking) {
        while (exoPlayer != null && isPlaying && !isUserSeeking) {
            try {
                val dur = exoPlayer.duration.coerceAtLeast(1L)
                val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
                durationMs = dur
                progress = (cur.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                currentText = formatDuration(cur)
                durationText = formatDuration(dur)
            } catch (_: Exception) {
                isPlaying = false
            }
            delay(150L)
        }
    }

    val formattedDate = remember(media.dateAddedMillis) {
        if (media.dateAddedMillis > 0L) {
            DateFormatters.formatFullDateTime(media.dateAddedMillis)
        } else {
            "Unknown"
        }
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
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (isFileAccessible && exoPlayer != null) TealAccent else CharcoalSurfaceVariant)
                    .clickable(enabled = isFileAccessible && exoPlayer != null) {
                        exoPlayer?.let { player ->
                            try {
                                if (player.isPlaying) {
                                    player.pause()
                                } else {
                                    if (player.playbackState == Player.STATE_ENDED) {
                                        player.seekTo(0L)
                                    }
                                    player.setPlaybackSpeed(playbackSpeed)
                                    player.play()
                                }
                            } catch (_: Exception) {
                                isPlaying = false
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        !isFileAccessible || exoPlayer == null -> Icons.Default.WarningAmber
                        isPlaying -> Icons.Default.Pause
                        else -> Icons.Default.PlayArrow
                    },
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = if (isFileAccessible && exoPlayer != null) CharcoalDarkest else TextMuted,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = media.fileName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    if (isFileAccessible && exoPlayer != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when (playbackSpeed) {
                                1.5f -> "1.5x"
                                2.0f -> "2x"
                                else -> "1x"
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TealAccent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(TealAccent.copy(alpha = 0.14f))
                                .clickable {
                                    playbackSpeed = when (playbackSpeed) {
                                        1.0f -> 1.5f
                                        1.5f -> 2.0f
                                        else -> 1.0f
                                    }
                                    try {
                                        exoPlayer.setPlaybackSpeed(playbackSpeed)
                                    } catch (_: Exception) {}
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                if (!isFileAccessible || exoPlayer == null) {
                    Text(
                        text = "Audio file is missing or inaccessible",
                        fontSize = 11.sp,
                        color = StatusDeletedNotice
                    )
                } else {
                    Slider(
                        value = if (isUserSeeking) seekProgress else progress,
                        onValueChange = { newPos ->
                            isUserSeeking = true
                            seekProgress = newPos
                            val dur = if (durationMs > 0L) durationMs else exoPlayer.duration.coerceAtLeast(0L)
                            currentText = formatDuration((newPos * dur).toLong())
                        },
                        onValueChangeFinished = {
                            try {
                                val dur = if (durationMs > 0L) durationMs else exoPlayer.duration.coerceAtLeast(0L)
                                val targetMs = (seekProgress * dur).toLong()
                                exoPlayer.seekTo(targetMs)
                                progress = seekProgress
                                currentText = formatDuration(targetMs)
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

private fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSeconds / 60L
    val secs = totalSeconds % 60L
    return "$mins:${secs.toString().padStart(2, '0')}"
}
