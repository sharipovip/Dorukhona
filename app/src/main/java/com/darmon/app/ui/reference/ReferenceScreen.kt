package com.darmon.app.ui.reference

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.ui.components.CompactSearchField
import com.darmon.app.core.AppLocale
import com.darmon.app.core.DrugText
import com.darmon.app.core.favorites.FavoritesStore
import com.darmon.app.core.localizedDescription
import com.darmon.app.core.localizedForm
import com.darmon.app.core.localizedIngredient
import com.darmon.app.core.primaryName
import com.darmon.app.core.secondaryName
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.ui.pos.BarcodeScannerDialog
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenVibrant
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Сколько строк справочника поднимаем за раз. С запасом больше текущего
 * каталога (1201): раньше здесь стояло 400, и две трети препаратов просто
 * не попадали в список — их можно было найти только поиском.
 */
private const val REFERENCE_CATALOG_LIMIT = 5000

/**
 * Универсальный режим «Справочник» — без регистрации и без аккаунта.
 *
 * Данные читаются из локального catalog.db (офлайн-first), поэтому человеку
 * в аптеке, посетителю или новичку справочник доступен всегда: поиск,
 * аналоги, дозировки, сравнение препаратов, штрихкод, избранное.
 * Избранное хранится в SharedPreferences — никаких миграций БД.
 */
