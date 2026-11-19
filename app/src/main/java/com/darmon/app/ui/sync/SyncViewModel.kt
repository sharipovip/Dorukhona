package com.darmon.app.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.remote.SyncApi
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
    val conflictCount: Int = 0,
    val isSyncing: Boolean = false,
    val isOnline: Boolean = false,
    val cloudConfigured: Boolean = false,
    val lastSyncAt: Long = 0L,
    val hasError: Boolean = false,
)

@HiltViewModel
class SyncViewModel @Inject constructor(
    private val syncScheduler: SyncScheduler,
    syncQueueDao: SyncQueueDao,
    networkMonitor: NetworkMonitor,
    syncSettings: SyncSettings,
    syncApi: SyncApi,
    supabaseCloudApi: SupabaseCloudApi,
) : ViewModel() {

    private val cloudConfigured = syncApi.isConfigured || supabaseCloudApi.isConfigured

    val state: StateFlow<SyncUiState> = combine(
        combine(syncQueueDao.observeUnsentCount(), syncQueueDao.observeConflictCount()) { pending, conflicts ->
            pending to conflicts
        },
        combine(syncScheduler.isSyncing, networkMonitor.isOnline) { syncing, online ->
            syncing to online
        },
        combine(syncSettings.lastSyncAt, syncSettings.lastError) { lastSync, error ->
            lastSync to error
        },
    ) { queue, connection, syncResult ->
        SyncUiState(
            pendingCount = queue.first,
            conflictCount = queue.second,
            isSyncing = connection.first,
            isOnline = connection.second,
            cloudConfigured = cloudConfigured,
            lastSyncAt = syncResult.first,
            hasError = !syncResult.second.isNullOrBlank() || queue.second > 0,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SyncUiState(),
    )

    fun syncNow() = syncScheduler.syncNow()
}
