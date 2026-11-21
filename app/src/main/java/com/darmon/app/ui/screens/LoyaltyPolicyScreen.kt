package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.darmon.app.R
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.core.loyalty.DiscountPolicy
import com.darmon.app.core.loyalty.PolicyInput
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.remote.dto.LoyaltyPolicyDto
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.repository.SessionInfo
import com.darmon.app.data.sync.SyncSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LoyaltyPolicyViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val settings: SyncSettings,
    private val cloud: SupabaseCloudApi,
) : ViewModel() {
    private suspend fun tokenFor(org: String, branch: String, staffId: String): String {
        val session = requireNotNull(auth.currentSession())
        val staff = requireNotNull(session.staff)
        val pharmacy = requireNotNull(session.pharmacy)
        require(staff.isActive && staff.id == staffId && staff.orgId == org && pharmacy.id == branch &&
            pharmacy.orgId == org && PermissionMatrix.canViewDirectorDashboard(staff.role) && settings.orgIdValue() == org)
        return requireNotNull(settings.accessTokenValue()?.takeIf { it.isNotBlank() })
    }

    suspend fun load(org: String, branch: String, staffId: String): LoyaltyPolicyDto? =
        cloud.fetchLoyaltyPolicy(tokenFor(org, branch, staffId), org, branch)

    suspend fun save(org: String, branch: String, staffId: String, scope: String, policy: DiscountPolicy, revision: Long): Long =
        cloud.setLoyaltyPolicy(tokenFor(org, branch, staffId), branch, scope, policy, revision)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoyaltyPolicyScreen(session: SessionInfo?, onBack: () -> Unit, vm: LoyaltyPolicyViewModel = hiltViewModel()) {
    val staff = session?.staff
    val pharmacy = session?.pharmacy
    val allowed = staff != null && pharmacy != null && staff.isActive && staff.orgId == pharmacy.orgId &&
        PermissionMatrix.canViewDirectorDashboard(staff.role)
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.loyalty_settings_title)) },
        navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } }) }) { padding ->
        if (!allowed || staff == null || pharmacy == null) {
            Text(stringResource(R.string.expense_no_access), modifier = Modifier.padding(padding).padding(16.dp))
        } else {
            // Смена сотрудника/аптеки уничтожает состояние и отменяет запросы прежнего экрана.
            key(staff.id, pharmacy.id, staff.orgId) {
                LoyaltyPolicyEditor(staff.orgId, pharmacy.id, pharmacy.name, staff.id, vm, Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun LoyaltyPolicyEditor(org: String, branch: String, branchName: String, staffId: String,
    vm: LoyaltyPolicyViewModel, modifier: Modifier = Modifier) {
    var scope by remember { mutableStateOf("branch") }
    var mode by remember { mutableStateOf("fixed") }
    var percent by remember { mutableStateOf("0") }
    var tiers by remember { mutableStateOf("") }
    var revision by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val failureText = stringResource(R.string.loyalty_load_failure)
    val invalidText = stringResource(R.string.loyalty_invalid)
    val saveFailureText = stringResource(R.string.loyalty_save_failure)
    val savedText = stringResource(R.string.loyalty_saved)
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(org, branch, staffId, refresh) {
        loaded = false; busy = true; message = null
        try {
            val row = vm.load(org, branch, staffId)
            if (row == null) {
                revision = 0; scope = "branch"; mode = "fixed"; percent = "0"; tiers = ""
            } else {
                val policy = row.checkedPolicy(org, branch)
                revision = row.revision; scope = row.defaultScope
                when (policy) {
                    is DiscountPolicy.Fixed -> { mode = "fixed"; percent = PolicyInput.formatPercent(policy.basisPoints); tiers = "" }
                    is DiscountPolicy.Tiered -> { mode = "tiered"; percent = "0"; tiers = PolicyInput.formatTiers(policy.tiers) }
                }
            }
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = failureText
        } finally {
            busy = false
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.loyalty_not_active), color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.expense_branch, branchName), style = MaterialTheme.typography.titleMedium)
        if (busy && !loaded) CircularProgressIndicator()
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!loaded) {
            OutlinedButton(enabled = !busy, onClick = { refresh++ }) { Text(stringResource(R.string.loyalty_reload)) }
        } else {
            Text(stringResource(R.string.loyalty_scope_title), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(enabled = !busy, selected = scope == "branch", onClick = { scope = "branch" }, label = { Text(stringResource(R.string.loyalty_scope_branch)) })
                FilterChip(enabled = !busy, selected = scope == "network", onClick = { scope = "network" }, label = { Text(stringResource(R.string.loyalty_scope_network)) })
            }
            Text(stringResource(R.string.loyalty_scope_hint), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.loyalty_mode_title), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(enabled = !busy, selected = mode == "fixed", onClick = { mode = "fixed" }, label = { Text(stringResource(R.string.loyalty_fixed)) })
                FilterChip(enabled = !busy, selected = mode == "tiered", onClick = { mode = "tiered" }, label = { Text(stringResource(R.string.loyalty_tiered)) })
            }
            if (mode == "fixed") {
                OutlinedTextField(value = percent, onValueChange = { percent = it }, enabled = !busy,
                    label = { Text(stringResource(R.string.loyalty_percent)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            } else {
                OutlinedTextField(value = tiers, onValueChange = { tiers = it }, enabled = !busy,
                    label = { Text(stringResource(R.string.loyalty_tiers)) },
                    supportingText = { Text(stringResource(R.string.loyalty_tiers_hint)) }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            }
            Button(enabled = !busy, onClick = {
                val policy = try {
                    if (mode == "fixed") DiscountPolicy.Fixed(PolicyInput.percentToBasisPoints(percent))
                    else DiscountPolicy.Tiered(PolicyInput.parseTiers(tiers))
                } catch (_: IllegalArgumentException) {
                    message = invalidText; null
                } catch (_: ArithmeticException) {
                    message = invalidText; null
                }
                if (policy != null) {
                    busy = true; message = null
                    coroutineScope.launch {
                        try {
                            revision = vm.save(org, branch, staffId, scope, policy, revision)
                            message = savedText
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            message = saveFailureText
                        } finally {
                            busy = false
                        }
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_save)) }
            OutlinedButton(enabled = !busy, onClick = { refresh++ }) { Text(stringResource(R.string.loyalty_reload)) }
        }
    }
}