@HiltViewModel
class ReferenceViewModel @Inject constructor(
    private val catalogDao: CatalogDao,
    private val favoritesStore: FavoritesStore,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private fun text(id: Int, vararg args: Any): String =
        AppLocale.contextFor(appContext, AppLocale.current(appContext)).getString(id, *args)

    val query: StateFlow<String> get() = _query.asStateFlow()
    private val _query = MutableStateFlow("")

    val items: StateFlow<List<MedicineEntity>> get() = _items.asStateFlow()
    private val _items = MutableStateFlow<List<MedicineEntity>>(emptyList())

    val loading: StateFlow<Boolean> get() = _loading.asStateFlow()
    private val _loading = MutableStateFlow(true)

    val message: StateFlow<String?> get() = _message.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)

    val favorites: StateFlow<Set<String>> get() = _favorites.asStateFlow()
    private val _favorites = MutableStateFlow(favoritesStore.ids())

    val favoriteItems: StateFlow<List<MedicineEntity>> get() = _favoriteItems.asStateFlow()
    private val _favoriteItems = MutableStateFlow<List<MedicineEntity>>(emptyList())

    val compareIds: StateFlow<List<String>> get() = _compareIds.asStateFlow()
    private val _compareIds = MutableStateFlow<List<String>>(emptyList())

    val compareItems: StateFlow<List<MedicineEntity>> get() = _compareItems.asStateFlow()
    private val _compareItems = MutableStateFlow<List<MedicineEntity>>(emptyList())

    val detail: StateFlow<MedicineEntity?> get() = _detail.asStateFlow()
    private val _detail = MutableStateFlow<MedicineEntity?>(null)

    val detailAnalogs: StateFlow<List<MedicineEntity>> get() = _detailAnalogs.asStateFlow()
    private val _detailAnalogs = MutableStateFlow<List<MedicineEntity>>(emptyList())

    init {
        viewModelScope.launch { reloadCatalog() }
        viewModelScope.launch { reloadFavorites() }
    }

    fun onQueryChange(q: String) {
        _query.value = q
        viewModelScope.launch {
            val norm = q.trim().lowercase().replace('ё', 'е')
            _items.value = if (norm.isBlank()) {
                catalogDao.browseAll(REFERENCE_CATALOG_LIMIT)
            } else {
                catalogDao.search(norm, 150)
            }
        }
    }

    fun toggleFavorite(medicine: MedicineEntity) {
        _favorites.value = favoritesStore.toggle(medicine.id)
        viewModelScope.launch { reloadFavorites() }
    }

    fun toggleCompare(medicine: MedicineEntity) {
        val current = _compareIds.value.toMutableList()
        if (current.contains(medicine.id)) {
            current.remove(medicine.id)
            _compareIds.value = current
            _message.value = null
        } else {
            if (current.size >= 5) {
                _message.value = text(R.string.reference_max_5)
                return
            }
            current.add(medicine.id)
            _compareIds.value = current
            _message.value = null
        }
        viewModelScope.launch {
            _compareItems.value = if (_compareIds.value.isEmpty()) emptyList()
            else catalogDao.byIds(_compareIds.value).sortedBy { med -> _compareIds.value.indexOf(med.id) }
        }
    }

    fun openDetail(medicine: MedicineEntity) {
        _detail.value = medicine
        viewModelScope.launch {
            _detailAnalogs.value = medicine.analogGroupId?.let { groupId ->
                catalogDao.analogsByGroup(
                    groupId = groupId,
                    excludeId = medicine.id,
                    ingredient = medicine.activeIngredientTg ?: medicine.activeIngredientRu,
                    dosage = medicine.dosage,
                    limit = 8,
                )
            } ?: emptyList()
        }
    }

    fun closeDetail() {
        _detail.value = null
        _detailAnalogs.value = emptyList()
    }

    fun onBarcodeScanned(code: String) {
        viewModelScope.launch {
            val found = catalogDao.byBarcode(code.trim())
            if (found != null) {
                _message.value = null
                openDetail(found)
            } else {
                _message.value = text(R.string.reference_barcode_not_found, code)
            }
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private suspend fun reloadCatalog() {
        _loading.value = true
        _items.value = catalogDao.browseAll(REFERENCE_CATALOG_LIMIT)
        _loading.value = false
    }

    private suspend fun reloadFavorites() {
        val ids = _favorites.value
        _favoriteItems.value = if (ids.isEmpty()) emptyList()
        else catalogDao.byIds(ids.toList()).sortedBy { it.nameTg }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReferenceScreen(
    onBack: () -> Unit,
    onOpenDictionary: () -> Unit = {},
    viewModel: ReferenceViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val favoriteItems by viewModel.favoriteItems.collectAsStateWithLifecycle()
    val compareItems by viewModel.compareItems.collectAsStateWithLifecycle()
    val compareIds by viewModel.compareIds.collectAsStateWithLifecycle()
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val detailAnalogs by viewModel.detailAnalogs.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showScanner by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = androidx.compose.ui.res.stringResource(R.string.reference_title),
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = androidx.compose.ui.res.stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = onOpenDictionary) {
                        Icon(Icons.Filled.MenuBook, contentDescription = androidx.compose.ui.res.stringResource(R.string.reference_dictionary))
                    }
                },
            )
        },
        bottomBar = {
            Text(
                text = androidx.compose.ui.res.stringResource(R.string.reference_disclaimer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            CompactSearchField(
                value = query,
                onValueChange = viewModel::onQueryChange,
                placeholder = androidx.compose.ui.res.stringResource(R.string.reference_search_hint),
                onScan = { showScanner = true },
                scanDescription = androidx.compose.ui.res.stringResource(R.string.reference_scan_barcode),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )

            if (message != null) {
                Text(
                    text = message!!,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 },
                    text = { Text(androidx.compose.ui.res.stringResource(R.string.reference_tab_catalog)) })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 },
                    text = { Text(androidx.compose.ui.res.stringResource(R.string.reference_tab_favorites)) })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 },
                    text = { Text(androidx.compose.ui.res.stringResource(R.string.reference_tab_compare) + " (${compareItems.size})") })
            }

            when (selectedTab) {
                0 -> CatalogList(
                    items = items,
                    lang = lang,
                    loading = loading,
                    favorites = favorites,
                    compareIds = compareIds,
                    onOpen = viewModel::openDetail,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onToggleCompare = viewModel::toggleCompare,
                )
                1 -> CatalogList(
                    items = favoriteItems,
                    lang = lang,
                    loading = false,
                    favorites = favorites,
                    compareIds = compareIds,
                    onOpen = viewModel::openDetail,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onToggleCompare = viewModel::toggleCompare,
                    emptyText = androidx.compose.ui.res.stringResource(R.string.reference_favorites_empty),
                )
                2 -> ComparePane(items = compareItems, lang = lang)
            }
        }
    }

    if (showScanner) {
        BarcodeScannerDialog(
            onResult = { code ->
                showScanner = false
                viewModel.onBarcodeScanned(code)
            },
            onDismiss = { showScanner = false },
        )
    }

    val currentDetail = detail
    if (currentDetail != null) {
        MedicineDetailDialog(
            medicine = currentDetail,
            analogs = detailAnalogs,
            lang = lang,
            isFavorite = favorites.contains(currentDetail.id),
            inCompare = compareIds.contains(currentDetail.id),
            onToggleFavorite = { viewModel.toggleFavorite(currentDetail) },
            onToggleCompare = { viewModel.toggleCompare(currentDetail) },
            onOpenAnalog = viewModel::openDetail,
            onDismiss = viewModel::closeDetail,
        )
    }
}

