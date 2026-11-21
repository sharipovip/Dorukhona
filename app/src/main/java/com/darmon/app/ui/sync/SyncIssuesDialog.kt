package com.darmon.app.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.data.local.entity.SyncQueueEntity
import java.text.DateFormat
import java.util.Date

/**
 * Разбор «Нужна проверка: N».
 *
 * Раньше пользователь видел только счётчик и не понимал, что делать.
 * Теперь по нажатию на строку видно каждую операцию, которую сервер
 * отказался принять, текст ошибки и две кнопки:
 *  • «аз нав кӯшиш» — вернуть в очередь (после того как причину устранили);
 *  • «нест кардан» — убрать из очереди, чтобы счётчик не пугал.
 *
 * Данные продаж/остатков при удалении из очереди НЕ удаляются — чистится
 * только запись outbox.
 */
@Composable
fun SyncIssuesDialog(
    conflicts: List<SyncQueueEntity>,
    onRetryAll: () -> Unit,
    onDrop: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmDropId by remember { mutableStateOf<Long?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sync_issues_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.sync_issues_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (conflicts.isEmpty()) {
                    Text(
                        text = stringResource(R.string.sync_issues_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                conflicts.forEach { item ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = item.type,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = runCatching {
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                        .format(Date(item.createdAt))
                                }.getOrDefault(""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = item.lastError ?: stringResource(R.string.sync_issue_unknown_reason),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = { confirmDropId = item.localId },
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.sync_issue_drop)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onRetryAll,
                enabled = conflicts.isNotEmpty(),
            ) { Text(stringResource(R.string.sync_issue_retry_all)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )

    // Второе подтверждение — чтобы случайно не убрать операцию.
    confirmDropId?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmDropId = null },
            title = { Text(stringResource(R.string.sync_issue_drop)) },
            text = { Text(stringResource(R.string.sync_issue_drop_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    onDrop(id)
                    confirmDropId = null
                }) { Text(stringResource(R.string.sync_issue_drop)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDropId = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}
