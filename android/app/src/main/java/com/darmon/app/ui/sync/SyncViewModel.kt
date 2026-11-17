package com.darmon.app.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.sync.NetworkMonitor
import com.darmon.app.data.sync.SyncScheduler
import com.darmon.app.data.sync.SyncSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class SyncUiState(
    val pendingCount: Int = 0,
    val isSyncing: Boolean = false,
    val isOnline: Boolean = true,
    val lastSyncAt: Long = 0L,
    val hasError: Boolean = false,
)

@HiltViewModel
class SyncViewModel @Inject constructor(
    private val syncScheduler: SyncScheduler,
    syncQueueDao: SyncQueueDao,
    networkMonitor: NetworkMonitor,
    syncSettings: SyncSettings,
) : ViewModel() {

    val state: StateFlow<SyncUiState> = combine(
        syncQueueDao.observeUnsentCount(),
        syncScheduler.isSyncing,
        networkMonitor.isOnline,
        syncSettings.lastSyncAt,
        syncSettings.lastError,
    ) { pending, syncing, online, lastSync, error ->
        SyncUiState(
            pendingCount = pending,
            isSyncing = syncing,
            isOnline = online,
            lastSyncAt = lastSync,
            hasError = !error.isNullOrBlank(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SyncUiState(),
    )

    fun syncNow() = syncScheduler.syncNow()
}
