package com.wamemory.app.ui.screens.bookmarks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wamemory.app.data.local.entity.MediaFileEntity
import com.wamemory.app.ui.theme.CharcoalDarkest
import com.wamemory.app.ui.theme.CharcoalSurface
import com.wamemory.app.ui.theme.TealAccent
import com.wamemory.app.ui.theme.TextMuted
import com.wamemory.app.ui.theme.TextPrimary
import com.wamemory.app.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BookmarksScreen(
    viewModel: BookmarksViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToConversation: (String, String?) -> Unit,
    onNavigateToImage: (Long) -> Unit,
    onNavigateToVideo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    Column(modifier = modifier.fillMaxSize().background(CharcoalDarkest)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onNavigateBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Navigate back", tint = TextPrimary)
            }
            Icon(Icons.Default.Bookmark, null, tint = TealAccent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Saved items", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("${bookmarks.size} bookmarks", fontSize = 12.sp, color = TextSecondary)
            }
        }

        if (bookmarks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("Save a message or media item to find it here.", color = TextMuted, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                items(bookmarks, key = { it.bookmarkId }) { content ->
                    BookmarkRow(
                        content = content,
                        onClick = {
                            when (content) {
                                is BookmarkContent.Message -> onNavigateToConversation(content.message.conversationTitle, content.message.packageName)
                                is BookmarkContent.Media -> when (content.media.mediaType) {
                                    MediaFileEntity.TYPE_VIDEO -> onNavigateToVideo(content.media.id)
                                    MediaFileEntity.TYPE_IMAGE -> onNavigateToImage(content.media.id)
                                }
                            }
                        },
                        onRemove = { viewModel.remove(content) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BookmarkRow(content: BookmarkContent, onClick: () -> Unit, onRemove: () -> Unit) {
    val (icon, title, subtitle) = when (content) {
        is BookmarkContent.Message -> Triple(
            Icons.Default.Bookmark,
            content.message.conversationTitle,
            content.message.messageText
        )
        is BookmarkContent.Media -> Triple(
            if (content.media.mediaType == MediaFileEntity.TYPE_VIDEO) Icons.Default.Videocam else Icons.Default.Image,
            content.media.fileName,
            "${content.media.mediaType} · ${SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(content.media.dateAddedMillis))}"
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).background(CharcoalSurface, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = TealAccent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Default.Close, "Remove bookmark", tint = TextMuted, modifier = Modifier.size(18.dp))
        }
    }
}
