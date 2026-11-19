package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.AccentRed
import com.darmon.app.ui.theme.BrandGreen

/** Small, tappable sync status. Green is shown only after a confirmed server round-trip. */
@Composable
fun SyncStatusBar(
    pendingCount: Int,
    conflictCount: Int,
    isOnline: Boolean,
    isSyncing: Boolean,
    cloudConfigured: Boolean,
    lastSyncAt: Long,
    hasError: Boolean,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = when {
        !cloudConfigured -> Status(
            AccentAmber,
            stringResource(R.string.sync_local_only),
            Icons.Filled.CloudOff,
        )
        isSyncing -> Status(
            AccentBlue,
            stringResource(R.string.sync_in_progress),
            Icons.Filled.Sync,
        )
        hasError && conflictCount > 0 -> Status(
            AccentRed,
            stringResource(R.string.sync_conflicts, conflictCount),
            Icons.Filled.CloudOff,
        )
        hasError -> Status(
            AccentRed,
            stringResource(R.string.sync_error),
            Icons.Filled.CloudOff,
        )
        !isOnline -> Status(
            AccentAmber,
            stringResource(R.string.sync_offline),
            Icons.Filled.CloudOff,
        )
        pendingCount > 0 -> Status(
            AccentAmber,
            stringResource(R.string.sync_pending, pendingCount),
            Icons.Filled.CloudUpload,
        )
        lastSyncAt > 0L -> Status(
            BrandGreen,
            stringResource(R.string.sync_ok),
            Icons.Filled.CloudDone,
        )
        else -> Status(
            AccentAmber,
            stringResource(R.string.sync_waiting_first),
            Icons.Filled.CloudOff,
        )
    }

    Surface(
        onClick = onSyncNow,
        enabled = cloudConfigured && isOnline && !isSyncing,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp),
        shape = RoundedCornerShape(10.dp),
        color = status.color.copy(alpha = 0.10f),
        contentColor = status.color,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 34.dp)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = status.icon,
                contentDescription = stringResource(R.string.sync_now),
                tint = status.color,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = status.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = status.color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class Status(
    val color: Color,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)
