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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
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
import java.io.FileInputStream

internal fun resolveAudioMimeHint(targetName: String, declaredMime: String): String? {
    val lower = targetName.lowercase()
    return when {
        lower.endsWith(".opus") || lower.endsWith(".ogg") || lower.endsWith(".oga") -> MimeTypes.AUDIO_OGG
        lower.endsWith(".m4a") || lower.endsWith(".mp4") -> MimeTypes.AUDIO_MP4
        lower.endsWith(".aac") -> MimeTypes.AUDIO_AAC
        lower.endsWith(".mp3") -> MimeTypes.AUDIO_MPEG
        lower.endsWith(".wav") -> MimeTypes.AUDIO_WAV
        lower.endsWith(".flac") -> MimeTypes.AUDIO_FLAC
        declaredMime.equals("audio/opus", ignoreCase = true) ||
            declaredMime.equals("audio/ogg", ignoreCase = true) -> MimeTypes.AUDIO_OGG
        declaredMime.isNotBlank() && declaredMime != "audio/*" -> declaredMime
        else -> null
    }
}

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
    var isPlaying by remember(media.id, media.privateStoragePath, media.uriString) { mutableStateOf(false) }
    var progress by remember(media.id, media.privateStoragePath, media.uriString) { mutableFloatStateOf(0f) }
    var isUserSeeking by remember(media.id, media.privateStoragePath, media.uriString) { mutableStateOf(false) }
    var seekProgress by remember(media.id, media.privateStoragePath, media.uriString) { mutableFloatStateOf(0f) }
    var durationMs by remember(media.id, media.privateStoragePath, media.uriString) { mutableLongStateOf(0L) }
    var durationText by remember(media.id, media.privateStoragePath, media.uriString) { mutableStateOf("0:00") }
    var currentText by remember(media.id, media.privateStoragePath, media.uriString) { mutableStateOf("0:00") }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    val localAudioFile = remember(media.id, media.privateStoragePath) {
        val path = media.privateStoragePath
        if (!path.isNullOrBlank()) File(path).takeIf { it.exists() && it.length() > 0L } else null
    }

    val resolvedUri = remember(media.id, media.privateStoragePath, media.uriString) {
        val targetName = localAudioFile?.name ?: media.fileName
        if (com.wamemory.app.util.NotificationMediaExtractor.isNonAudioImagePath(targetName)) {
            null
        } else {
            when {
                localAudioFile != null -> Uri.fromFile(localAudioFile)
                media.uriString.isNotBlank() -> Uri.parse(media.uriString)
                else -> null
            }
        }
    }

    val resolvedMimeHint = remember(media.id, media.fileName, media.mimeType, localAudioFile) {
        val targetName = localAudioFile?.name ?: media.fileName
        resolveAudioMimeHint(targetName, media.mimeType)
    }

    var isFileAccessible by remember(resolvedUri) { mutableStateOf(resolvedUri != null) }
    var useMediaPlayerFallback by remember(resolvedUri) { mutableStateOf(false) }
    var autoPlayOnFallback by remember(resolvedUri) { mutableStateOf(false) }

    val exoPlayer = remember(resolvedUri, resolvedMimeHint, useMediaPlayerFallback) {
        if (resolvedUri == null || useMediaPlayerFallback) null
        else {
            try {
                val attrs = AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build()
                val mediaItem = MediaItem.Builder()
                    .setUri(resolvedUri)
                    .apply { if (resolvedMimeHint != null) setMimeType(resolvedMimeHint) }
                    .build()
                ExoPlayer.Builder(context)
                    .setAudioAttributes(attrs, true)
                    .build()
                    .apply {
                        setMediaItem(mediaItem)
                        prepare()
                    }
            } catch (e: Exception) {
                android.util.Log.w("VoiceNotePlayer", "ExoPlayer init failed; switching to MediaPlayer fallback: ${e.message}")
                useMediaPlayerFallback = true
                null
            }
        }
    }

    val fallbackMediaPlayer = remember(resolvedUri, useMediaPlayerFallback) {
        if (resolvedUri == null || !useMediaPlayerFallback) null
        else {
            try {
                android.media.MediaPlayer().apply {
                    setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    if (localAudioFile != null) {
                        FileInputStream(localAudioFile).use { fis ->
                            setDataSource(fis.fd)
                        }
                    } else {
                        setDataSource(context, resolvedUri)
                    }
                    setOnPreparedListener { mp ->
                        val dur = mp.duration.toLong()
                        if (dur > 0L) {
                            durationMs = dur
                            durationText = formatDuration(dur)
                        }
                        isFileAccessible = true
                        if (autoPlayOnFallback) {
                            autoPlayOnFallback = false
                            try {
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                                    mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
                                }
                                mp.start()
                                isPlaying = true
                            } catch (_: Exception) {
                                isPlaying = false
                            }
                        }
                    }
                    setOnCompletionListener { mp ->
                        try { mp.seekTo(0) } catch (_: Exception) {}
                        isPlaying = false
                        progress = 0f
                        currentText = "0:00"
                    }
                    setOnErrorListener { _, what, extra ->
                        android.util.Log.w("VoiceNotePlayer", "MediaPlayer fallback error what=$what extra=$extra")
                        isFileAccessible = false
                        isPlaying = false
                        true
                    }
                    prepareAsync()
                }
            } catch (e: Exception) {
                android.util.Log.w("VoiceNotePlayer", "MediaPlayer fallback init failed: ${e.message}")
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
                    android.util.Log.w("VoiceNotePlayer", "ExoPlayer playback error (${error.errorCodeName}): ${error.message}; switching to MediaPlayer")
                    if (exoPlayer.playWhenReady) {
                        autoPlayOnFallback = true
                    }
                    isPlaying = false
                    useMediaPlayerFallback = true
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

    DisposableEffect(fallbackMediaPlayer) {
        if (fallbackMediaPlayer == null) {
            onDispose {}
        } else {
            onDispose {
                try {
                    if (fallbackMediaPlayer.isPlaying) fallbackMediaPlayer.stop()
                } catch (_: Exception) {}
                try {
                    fallbackMediaPlayer.release()
                } catch (_: Exception) {}
            }
        }
    }

    LaunchedEffect(exoPlayer, fallbackMediaPlayer, isPlaying, isUserSeeking) {
        while (isPlaying && !isUserSeeking && (exoPlayer != null || fallbackMediaPlayer != null)) {
            try {
                if (exoPlayer != null) {
                    val dur = exoPlayer.duration.coerceAtLeast(1L)
                    val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
                    durationMs = dur
                    progress = (cur.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    currentText = formatDuration(cur)
                    durationText = formatDuration(dur)
                } else if (fallbackMediaPlayer != null) {
                    val dur = fallbackMediaPlayer.duration.toLong().coerceAtLeast(1L)
                    val cur = fallbackMediaPlayer.currentPosition.toLong().coerceAtLeast(0L)
                    durationMs = dur
                    progress = (cur.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    currentText = formatDuration(cur)
                    durationText = formatDuration(dur)
                }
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

    val hasActiveEngine = isFileAccessible && (exoPlayer != null || fallbackMediaPlayer != null)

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
                    .background(if (hasActiveEngine) TealAccent else CharcoalSurfaceVariant)
                    .clickable(enabled = hasActiveEngine) {
                        if (exoPlayer != null) {
                            try {
                                if (exoPlayer.isPlaying) {
                                    exoPlayer.pause()
                                } else {
                                    if (exoPlayer.playbackState == Player.STATE_IDLE) {
                                        exoPlayer.prepare()
                                    } else if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                        exoPlayer.seekTo(0L)
                                    }
                                    exoPlayer.setPlaybackSpeed(playbackSpeed)
                                    exoPlayer.playWhenReady = true
                                    exoPlayer.play()
                                }
                            } catch (_: Exception) {
                                isPlaying = false
                                useMediaPlayerFallback = true
                            }
                        } else if (fallbackMediaPlayer != null) {
                            try {
                                if (fallbackMediaPlayer.isPlaying) {
                                    fallbackMediaPlayer.pause()
                                    isPlaying = false
                                } else {
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                                        try {
                                            fallbackMediaPlayer.playbackParams = fallbackMediaPlayer.playbackParams.setSpeed(playbackSpeed)
                                        } catch (_: Exception) {}
                                    }
                                    fallbackMediaPlayer.start()
                                    isPlaying = true
                                }
                            } catch (_: Exception) {
                                isPlaying = false
                                isFileAccessible = false
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        !hasActiveEngine -> Icons.Default.WarningAmber
                        isPlaying -> Icons.Default.Pause
                        else -> Icons.Default.PlayArrow
                    },
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = if (hasActiveEngine) CharcoalDarkest else TextMuted,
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
                    if (hasActiveEngine) {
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
                                        exoPlayer?.setPlaybackSpeed(playbackSpeed)
                                        if (fallbackMediaPlayer != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                                            fallbackMediaPlayer.playbackParams = fallbackMediaPlayer.playbackParams.setSpeed(playbackSpeed)
                                        }
                                    } catch (_: Exception) {}
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                if (!hasActiveEngine) {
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
                            val dur = if (durationMs > 0L) durationMs else (exoPlayer?.duration ?: fallbackMediaPlayer?.duration?.toLong() ?: 0L).coerceAtLeast(0L)
                            currentText = formatDuration((newPos * dur).toLong())
                        },
                        onValueChangeFinished = {
                            try {
                                val dur = if (durationMs > 0L) durationMs else (exoPlayer?.duration ?: fallbackMediaPlayer?.duration?.toLong() ?: 0L).coerceAtLeast(0L)
                                val targetMs = (seekProgress * dur).toLong()
                                exoPlayer?.seekTo(targetMs)
                                fallbackMediaPlayer?.seekTo(targetMs.toInt())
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
