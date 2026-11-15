package com.darmon.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.BrandGreen

@Composable
fun SyncStatusBar(
    pendingCount: Int,
    isOnline: Boolean,
    isSyncing: Boolean,
    modifier: Modifier = Modifier,
) {
    val status = when {
        !isOnline -> Triple(AccentAmber, stringResource(R.string.sync_offline), Icons.Filled.CloudOff)
        isSyncing -> Triple(AccentBlue, stringResource(R.string.sync_in_progress), Icons.Filled.Sync)
        pendingCount > 0 -> Triple(AccentAmber, stringResource(R.string.sync_pending, pendingCount), Icons.Filled.CloudUpload)
        else -> Triple(BrandGreen, stringResource(R.string.sync_ok), Icons.Filled.CloudDone)
    }
    val color: Color = status.first
    val text: String = status.second
    val icon = status.third

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.11f))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = color,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = stringResource(R.string.sync_now),
            tint = color.copy(alpha = 0.75f),
            modifier = Modifier.size(16.dp),
        )
    }
}
