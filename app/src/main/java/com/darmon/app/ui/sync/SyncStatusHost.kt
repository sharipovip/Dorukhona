package com.darmon.app.ui.sync

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darmon.app.ui.screens.SyncStatusBar

/**
 * Живая полоса синхронизации: «N чеков не отправлено», «нет сети», «всё отправлено».
 * Нажатие — отправить прямо сейчас (кассир не ждёт 15 минут).
 */
@Composable
fun SyncStatusHost(
    modifier: Modifier = Modifier,
    viewModel: SyncViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    SyncStatusBar(
        pendingCount = state.pendingCount,
        isOnline = state.isOnline,
        isSyncing = state.isSyncing,
        modifier = modifier.clickable { viewModel.syncNow() },
    )
}
