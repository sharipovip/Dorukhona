package com.darmon.app.ui.dictionary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.entity.TranslationTermEntity
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenLight
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Словарь медицинских терминов каталога (таджикский ↔ русский).
 *
 * «Латинская» часть МНН появляется по мере еженедельного обновления каталога
 * из открытых реестров (Этап Г). Поиск — по обоим языкам сразу, без выхода в сеть.
 */
@HiltViewModel
class DictionaryViewModel @Inject constructor(
    private val catalogDao: CatalogDao,
) : ViewModel() {

    val query: StateFlow<String> get() = _query.asStateFlow()
    private val _query = MutableStateFlow("")

    val loading: StateFlow<Boolean> get() = _loading.asStateFlow()
    private val _loading = MutableStateFlow(true)

    val domain: StateFlow<String?> get() = _domain.asStateFlow()
    private val _domain = MutableStateFlow<String?>(null) // null = все домены

    val items: StateFlow<List<TranslationTermEntity>> get() = _items.asStateFlow()
    private val _items = MutableStateFlow<List<TranslationTermEntity>>(emptyList())

    val domains: StateFlow<List<String>> get() = _domains.asStateFlow()
    private val _domains = MutableStateFlow<List<String>>(emptyList())

    private var all: List<TranslationTermEntity> = emptyList()

    init {
        viewModelScope.launch {
            all = runCatching { catalogDao.allTerms() }.getOrDefault(emptyList())
            _domains.value = all.map { it.domain }.distinct().sorted()
            applyFilter()
            _loading.value = false
        }
    }

    fun onQueryChange(q: String) {
        _query.value = q
        applyFilter()
    }

    fun onDomainChange(d: String?) {
        _domain.value = d
        applyFilter()
    }

    private fun applyFilter() {
        val norm = _query.value.trim().lowercase()
        val dom = _domain.value
        _items.value = all.asSequence()
            .filter { dom == null || it.domain == dom }
            .filter { term ->
                if (norm.isBlank()) true
                else term.termTg.lowercase().contains(norm) ||
                    (term.termRu?.lowercase()?.contains(norm) == true) ||
                    term.domain.lowercase().contains(norm)
            }
            .toList()
    }
}

@Composable
private fun domainLabel(domain: String): String = when (domain) {
    "ingredient" -> stringResource(R.string.dictionary_mnn_term)
    "dosage_form" -> stringResource(R.string.dictionary_dosage_form)
    else -> domain
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DictionaryScreen(
    onBack: () -> Unit,
    viewModel: DictionaryViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val domain by viewModel.domain.collectAsStateWithLifecycle()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val domains by viewModel.domains.collectAsStateWithLifecycle()
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()
    val isTajik = lang == AppLocale.TAJIK

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(BrandGreenLight),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.MenuBook, contentDescription = null, tint = BrandGreenDark, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.dictionary_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        bottomBar = {
            Text(
                text = stringResource(R.string.dictionary_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::onQueryChange,
                placeholder = { Text(stringResource(R.string.dictionary_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onQueryChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = null)
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )

            if (domains.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(
                        onClick = { viewModel.onDomainChange(null) },
                        label = { Text(stringResource(R.string.dictionary_all)) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = if (domain == null) BrandGreenLight else MaterialTheme.colorScheme.surface,
                        ),
                    )
                    domains.forEach { d ->
                        val selected = domain == d
                        AssistChip(
                            onClick = { viewModel.onDomainChange(if (selected) null else d) },
                            label = { Text(domainLabel(d)) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = if (selected) BrandGreenLight else MaterialTheme.colorScheme.surface,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))

            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                items.isEmpty() -> Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.dictionary_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.id }) { term ->
                        TermCard(term = term, lang = lang)
                    }
                }
            }
        }
    }
}

@Composable
private fun TermCard(term: TranslationTermEntity, lang: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                val primary = if (lang == AppLocale.RUSSIAN) term.termRu?.takeIf { it.isNotBlank() } ?: term.termTg else term.termTg
                val secondary = if (lang == AppLocale.RUSSIAN) term.termTg else term.termRu
                Text(
                    text = primary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                secondary?.let { ru ->
                    if (ru.isNotBlank() && !ru.equals(primary, ignoreCase = true)) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = ru,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = AccentBlue.copy(alpha = 0.12f),
            ) {
                Text(
                    text = domainLabel(term.domain),
                    color = AccentBlue,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
