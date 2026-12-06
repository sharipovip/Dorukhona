package com.darmon.app.ui.sync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darmon.app.ui.screens.SyncStatusBar
import com.darmon.app.ui.screens.SyncStatusDetailsSheet
import com.darmon.app.ui.screens.SyncStatusIconButton
import com.darmon.app.ui.screens.rememberSyncVisual

/**
 * Текстовая полоса состояния — для Настроек, где место есть.
 * Намеренно оставлена с прежней сигнатурой.
 */
@Composable
fun SyncStatusHost(
    modifier: Modifier = Modifier,
    viewModel: SyncViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    SyncStatusBar(
        pendingCount = state.pendingCount,
        conflictCount = state.conflictCount,
        isOnline = state.isOnline,
        isSyncing = state.isSyncing,
        cloudConfigured = state.cloudConfigured,
        lastSyncAt = state.lastSyncAt,
        hasError = state.hasError,
        errorMessage = state.lastError,
        onSyncNow = viewModel::syncNow,
        modifier = modifier,
    )
}

/**
 * Компактная иконка состояния для TopAppBar.actions.
 *
 * Нажатие открывает шторку с расшифровкой (сеть, сервер, очередь, конфликты,
 * дата подтверждённой синхронизации) и кнопкой «Синхронизировать сейчас».
 * Так мы не занимаем строку на рабочем экране и не запускаем синхронизацию
 * случайным касанием.
 */
@Composable
fun SyncStatusTopBarAction(
    size: androidx.compose.ui.unit.Dp = 32.dp,
    viewModel: SyncViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showDetails by rememberSaveable { mutableStateOf(false) }

    val status = rememberSyncVisual(
        pendingCount = state.pendingCount,
        conflictCount = state.conflictCount,
        isOnline = state.isOnline,
        isSyncing = state.isSyncing,
        cloudConfigured = state.cloudConfigured,
        lastSyncAt = state.lastSyncAt,
        hasError = state.hasError,
    )

    SyncStatusIconButton(
        status = status,
        onClick = { showDetails = true },
        size = size,
    )

    if (showDetails) {
        SyncStatusDetailsSheet(
            pendingCount = state.pendingCount,
            conflictCount = state.conflictCount,
            isOnline = state.isOnline,
            isSyncing = state.isSyncing,
            cloudConfigured = state.cloudConfigured,
            lastSyncAt = state.lastSyncAt,
            hasError = state.hasError,
            errorMessage = state.lastError,
            onSyncNow = viewModel::syncNow,
            onDismiss = { showDetails = false },
        )
    }
}
