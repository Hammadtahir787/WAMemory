package com.wamemory.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wamemory.app.data.local.entity.NotificationMessageEntity
import com.wamemory.app.ui.theme.StatusCaptured
import com.wamemory.app.ui.theme.StatusDeletedNotice
import com.wamemory.app.ui.theme.StatusEdited
import com.wamemory.app.ui.theme.StatusHidden

@Composable
fun StatusBadge(
    status: String,
    isEdited: Boolean = false,
    modifier: Modifier = Modifier
) {
    val (label, icon, color) = when {
        status == NotificationMessageEntity.STATUS_DELETED_NOTICE -> {
            Triple("Deleted by sender", Icons.Default.Delete, StatusDeletedNotice)
        }
        isEdited || status == NotificationMessageEntity.STATUS_EDITED -> {
            Triple("Edited", Icons.Default.Edit, StatusEdited)
        }
        status == NotificationMessageEntity.STATUS_PREVIEW_HIDDEN -> {
            Triple("Hidden", Icons.Default.VisibilityOff, StatusHidden)
        }
        status == NotificationMessageEntity.STATUS_CALL_LOG -> {
            Triple("Call Log", Icons.Default.Call, StatusCaptured)
        }
        else -> {
            Triple("Captured", Icons.Default.Check, StatusCaptured)
        }
    }

    val shape = RoundedCornerShape(6.dp)

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                stateDescription = "Message status: $label"
            }
            .clip(shape)
            .background(color.copy(alpha = 0.15f))
            .border(0.75.dp, color.copy(alpha = 0.4f), shape)
            .heightIn(min = 24.dp)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null, // Redundant since parent semantics merges label
                tint = color,
                modifier = Modifier.size(11.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                color = color,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