@Composable
private fun CatalogList(
    items: List<MedicineEntity>,
    lang: String,
    loading: Boolean,
    favorites: Set<String>,
    compareIds: List<String>,
    onOpen: (MedicineEntity) -> Unit,
    onToggleFavorite: (MedicineEntity) -> Unit,
    onToggleCompare: (MedicineEntity) -> Unit,
    emptyText: String? = null,
) {
    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = emptyText ?: androidx.compose.ui.res.stringResource(R.string.reference_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(28.dp),
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp),
    ) {
        items(items, key = { it.id }) { medicine ->
            MedicineRow(
                medicine = medicine,
                lang = lang,
                isFavorite = favorites.contains(medicine.id),
                inCompare = compareIds.contains(medicine.id),
                onClick = { onOpen(medicine) },
                onToggleFavorite = { onToggleFavorite(medicine) },
                onToggleCompare = { onToggleCompare(medicine) },
            )
        }
    }
}

@Composable
private fun MedicineRow(
    medicine: MedicineEntity,
    lang: String,
    isFavorite: Boolean,
    inCompare: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleCompare: () -> Unit,
) {
    val primary = medicine.primaryName(lang) + (DrugText.shortDose(medicine.dosage)?.let { " · $it" } ?: "")
    // Без подписи «МНН:» и двоеточий: в плотном списке это лишний шум.
    val subtitle = listOfNotNull(
        medicine.localizedIngredient(lang) ?: medicine.secondaryName(lang),
        medicine.localizedForm(lang),
    ).filter { it.isNotBlank() }.distinct().joinToString(" · ")

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(BrandGreen.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = medicine.primaryName(lang).take(1).uppercase(),
                    color = BrandGreenDark,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = primary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (medicine.isPrescription) {
                Text(
                    text = stringResource(R.string.reference_rx),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = stringResource(R.string.pos_favorites),
                    tint = if (isFavorite) Color(0xFFE7A614) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onToggleCompare, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Filled.CompareArrows,
                    contentDescription = stringResource(R.string.reference_tab_compare),
                    tint = if (inCompare) BrandGreenVibrant else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun MedicineDetailDialog(
    medicine: MedicineEntity,
    analogs: List<MedicineEntity>,
    lang: String,
    isFavorite: Boolean,
    inCompare: Boolean,
    onToggleFavorite: () -> Unit,
    onToggleCompare: () -> Unit,
    onOpenAnalog: (MedicineEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(BrandGreen.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.LocalPharmacy, contentDescription = null, tint = BrandGreenDark)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(medicine.primaryName(lang), fontWeight = FontWeight.Bold, maxLines = 2)
                    medicine.secondaryName(lang)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = null,
                        tint = if (isFavorite) Color(0xFFE7A614) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                DetailLine(stringResource(R.string.reference_detail_ingredient), medicine.localizedIngredient(lang))
                DetailLine(
                    stringResource(R.string.reference_detail_form_dosage),
                    DrugText.formAndDose(medicine.localizedForm(lang), medicine.dosage),
                )
                DetailLine(stringResource(R.string.reference_detail_manufacturer), listOfNotNull(medicine.manufacturer, medicine.country).joinToString(" · "))
                DetailLine(stringResource(R.string.reference_detail_barcode), medicine.barcode)
                DetailLine(stringResource(R.string.reference_detail_registry), medicine.registryNumber)
                if (medicine.isPrescription) {
                    Text(stringResource(R.string.reference_rx_notice), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                }
                medicine.localizedDescription(lang)?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(6.dp))
                }
                if (analogs.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.reference_analogs), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        analogs.forEach { analog ->
                            AssistChip(
                                onClick = { onOpenAnalog(analog) },
                                label = { Text(analog.primaryName(lang) + (analog.dosage?.let { " · $it" } ?: "")) },
                                modifier = Modifier.padding(end = 6.dp),
                                colors = AssistChipDefaults.assistChipColors(labelColor = BrandGreenDark),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onToggleCompare) {
                Icon(Icons.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (inCompare) stringResource(R.string.reference_remove_compare) else stringResource(R.string.reference_compare_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(
            text = "$label:",
            modifier = Modifier.weight(0.42f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, modifier = Modifier.weight(0.58f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ComparePane(items: List<MedicineEntity>, lang: String) {
    if (items.size < 2) {
        Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
            Text(
                text = androidx.compose.ui.res.stringResource(R.string.reference_compare_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val sameIngredient = items.windowed(2).all { (a, b) ->
        !a.activeIngredientTg.isNullOrBlank() && a.activeIngredientTg == b.activeIngredientTg
    }
    val sameGroup = items.windowed(2).all { (a, b) ->
        !a.analogGroupId.isNullOrBlank() && a.analogGroupId == b.analogGroupId
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        if (sameIngredient) {
            VerdictBanner(stringResource(R.string.reference_equiv_same), ok = true)
            Spacer(Modifier.height(8.dp))
        } else if (sameGroup) {
            VerdictBanner(stringResource(R.string.reference_equiv_group), ok = true)
            Spacer(Modifier.height(8.dp))
        } else {
            VerdictBanner(stringResource(R.string.reference_equiv_different), ok = false)
            Spacer(Modifier.height(8.dp))
        }

        CompareRow(label = stringResource(R.string.reference_row_medicine), cells = items.map { it.primaryName(lang) + (it.dosage?.let { d -> " ($d)" } ?: "") }, bold = true)
        CompareRow(label = stringResource(R.string.reference_row_mnn), cells = items.map { it.localizedIngredient(lang) ?: "—" })
        CompareRow(label = stringResource(R.string.reference_row_form), cells = items.map { it.localizedForm(lang) ?: "—" })
        CompareRow(label = stringResource(R.string.reference_row_dosage), cells = items.map { DrugText.readable(it.dosage, 2) ?: "—" })
        CompareRow(label = stringResource(R.string.reference_row_manufacturer), cells = items.map { listOfNotNull(it.manufacturer, it.country).joinToString(" · ").ifBlank { "—" } })
        CompareRow(label = stringResource(R.string.reference_row_rx), cells = items.map { if (it.isPrescription) stringResource(R.string.reference_yes) else stringResource(R.string.reference_no) })
        CompareRow(label = stringResource(R.string.reference_row_barcode), cells = items.map { it.barcode ?: "—" })
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun VerdictBanner(text: String, ok: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (ok) Color(0xFFDCFCE7) else Color(0xFFFEE2E2))
            .padding(12.dp),
    ) {
        Text(
            text = text,
            fontWeight = FontWeight.SemiBold,
            color = if (ok) Color(0xFF166534) else Color(0xFF991B1B),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun CompareRow(
    label: String,
    cells: List<String>,
    bold: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            cells.forEach { cell ->
                Text(
                    text = cell,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    fontSize = 13.sp,
                    fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
