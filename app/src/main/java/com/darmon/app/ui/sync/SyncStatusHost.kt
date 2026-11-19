package com.darmon.app.ui.sync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darmon.app.ui.screens.SyncStatusBar

/** Shared compact status; tapping it requests a sync only when a server is configured and online. */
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
        onSyncNow = viewModel::syncNow,
        modifier = modifier,
    )
}
