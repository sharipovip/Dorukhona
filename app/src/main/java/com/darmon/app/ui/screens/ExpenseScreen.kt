package com.darmon.app.ui.screens

import com.darmon.app.ui.components.keyboardAwareField

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.darmon.app.R
import com.darmon.app.BuildConfig
import com.darmon.app.core.AppStrings
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.core.expenses.ExpenseMath
import com.darmon.app.core.expenses.ExpenseCategoryOptions
import com.darmon.app.core.expenses.ExpenseClassification
import com.darmon.app.core.expenses.ExpensePeriod
import com.darmon.app.core.expenses.ExpenseSummary
import com.darmon.app.core.expenses.ExpenseSummaryInput
import com.darmon.app.core.expenses.formatExpenseMinor
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.dao.ExpenseDao
import com.darmon.app.data.local.dao.ExpenseCategoryDao
import com.darmon.app.data.local.dao.ElectricitySettingsDao
import com.darmon.app.data.local.entity.ExpenseEntity
import com.darmon.app.data.local.entity.ExpenseCategoryEntity
import com.darmon.app.data.local.entity.ElectricitySettingsEntity
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.sync.ExpenseSyncCoordinator
import com.darmon.app.data.sync.ExpensePullCoordinator
import com.darmon.app.data.sync.ExpenseCatalogSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExpenseViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val dao: ExpenseDao,
    private val categoryDao: ExpenseCategoryDao,
    private val electricitySettingsDao: ElectricitySettingsDao,
    private val database: AppDatabase,
    private val expenseSend: ExpenseSyncCoordinator,
    private val expensePull: ExpensePullCoordinator,
    private val catalogSync: ExpenseCatalogSyncCoordinator,
) : ViewModel() {
    val session = auth.sessionFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val rows = auth.sessionFlow.flatMapLatest { session ->
        val staff = session.staff
        val pharmacy = session.pharmacy
        if (staff == null || !staff.isActive || pharmacy == null || staff.orgId != pharmacy.orgId ||
            !PermissionMatrix.canViewDirectorDashboard(staff.role)) flowOf(emptyList())
        else dao.observe(staff.orgId, pharmacy.id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val savedCategoryNames = auth.sessionFlow.flatMapLatest { current ->
        val staff = current.staff
        val pharmacy = current.pharmacy
        if (staff == null || !staff.isActive || pharmacy == null || staff.orgId != pharmacy.orgId ||
            !PermissionMatrix.canViewDirectorDashboard(staff.role)) flowOf(emptyList())
        else categoryDao.observeActiveNames(staff.orgId, pharmacy.id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val categoryCatalog = auth.sessionFlow.flatMapLatest { current ->
        val staff = current.staff
        val pharmacy = current.pharmacy
        if (staff == null || !staff.isActive || pharmacy == null || staff.orgId != pharmacy.orgId ||
            !PermissionMatrix.canViewDirectorDashboard(staff.role)) flowOf(emptyList())
        else categoryDao.observeAll(staff.orgId, pharmacy.id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val electricitySettings = auth.sessionFlow.flatMapLatest { current ->
        val staff = current.staff
        val pharmacy = current.pharmacy
        if (staff == null || !staff.isActive || pharmacy == null || staff.orgId != pharmacy.orgId ||
            !PermissionMatrix.canViewDirectorDashboard(staff.role)) flowOf(null)
        else electricitySettingsDao.observe(staff.orgId, pharmacy.id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing = _syncing.asStateFlow()
    private val _syncMessage = MutableStateFlow<ExpenseSyncMessage?>(null)
    val syncMessage = _syncMessage.asStateFlow()
    private val _catalogSyncing = MutableStateFlow(false)
    val catalogSyncing = _catalogSyncing.asStateFlow()
    private val _catalogSyncMessage = MutableStateFlow<ExpenseCatalogSyncMessage?>(null)
    val catalogSyncMessage = _catalogSyncMessage.asStateFlow()
    private val catalogSyncMutex = kotlinx.coroutines.sync.Mutex()

    fun syncCatalog(expectedStaffId: String, expectedPharmacyId: String) {
        viewModelScope.launch { attemptCatalogSync(expectedStaffId, expectedPharmacyId) }
    }

    private suspend fun attemptCatalogSync(expectedStaffId: String, expectedPharmacyId: String) =
        catalogSyncMutex.withLock {
            _catalogSyncing.value = true
            _catalogSyncMessage.value = null
            try {
                val result = catalogSync.sync(expectedStaffId, expectedPharmacyId)
                _catalogSyncMessage.value = if (result.blocked) {
                    ExpenseCatalogSyncMessage(expectedStaffId, expectedPharmacyId, AppStrings.get(R.string.expense_catalog_sync_blocked))
                } else {
                    ExpenseCatalogSyncMessage(expectedStaffId, expectedPharmacyId,
                        AppStrings.get(R.string.expense_catalog_sync_done, result.categoriesSent, result.settingsSent,
                            result.categoriesPulled, result.settingsPulled))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _catalogSyncMessage.value = ExpenseCatalogSyncMessage(expectedStaffId, expectedPharmacyId,
                    AppStrings.get(R.string.expense_catalog_sync_failed))
            } finally {
                _catalogSyncing.value = false
            }
        }

    private suspend fun requireActiveDirectorScope(expectedStaffId: String, expectedPharmacyId: String): String {
        val current = auth.sessionFlow.first()
        val staff = requireNotNull(current.staff)
        val pharmacy = requireNotNull(current.pharmacy)
        require(staff.isActive && staff.id == expectedStaffId && pharmacy.id == expectedPharmacyId &&
            staff.orgId == pharmacy.orgId && PermissionMatrix.canViewDirectorDashboard(staff.role))
        return staff.orgId
    }

    suspend fun addCategory(expectedStaffId: String, expectedPharmacyId: String, rawName: String): Boolean {
        val orgId = requireActiveDirectorScope(expectedStaffId, expectedPharmacyId)
        val name = rawName.trim()
        require(name.isNotEmpty() && name.length <= 100)
        val normalized = name.lowercase(Locale.ROOT)
        val now = System.currentTimeMillis()
        val inserted = categoryDao.insertIfMissing(
            ExpenseCategoryEntity(UUID.randomUUID().toString(), orgId, expectedPharmacyId,
                name, normalized, expectedStaffId, now, isActive = true, updatedAt = now),
        )
        if (inserted != -1L) {
            syncCatalog(expectedStaffId, expectedPharmacyId)
            return true
        }
        // Re-adding an archived name restores it; an active duplicate is rejected.
        val restored = categoryDao.restoreByName(orgId, expectedPharmacyId, normalized, now) == 1
        if (restored) syncCatalog(expectedStaffId, expectedPharmacyId)
        return restored
    }

    suspend fun renameCategory(expectedStaffId: String, expectedPharmacyId: String, id: String, rawName: String): Boolean {
        val orgId = requireActiveDirectorScope(expectedStaffId, expectedPharmacyId)
        val name = rawName.trim()
        require(name.isNotEmpty() && name.length <= 100)
        val changed = categoryDao.rename(id, orgId, expectedPharmacyId, name, name.lowercase(Locale.ROOT), System.currentTimeMillis()) == 1
        if (changed) syncCatalog(expectedStaffId, expectedPharmacyId)
        return changed
    }

    suspend fun archiveCategory(expectedStaffId: String, expectedPharmacyId: String, id: String): Boolean {
        val orgId = requireActiveDirectorScope(expectedStaffId, expectedPharmacyId)
        val changed = categoryDao.archive(id, orgId, expectedPharmacyId, System.currentTimeMillis()) == 1
        if (changed) syncCatalog(expectedStaffId, expectedPharmacyId)
        return changed
    }

    suspend fun restoreCategory(expectedStaffId: String, expectedPharmacyId: String, id: String): Boolean {
        val orgId = requireActiveDirectorScope(expectedStaffId, expectedPharmacyId)
        val changed = categoryDao.restore(id, orgId, expectedPharmacyId, System.currentTimeMillis()) == 1
        if (changed) syncCatalog(expectedStaffId, expectedPharmacyId)
        return changed
    }

    suspend fun saveElectricityTariff(expectedStaffId: String, expectedPharmacyId: String, tariff: String) {
        val orgId = requireActiveDirectorScope(expectedStaffId, expectedPharmacyId)
        val clean = tariff.trim()
        require(ExpenseMath.isValidElectricityTariff(clean))
        electricitySettingsDao.save(
            ElectricitySettingsEntity(orgId, expectedPharmacyId, clean, expectedStaffId, System.currentTimeMillis()),
        )
        syncCatalog(expectedStaffId, expectedPharmacyId)
    }

    fun syncExperimental(staffId: String, pharmacyId: String) {
        if (!BuildConfig.DEBUG || _syncing.value || staffId.isBlank() || pharmacyId.isBlank()) return
        _syncing.value = true
        _syncMessage.value = null
        viewModelScope.launch {
            try {
                val sent = expenseSend.sendPending(staffId, pharmacyId)
                if (sent.blocked || sent.failed > 0) {
                    _syncMessage.value = ExpenseSyncMessage(staffId, pharmacyId,
                        AppStrings.get(R.string.expense_sync_send_failed, sent.sent, sent.failed))
                    return@launch
                }
                val received = expensePull.pullActivePharmacy(staffId, pharmacyId)
                val resource = if (received.blocked || !received.completed || received.conflicts > 0)
                    R.string.expense_sync_partial else R.string.expense_sync_done
                _syncMessage.value = ExpenseSyncMessage(staffId, pharmacyId,
                    AppStrings.get(resource, sent.sent, received.added, received.conflicts))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _syncMessage.value = ExpenseSyncMessage(staffId, pharmacyId, AppStrings.get(R.string.expense_sync_failed))
            } finally { _syncing.value = false }
        }
    }

    fun save(
        expectedPharmacyId: String,
        expectedStaffId: String,
        category: String,
        persistAsCustomCategory: Boolean,
        note: String,
        amount: String,
        kwh: String,
        tariff: String,
        electricity: Boolean,
        kind: ExpenseClassification,
        period: String,
        onSuccess: () -> Unit,
    ) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                val s = auth.sessionFlow.first()
                val staff = requireNotNull(s.staff)
                val pharmacy = requireNotNull(s.pharmacy)
                require(staff.isActive && staff.id == expectedStaffId && staff.orgId == pharmacy.orgId && pharmacy.id == expectedPharmacyId && PermissionMatrix.canViewDirectorDashboard(staff.role))
                require(category.trim().isNotEmpty() && category.length <= 100 && note.length <= 500)
                val minor = if (electricity) ExpenseMath.electricityMinor(kwh, tariff) else ExpenseMath.amountMinor(amount)
                require(minor > 0)
                val cleanCategory = category.trim()
                val timestamp = System.currentTimeMillis()
                val expense = ExpenseEntity(
                    UUID.randomUUID().toString(), staff.orgId, pharmacy.id, staff.id,
                    cleanCategory, note.trim(), minor, timestamp,
                    kwh.trim().takeIf { electricity }, tariff.trim().takeIf { electricity },
                    cashFlowKind = kind.code,
                    periodMonth = ExpensePeriod.parseOrNull(period),
                )
                database.withTransaction {
                    dao.insert(expense)
                    if (persistAsCustomCategory) {
                        categoryDao.insertIfMissing(
                            ExpenseCategoryEntity(
                                id = UUID.randomUUID().toString(),
                                orgId = staff.orgId,
                                pharmacyId = pharmacy.id,
                                name = cleanCategory,
                                normalizedName = cleanCategory.lowercase(Locale.ROOT),
                                createdBy = staff.id,
                                createdAt = timestamp,
                            ),
                        )
                    }
                }
                _message.value = AppStrings.get(R.string.expense_saved_local)
                if (persistAsCustomCategory) syncCatalog(expectedStaffId, expectedPharmacyId)
                onSuccess()
            } catch (_: IllegalArgumentException) {
                _message.value = AppStrings.get(R.string.expense_invalid)
            } catch (_: ArithmeticException) {
                _message.value = AppStrings.get(R.string.expense_invalid)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _message.value = AppStrings.get(R.string.expense_save_error)
            } finally { _saving.value = false }
        }
    }
}

data class ExpenseSyncMessage(val staffId: String, val pharmacyId: String, val text: String)
data class ExpenseCatalogSyncMessage(val staffId: String, val pharmacyId: String, val text: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseScreen(onBack: () -> Unit, vm: ExpenseViewModel = hiltViewModel()) {
    val session by vm.session.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val savedCategoryNames by vm.savedCategoryNames.collectAsStateWithLifecycle()
    val categoryCatalog by vm.categoryCatalog.collectAsStateWithLifecycle()
    val electricitySettings by vm.electricitySettings.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val syncMessage by vm.syncMessage.collectAsStateWithLifecycle()
    val catalogSyncing by vm.catalogSyncing.collectAsStateWithLifecycle()
    val catalogSyncMessage by vm.catalogSyncMessage.collectAsStateWithLifecycle()
    var category by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf("") }
    var note by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf("") }
    var amount by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf("") }
    var kwh by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf("") }
    var tariff by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf(electricitySettings?.tariffText.orEmpty()) }
    var settingsDialogOpen by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf(false) }
    LaunchedEffect(electricitySettings?.tariffText) {
        if (tariff.isBlank() && !electricitySettings?.tariffText.isNullOrBlank()) {
            tariff = electricitySettings?.tariffText.orEmpty()
        }
    }
    var electricity by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf(false) }
    var period by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf("") }
    var kind by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf<ExpenseClassification?>(null) }
    val kindLabels = mapOf(
        ExpenseClassification.OPERATING to stringResource(R.string.expense_kind_operating),
        ExpenseClassification.LOAN_INTEREST to stringResource(R.string.expense_kind_interest),
        ExpenseClassification.PRINCIPAL_REPAYMENT to stringResource(R.string.expense_kind_principal),
        ExpenseClassification.BORROWING_RECEIVED to stringResource(R.string.expense_kind_borrowed),
        ExpenseClassification.DEBT_REPAYMENT to stringResource(R.string.expense_kind_debt_payment),
        ExpenseClassification.DEBT_RECEIVED to stringResource(R.string.expense_kind_debt_received),
    )
    val categories = listOf(R.string.expense_electricity, R.string.expense_water, R.string.expense_rent, R.string.expense_tax, R.string.expense_delivery, R.string.expense_credit, R.string.expense_debt, R.string.expense_other)
    val categoryNames = categories.map { stringResource(it) }
    val archivedNames = remember(categoryCatalog) {
        categoryCatalog.filterNot { it.isActive }.map { it.normalizedName }.toSet()
    }
    val visibleHistoryLabels = remember(rows, archivedNames) {
        rows.map { it.category }.filterNot { it.trim().lowercase(Locale.ROOT) in archivedNames }
    }
    val categoryOptions = remember(categoryNames, savedCategoryNames, visibleHistoryLabels) {
        ExpenseCategoryOptions.build(
            builtInLabels = categoryNames,
            previouslyUsedLabels = savedCategoryNames + visibleHistoryLabels,
            electricityLabel = categoryNames.firstOrNull().orEmpty(),
        )
    }
    var filterMonth by remember(session?.staff?.id, session?.pharmacy?.id) { mutableStateOf("") }
    val filterValid = remember(filterMonth) { runCatching { ExpensePeriod.parseOrNull(filterMonth) }.isSuccess }
    val filteredRows = remember(rows, filterMonth, filterValid) {
        if (!filterValid) emptyList() else {
            val selected = filterMonth.trim()
            if (selected.isEmpty()) rows else rows.filter { it.periodMonth == selected }
        }
    }
    val summary = remember(filteredRows) {
        ExpenseSummary.calculate(filteredRows.map { ExpenseSummaryInput(it.cashFlowKind, it.amountMinor) })
    }
    val allowed = session?.staff?.isActive == true && PermissionMatrix.canViewDirectorDashboard(session?.staff?.role) &&
        session?.pharmacy != null && session?.staff?.orgId == session?.pharmacy?.orgId
    LaunchedEffect(session?.staff?.id, session?.pharmacy?.id, allowed) {
        if (allowed) vm.syncCatalog(session?.staff?.id.orEmpty(), session?.pharmacy?.id.orEmpty())
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.expense_title)) },
        navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } }) }) { padding ->
        if (!allowed) {
            Text(stringResource(R.string.expense_no_access), modifier = Modifier.padding(padding).padding(16.dp))
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text(stringResource(if (BuildConfig.DEBUG) R.string.expense_sync_debug_warning else R.string.expense_local_warning), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (BuildConfig.DEBUG) {
                    val ownPending = rows.count { it.syncStatus == "pending" && it.createdBy == session?.staff?.id }
                    val otherPending = rows.count { it.syncStatus == "pending" && it.createdBy != session?.staff?.id }
                    item { Text(stringResource(R.string.expense_sync_queue, ownPending, otherPending), style = MaterialTheme.typography.bodySmall) }
                    item { Button(enabled = !syncing, onClick = { vm.syncExperimental(session?.staff?.id.orEmpty(), session?.pharmacy?.id.orEmpty()) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(if (syncing) R.string.expense_sync_running else R.string.expense_sync_button)) } }
                    if (syncMessage?.staffId == session?.staff?.id && syncMessage?.pharmacyId == session?.pharmacy?.id) {
                        item { Text(syncMessage?.text.orEmpty(), style = MaterialTheme.typography.bodySmall) }
                    }
                }
                item { Text(stringResource(R.string.expense_branch, session?.pharmacy?.name.orEmpty()), style = MaterialTheme.typography.titleMedium) }
                item {
                    OutlinedButton(onClick = { settingsDialogOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.expense_settings_button))
                    }
                }
                if (catalogSyncing) item { Text(stringResource(R.string.expense_catalog_syncing), style = MaterialTheme.typography.bodySmall) }
                if (catalogSyncMessage?.staffId == session?.staff?.id && catalogSyncMessage?.pharmacyId == session?.pharmacy?.id) {
                    item { Text(catalogSyncMessage?.text.orEmpty(), style = MaterialTheme.typography.bodySmall) }
                }
                item { Text(stringResource(R.string.expense_categories_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categoryOptions.forEach { option ->
                            FilterChip(
                                selected = category == option.label,
                                onClick = {
                                    category = option.label
                                    electricity = option.isElectricity
                                    if (option.isElectricity && !electricitySettings?.tariffText.isNullOrBlank()) {
                                        tariff = electricitySettings?.tariffText.orEmpty()
                                    }
                                },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
                item { OutlinedTextField(value = category, onValueChange = { category = it; electricity = false }, label = { Text(stringResource(R.string.expense_category)) }, modifier = Modifier.fillMaxWidth().keyboardAwareField(), singleLine = true) }
                if (electricity) {
                    item { OutlinedTextField(value = kwh, onValueChange = { kwh = it }, label = { Text(stringResource(R.string.expense_kwh)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().keyboardAwareField(), singleLine = true) }
                    item { OutlinedTextField(value = tariff, onValueChange = { tariff = it }, label = { Text(stringResource(R.string.expense_tariff)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().keyboardAwareField(), singleLine = true) }
                    val preview = runCatching { ExpenseMath.electricityMinor(kwh, tariff) }.getOrNull()
                    if (preview != null) item { Text(stringResource(R.string.expense_calculated, Money.format(preview))) }
                } else {
                    item { OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text(stringResource(R.string.expense_amount)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().keyboardAwareField(), singleLine = true) }
                }
                item { Text(stringResource(R.string.expense_kind_heading), style = MaterialTheme.typography.titleSmall) }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ExpenseClassification.entries.forEach { candidate ->
                            FilterChip(selected = kind == candidate, onClick = { kind = candidate },
                                label = { Text(kindLabels.getValue(candidate)) })
                        }
                    }
                }
                item { Text(stringResource(R.string.expense_kind_accounting_note), style = MaterialTheme.typography.bodySmall) }
                item { OutlinedTextField(value = period, onValueChange = { period = it }, label = { Text(stringResource(R.string.expense_period)) }, placeholder = { Text("2026-11") }, modifier = Modifier.fillMaxWidth().keyboardAwareField(), singleLine = true) }
                item { OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text(stringResource(R.string.expense_note)) }, modifier = Modifier.fillMaxWidth().keyboardAwareField()) }
                item {
                    Button(
                        enabled = !saving && kind != null,
                        onClick = {
                            kind?.let { selectedKind ->
                                val selectedOption = categoryOptions.firstOrNull { it.label.equals(category.trim(), ignoreCase = true) }
                                vm.save(
                                    expectedPharmacyId = session?.pharmacy?.id.orEmpty(),
                                    expectedStaffId = session?.staff?.id.orEmpty(),
                                    category = category,
                                    persistAsCustomCategory = selectedOption?.isBuiltIn != true,
                                    note = note,
                                    amount = amount,
                                    kwh = kwh,
                                    tariff = tariff,
                                    electricity = electricity,
                                    kind = selectedKind,
                                    period = period,
                                ) {
                                    category = ""
                                    note = ""
                                    amount = ""
                                    kwh = ""
                                    tariff = ""
                                    electricity = false
                                    kind = null
                                    period = ""
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.action_save)) }
                }
                if (message != null) item { Text(message.orEmpty()) }
                item { HorizontalDivider(); Spacer(Modifier.height(8.dp)); Text(stringResource(R.string.expense_summary_title), style = MaterialTheme.typography.titleMedium) }
                item { OutlinedTextField(value = filterMonth, onValueChange = { filterMonth = it },
                    label = { Text(stringResource(R.string.expense_filter_month)) }, placeholder = { Text("2026-11") },
                    isError = !filterValid, modifier = Modifier.fillMaxWidth().keyboardAwareField(), singleLine = true) }
                if (!filterValid) item { Text(stringResource(R.string.expense_filter_invalid), color = MaterialTheme.colorScheme.error) }
                if (filterValid) {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.expense_summary_note), style = MaterialTheme.typography.bodySmall)
                                @Composable fun summaryRow(label: String, value: java.math.BigInteger) {
                                    Text("$label: ${formatExpenseMinor(value)} ${stringResource(R.string.unit_tjs)}")
                                }
                                summaryRow(kindLabels.getValue(ExpenseClassification.OPERATING), summary.operatingMinor)
                                summaryRow(kindLabels.getValue(ExpenseClassification.LOAN_INTEREST), summary.interestMinor)
                                summaryRow(kindLabels.getValue(ExpenseClassification.PRINCIPAL_REPAYMENT), summary.principalRepaymentMinor)
                                summaryRow(kindLabels.getValue(ExpenseClassification.DEBT_REPAYMENT), summary.debtRepaymentMinor)
                                summaryRow(kindLabels.getValue(ExpenseClassification.BORROWING_RECEIVED), summary.borrowingReceivedMinor)
                                summaryRow(kindLabels.getValue(ExpenseClassification.DEBT_RECEIVED), summary.debtReceivedMinor)
                                summaryRow(stringResource(R.string.expense_kind_unclassified), summary.unclassifiedMinor)
                                if (summary.unclassifiedCount > 0) Text(stringResource(R.string.expense_unclassified_count, summary.unclassifiedCount), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                item { HorizontalDivider(); Spacer(Modifier.height(8.dp)); Text(stringResource(R.string.expense_history), style = MaterialTheme.typography.titleMedium) }
                if (filterValid && filteredRows.isEmpty()) item { Text(stringResource(R.string.expense_empty)) }
                items(filteredRows, key = { it.id }) { row ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(row.category, style = MaterialTheme.typography.titleSmall)
                            val rowKind = ExpenseClassification.fromCode(row.cashFlowKind)
                            Text(rowKind?.let { kindLabels[it] } ?: stringResource(R.string.expense_kind_unclassified), style = MaterialTheme.typography.bodySmall)
                            if (row.periodMonth != null) Text(stringResource(R.string.expense_period_value, row.periodMonth), style = MaterialTheme.typography.bodySmall)
                            Text("${Money.format(row.amountMinor)} ${stringResource(R.string.unit_tjs)}")
                            Text(stringResource(if (row.syncStatus == "synced") R.string.expense_status_synced else R.string.expense_status_pending), style = MaterialTheme.typography.bodySmall)
                            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(row.occurredAt)), style = MaterialTheme.typography.bodySmall)
                            if (row.kwhText != null && row.tariffText != null) Text(stringResource(R.string.expense_energy_detail, row.kwhText, row.tariffText))
                            if (row.note.isNotBlank()) Text(row.note, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (settingsDialogOpen) {
                val staffId = session?.staff?.id.orEmpty()
                val pharmacyId = session?.pharmacy?.id.orEmpty()
                ExpenseSettingsDialog(
                    categories = categoryCatalog,
                    currentTariff = electricitySettings?.tariffText.orEmpty(),
                    onDismiss = { settingsDialogOpen = false },
                    onSaveTariff = { value ->
                        vm.saveElectricityTariff(staffId, pharmacyId, value)
                        tariff = value.trim()
                    },
                    onAddCategory = { vm.addCategory(staffId, pharmacyId, it) },
                    onRenameCategory = { id, name -> vm.renameCategory(staffId, pharmacyId, id, name) },
                    onArchiveCategory = { vm.archiveCategory(staffId, pharmacyId, it) },
                    onRestoreCategory = { vm.restoreCategory(staffId, pharmacyId, it) },
                )
            }
        }
    }
}
