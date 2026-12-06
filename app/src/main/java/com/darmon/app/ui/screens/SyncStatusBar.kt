package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.AccentRed
import com.darmon.app.ui.theme.BrandGreen
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Визуальное состояние синхронизации: цвет, локализованная подпись, иконка.
 *
 * Правило достоверности (не менять!): зелёный — ТОЛЬКО когда сервер подтвердил
 * обмен и есть сохранённая дата синхронизации. Любая неопределённость
 * (нет сети, ошибка, очередь, первый запуск, локальный режим) — не зелёный.
 */
data class SyncVisual(
    val color: Color,
    val label: String,
    val icon: ImageVector,
)

@Composable
fun rememberSyncVisual(
    pendingCount: Int,
    conflictCount: Int,
    isOnline: Boolean,
    isSyncing: Boolean,
    cloudConfigured: Boolean,
    lastSyncAt: Long,
    hasError: Boolean,
): SyncVisual = when {
    !cloudConfigured -> SyncVisual(
        AccentAmber,
        stringResource(R.string.sync_local_only),
        Icons.Filled.CloudOff,
    )
    isSyncing -> SyncVisual(
        AccentBlue,
        stringResource(R.string.sync_in_progress),
        Icons.Filled.Sync,
    )
    hasError && conflictCount > 0 -> SyncVisual(
        AccentRed,
        stringResource(R.string.sync_conflicts, conflictCount),
        Icons.Filled.CloudOff,
    )
    hasError -> SyncVisual(
        AccentRed,
        stringResource(R.string.sync_error),
        Icons.Filled.CloudOff,
    )
    !isOnline -> SyncVisual(
        AccentAmber,
        stringResource(R.string.sync_offline),
        Icons.Filled.CloudOff,
    )
    pendingCount > 0 -> SyncVisual(
        AccentAmber,
        stringResource(R.string.sync_pending, pendingCount),
        Icons.Filled.CloudUpload,
    )
    lastSyncAt > 0L -> SyncVisual(
        BrandGreen,
        stringResource(R.string.sync_ok),
        Icons.Filled.CloudDone,
    )
    else -> SyncVisual(
        AccentAmber,
        stringResource(R.string.sync_waiting_first),
        Icons.Filled.CloudOff,
    )
}

/** Текстовая полоса — оставлена для Настроек, где подробностям место. */
@Composable
fun SyncStatusBar(
    pendingCount: Int,
    conflictCount: Int,
    isOnline: Boolean,
    isSyncing: Boolean,
    cloudConfigured: Boolean,
    lastSyncAt: Long,
    hasError: Boolean,
    errorMessage: String? = null,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = rememberSyncVisual(
        pendingCount = pendingCount,
        conflictCount = conflictCount,
        isOnline = isOnline,
        isSyncing = isSyncing,
        cloudConfigured = cloudConfigured,
        lastSyncAt = lastSyncAt,
        hasError = hasError,
    )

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

/**
 * Компактный индикатор для шапки экрана: только иконка состояния.
 *
 * Раньше полоса с текстом «Все данные сохранены и синхронизированы» занимала
 * отдельную строку на каждом рабочем экране. Теперь — иконка в TopAppBar,
 * а подробности по нажатию в шторке снизу.
 */
@Composable
fun SyncStatusIconButton(
    status: SyncVisual,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = CircleShape,
    ) {
        Icon(
            imageVector = status.icon,
            contentDescription = status.label,
            tint = status.color,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** Шторка с расшифровкой состояния синхронизации. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncStatusDetailsSheet(
    pendingCount: Int,
    conflictCount: Int,
    isOnline: Boolean,
    isSyncing: Boolean,
    cloudConfigured: Boolean,
    lastSyncAt: Long,
    hasError: Boolean,
    errorMessage: String? = null,
    onSyncNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val status = rememberSyncVisual(
        pendingCount = pendingCount,
        conflictCount = conflictCount,
        isOnline = isOnline,
        isSyncing = isSyncing,
        cloudConfigured = cloudConfigured,
        lastSyncAt = lastSyncAt,
        hasError = hasError,
    )
    val context = LocalContext.current
    val lang = remember(context) { AppLocale.current(context) }
    val lastSyncText = if (lastSyncAt > 0L) {
        remember(lastSyncAt, lang) {
            DateFormat.getDateTimeInstance(
                DateFormat.SHORT,
                DateFormat.SHORT,
                Locale.forLanguageTag(lang),
            ).format(Date(lastSyncAt))
        }
    } else {
        null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = status.icon,
                    contentDescription = null,
                    tint = status.color,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.sync_details_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = status.color,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            DetailLine(
                label = stringResource(R.string.settings_sync_connection),
                value = stringResource(
                    if (isOnline) R.string.settings_sync_online else R.string.sync_details_no_network,
                ),
            )
            DetailLine(
                label = stringResource(R.string.settings_sync_server),
                value = stringResource(
                    if (cloudConfigured) R.string.settings_sync_configured
                    else R.string.settings_sync_not_configured,
                ),
            )
            DetailLine(
                label = stringResource(R.string.settings_sync_pending_count, pendingCount),
                value = if (conflictCount > 0) {
                    stringResource(R.string.settings_sync_conflict_count, conflictCount)
                } else {
                    stringResource(R.string.sync_queue_empty)
                },
            )
            Text(
                text = if (lastSyncText != null) {
                    stringResource(R.string.settings_sync_last, lastSyncText)
                } else {
                    stringResource(R.string.settings_sync_never)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hasError) {
                Text(
                    text = errorMessage?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.settings_sync_error_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium,
                )
            }

            Button(
                onClick = onSyncNow,
                enabled = cloudConfigured && isOnline && !isSyncing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(stringResource(R.string.settings_sync_request))
            }
            Text(
                text = stringResource(R.string.settings_sync_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_close))
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
