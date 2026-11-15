package com.darmon.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.BrandGreen

/**
 * Полоса состояния синхронизации. Кассир должен всегда видеть,
 * дошли ли его чеки до сервера — иначе он перестаёт доверять приложению.
 */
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
        pendingCount > 0 -> Triple(AccentAmber, stringResource(R.string.sync_pending, pendingCount), Icons.Filled.CloudOff)
        else -> Triple(BrandGreen, stringResource(R.string.sync_ok), Icons.Filled.Sync)
    }
    val color: Color = status.first
    val text: String = status.second
    val icon = status.third

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
