package com.darmon.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darmon.app.BuildConfig
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.repository.SessionInfo
import com.darmon.app.ui.sync.SyncIssuesDialog
import com.darmon.app.ui.sync.SyncViewModel
import com.darmon.app.ui.theme.AccentRed
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    session: SessionInfo?,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    syncViewModel: SyncViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()
    val privacyUrl = stringResource(R.string.legal_privacy_url)
    val termsUrl = stringResource(R.string.legal_terms_url)
    val desktopDownloadUrl = stringResource(R.string.desktop_download_url)

    fun openExternalUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }
    val syncState by syncViewModel.state.collectAsStateWithLifecycle()
    val deleteState by settingsViewModel.state.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf(false) }
    var showSyncIssues by remember { mutableStateOf(false) }
    var confirmDeleteAccount by remember { mutableStateOf(false) }
    var typedOrgName by remember { mutableStateOf("") }

    // Название организации нужно только для диалога удаления — грузим по открытию.
    LaunchedEffect(confirmDeleteAccount) {
        if (confirmDeleteAccount) settingsViewModel.loadOrgName()
    }

    if (confirmDeleteAccount) {
        val expected = deleteState.orgName
        val matches = expected != null && typedOrgName.trim().equals(expected.trim(), ignoreCase = true)
        AlertDialog(
            onDismissRequest = { if (!deleteState.isDeleting) confirmDeleteAccount = false },
            icon = { Icon(Icons.Filled.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.settings_delete_account_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_delete_account_body))
                    Text(
                        text = stringResource(R.string.settings_delete_account_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentRed,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_delete_account_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (expected == null) {
                        Text(
                            text = stringResource(
                                if (deleteState.isLoadingOrg) R.string.common_loading
                                else R.string.settings_delete_account_offline,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        // Показываем точное название: человек должен ввести его
                        // символ в символ, иначе сервер откажет.
                        Text(
                            text = expected,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedTextField(
                        value = typedOrgName,
                        onValueChange = { typedOrgName = it },
                        singleLine = true,
                        enabled = expected != null && !deleteState.isDeleting,
                        label = { Text(stringResource(R.string.settings_delete_account_field)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    deleteState.error?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsViewModel.deleteAccount(typedOrgName)
                    },
                    enabled = matches && !deleteState.isDeleting,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.settings_delete_account_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmDeleteAccount = false
                        typedOrgName = ""
                        settingsViewModel.clearError()
                    },
                    enabled = !deleteState.isDeleting,
                ) {
                    Text(stringResource(R.string.settings_delete_account_cancel))
                }
            },
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.settings_sign_out_confirm_title)) },
            text = { Text(stringResource(R.string.settings_sign_out_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmSignOut = false
                        onSignOut()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.settings_sign_out_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) {
                    Text(stringResource(R.string.settings_sign_out_cancel))
                }
            },
        )
    }

    if (showSyncIssues) {
        val conflicts by syncViewModel.conflicts.collectAsStateWithLifecycle()
        SyncIssuesDialog(
            conflicts = conflicts,
            onRetryAll = {
                syncViewModel.retryConflicts()
                showSyncIssues = false
            },
            onDrop = { id -> syncViewModel.dropConflict(id) },
            onDismiss = { showSyncIssues = false },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsCard(title = stringResource(R.string.settings_account_title)) {
                val staff = session?.staff
                Text(
                    text = staff?.fullName?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.settings_no_account),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (staff != null) {
                    SettingsInfoRow(
                        label = stringResource(R.string.settings_pharmacy),
                        value = session.pharmacy?.name.orEmpty().ifBlank { "—" },
                    )
                    val roleLabel = when (staff.role) {
                        PermissionMatrix.DIRECTOR -> stringResource(R.string.role_director)
                        PermissionMatrix.MANAGER -> stringResource(R.string.role_manager)
                        PermissionMatrix.PHARMACIST -> stringResource(R.string.role_pharmacist)
                        PermissionMatrix.CASHIER -> stringResource(R.string.role_cashier)
                        else -> staff.role
                    }
                    SettingsInfoRow(label = stringResource(R.string.settings_role), value = roleLabel)
                }
            }

            SettingsCard(title = stringResource(R.string.settings_language_title)) {
                Text(
                    text = stringResource(R.string.settings_language_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = lang == AppLocale.TAJIK,
                        onClick = { AppLocale.set(context, AppLocale.TAJIK) },
                        modifier = Modifier.weight(1f),
                        label = {
                            Text(
                                stringResource(R.string.lang_tg),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    FilterChip(
                        selected = lang == AppLocale.RUSSIAN,
                        onClick = { AppLocale.set(context, AppLocale.RUSSIAN) },
                        modifier = Modifier.weight(1f),
                        label = {
                            Text(
                                stringResource(R.string.lang_ru),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }

            SettingsCard(title = stringResource(R.string.settings_sync_title)) {
                SyncStatusBar(
                    pendingCount = syncState.pendingCount,
                    conflictCount = syncState.conflictCount,
                    isOnline = syncState.isOnline,
                    isSyncing = syncState.isSyncing,
                    cloudConfigured = syncState.cloudConfigured,
                    lastSyncAt = syncState.lastSyncAt,
                    hasError = syncState.hasError,
                    onSyncNow = syncViewModel::syncNow,
                    modifier = Modifier.padding(horizontal = 0.dp, vertical = 0.dp),
                )
                SettingsInfoRow(
                    label = stringResource(R.string.settings_sync_connection),
                    value = stringResource(
                        if (syncState.isOnline) R.string.settings_sync_online else R.string.sync_offline,
                    ),
                )
                SettingsInfoRow(
                    label = stringResource(R.string.settings_sync_server),
                    value = stringResource(
                        if (syncState.cloudConfigured) R.string.settings_sync_configured
                        else R.string.settings_sync_not_configured,
                    ),
                )
                SettingsInfoRow(
                    label = stringResource(R.string.settings_sync_pending_count, syncState.pendingCount),
                    value = if (syncState.conflictCount > 0) {
                        stringResource(R.string.settings_sync_conflict_count, syncState.conflictCount)
                    } else {
                        stringResource(R.string.sync_queue_empty)
                    },
                    valueColor = if (syncState.conflictCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                if (syncState.conflictCount > 0) {
                    // Объясняем, что делать: без этого «Нужна проверка: 3» пугает.
                    Text(
                        text = stringResource(R.string.settings_sync_conflicts_open),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.clickable {
                            syncViewModel.loadConflicts()
                            showSyncIssues = true
                        },
                    )
                }
                if (syncState.lastSyncAt > 0L) {
                    val formatted = remember(syncState.lastSyncAt, lang) {
                        DateFormat.getDateTimeInstance(
                            DateFormat.SHORT,
                            DateFormat.SHORT,
                            Locale.forLanguageTag(lang),
                        ).format(Date(syncState.lastSyncAt))
                    }
                    Text(
                        text = stringResource(R.string.settings_sync_last, formatted),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.settings_sync_never),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (syncState.hasError) {
                    Text(
                        text = stringResource(R.string.settings_sync_error_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Button(
                    onClick = syncViewModel::syncNow,
                    enabled = syncState.cloudConfigured && syncState.isOnline && !syncState.isSyncing,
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
            }

            SettingsCard(title = stringResource(R.string.settings_permissions_title)) {
                Text(
                    text = stringResource(R.string.settings_permissions_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        runCatching { context.startActivity(intent) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.settings_open_android))
                }
            }

            SettingsCard(title = stringResource(R.string.settings_about_title)) {
                Text(
                    text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.settings_creator),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { openExternalUrl(desktopDownloadUrl) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.desktop_download_title))
                }
                Text(
                    text = stringResource(R.string.desktop_download_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.desktop_download_details),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SettingsCard(title = stringResource(R.string.legal_documents_title)) {
                OutlinedButton(
                    onClick = { openExternalUrl(privacyUrl) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.legal_open_privacy))
                }
                OutlinedButton(
                    onClick = { openExternalUrl(termsUrl) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.legal_open_terms))
                }
            }

            // ---- удаление аккаунта: только директору/владельцу ----------------
            if (PermissionMatrix.canManageStaffAndBranches(session?.staff?.role.orEmpty())) {
                SettingsCard(title = stringResource(R.string.settings_delete_account)) {
                    Text(
                        text = stringResource(R.string.settings_delete_account_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.settings_delete_account_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentRed,
                        fontWeight = FontWeight.Medium,
                    )
                    OutlinedButton(
                        onClick = {
                            typedOrgName = ""
                            settingsViewModel.clearError()
                            confirmDeleteAccount = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_delete_account))
                    }
                }
            }

            Button(
                onClick = { confirmSignOut = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentRed),
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_sign_out))
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun SettingsInfoRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(0.9f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1.1f),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
