package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.imePadding

import com.darmon.app.ui.components.keyboardAwareField

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.darmon.app.R
import com.darmon.app.core.expenses.ExpenseMath
import com.darmon.app.data.local.entity.ExpenseCategoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private suspend fun <T> runNonCancellation(action: suspend () -> T): Result<T> = try {
    Result.success(action())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

@Composable
fun ExpenseSettingsDialog(
    categories: List<ExpenseCategoryEntity>,
    currentTariff: String,
    onDismiss: () -> Unit,
    onSaveTariff: suspend (String) -> Unit,
    onAddCategory: suspend (String) -> Boolean,
    onRenameCategory: suspend (String, String) -> Boolean,
    onArchiveCategory: suspend (String) -> Boolean,
    onRestoreCategory: suspend (String) -> Boolean,
) {
    var newCategory by remember { mutableStateOf("") }
    var tariff by remember(currentTariff) { mutableStateOf(currentTariff) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val genericFailure = stringResource(R.string.expense_settings_failed)
    val duplicate = stringResource(R.string.expense_category_duplicate)
    val saved = stringResource(R.string.expense_category_saved)
    val archived = stringResource(R.string.expense_category_archived)
    val restored = stringResource(R.string.expense_category_restored)
    val tariffSaved = stringResource(R.string.expense_tariff_saved)
    val tariffInvalid = stringResource(R.string.expense_tariff_invalid)
    val settingsSaved = stringResource(R.string.expense_settings_saved)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).heightIn(max = 720.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(stringResource(R.string.expense_settings_title), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.expense_settings_local_only), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.expense_electricity), style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(
                                value = tariff,
                                onValueChange = { tariff = it; feedback = null },
                                label = { Text(stringResource(R.string.expense_tariff_default)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                            )
                            Button(enabled = !busy, onClick = {
                                if (!ExpenseMath.isValidElectricityTariff(tariff)) {
                                    feedback = tariffInvalid
                                } else scope.launch {
                                    busy = true
                                    feedback = runNonCancellation { onSaveTariff(tariff.trim()); tariffSaved }.getOrElse { genericFailure }
                                    busy = false
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_save)) }
                        }
                    }

                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.expense_category_new), style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(
                                value = newCategory,
                                onValueChange = { newCategory = it.take(101); feedback = null },
                                label = { Text(stringResource(R.string.expense_category)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                            )
                            Button(enabled = !busy && newCategory.trim().isNotEmpty(), onClick = {
                                scope.launch {
                                    busy = true
                                    val result = runNonCancellation { onAddCategory(newCategory) }.getOrNull()
                                    feedback = if (result == true) saved else if (result == false) duplicate else genericFailure
                                    if (result == true) newCategory = ""
                                    busy = false
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.expense_category_add)) }
                            Text(stringResource(R.string.expense_category_archive_hint), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Text(stringResource(R.string.expense_categories_manage), style = MaterialTheme.typography.titleMedium)
                    if (categories.isEmpty()) {
                        Text(stringResource(R.string.expense_categories_empty), style = MaterialTheme.typography.bodySmall)
                    } else {
                        categories.forEach { category ->
                            key(category.id) {
                                ExpenseCategoryAdminRow(
                                    category = category,
                                    enabled = !busy,
                                    onRename = onRenameCategory,
                                    onArchive = onArchiveCategory,
                                    onRestore = onRestoreCategory,
                                    onFeedback = { feedback = it },
                                    genericFailure = genericFailure,
                                    duplicate = duplicate,
                                    archived = archived,
                                    restored = restored,
                                    settingsSaved = settingsSaved,
                                )
                            }
                        }
                    }
                    feedback?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.action_done)) }
                }
            }
        }
    }
}

@Composable
private fun ExpenseCategoryAdminRow(
    category: ExpenseCategoryEntity,
    enabled: Boolean,
    onRename: suspend (String, String) -> Boolean,
    onArchive: suspend (String) -> Boolean,
    onRestore: suspend (String) -> Boolean,
    onFeedback: (String) -> Unit,
    genericFailure: String,
    duplicate: String,
    archived: String,
    restored: String,
    settingsSaved: String,
) {
    var name by remember(category.id, category.name) { mutableStateOf(category.name) }
    var busy by remember(category.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Card {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(101) },
                label = { Text(stringResource(R.string.expense_category)) },
                singleLine = true,
                enabled = enabled && category.isActive,
                modifier = Modifier.fillMaxWidth().keyboardAwareField(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (category.isActive) {
                    TextButton(enabled = enabled && !busy && name.trim().isNotEmpty(), onClick = {
                        scope.launch {
                            busy = true
                            val result = runNonCancellation { onRename(category.id, name) }.getOrNull()
                            onFeedback(if (result == true) settingsSaved else if (result == false) duplicate else genericFailure)
                            busy = false
                        }
                    }) { Text(stringResource(R.string.expense_category_rename)) }
                    TextButton(enabled = enabled && !busy, onClick = {
                        scope.launch {
                            busy = true
                            val result = runNonCancellation { onArchive(category.id) }.getOrNull()
                            onFeedback(if (result == true) archived else genericFailure)
                            busy = false
                        }
                    }) { Text(stringResource(R.string.expense_category_archive)) }
                } else {
                    TextButton(enabled = enabled && !busy, onClick = {
                        scope.launch {
                            busy = true
                            val result = runNonCancellation { onRestore(category.id) }.getOrNull()
                            onFeedback(if (result == true) restored else duplicate)
                            busy = false
                        }
                    }) { Text(stringResource(R.string.expense_category_restore)) }
                }
            }
        }
    }
}
