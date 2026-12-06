package com.darmon.app.ui.pos

import androidx.compose.foundation.layout.imePadding

import com.darmon.app.ui.components.keyboardAwareField

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.core.qr.QrCodes
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.remote.dto.LoyaltyMonthlySummaryDto

@Composable
fun LoyaltyCardDialog(
    customerName: String?,
    phoneLast4: String?,
    discountBasisPoints: Int,
    cardScope: String?,
    director: Boolean,
    busy: Boolean,
    summary: List<LoyaltyMonthlySummaryDto>,
    onScan: () -> Unit,
    onRegister: () -> Unit,
    onSummary: () -> Unit,
    onReissue: (identityChecked: Boolean) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var identityChecked by remember(customerName) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.loyalty_card_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.imePadding().verticalScroll(rememberScrollState())) {
                if (customerName != null) {
                    Text(customerName, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.loyalty_phone_masked, phoneLast4.orEmpty()))
                    Text(stringResource(R.string.loyalty_discount_preview, discountBasisPoints / 100))
                    Text(stringResource(if (cardScope == "network") R.string.loyalty_scope_network else R.string.loyalty_scope_branch))
                    Text(stringResource(R.string.loyalty_qr_not_identity))
                    if (director) {
                        OutlinedButton(onClick = onSummary, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.loyalty_show_summary))
                        }
                        summary.forEach { row ->
                            Text("${row.monthStart}: ${row.purchaseCount} · ${Money.format(row.purchaseAmountMinor)} TJS")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = identityChecked, onCheckedChange = { identityChecked = it }, enabled = !busy)
                            Text(stringResource(R.string.loyalty_identity_checked))
                        }
                        OutlinedButton(onClick = { onReissue(identityChecked) }, enabled = !busy && identityChecked,
                            modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.loyalty_reissue)) }
                    }
                    TextButton(onClick = onClear, enabled = !busy) { Text(stringResource(R.string.loyalty_remove_selection)) }
                } else {
                    Text(stringResource(R.string.loyalty_scan_hint))
                }
                Button(onClick = onScan, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.loyalty_scan_card))
                }
                if (director) OutlinedButton(onClick = onRegister, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.loyalty_register_card))
                }
                if (busy) CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
fun LoyaltyRegistrationDialog(
    busy: Boolean,
    onSave: (firstName: String, lastName: String, phone: String, consent: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.loyalty_register_card), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.loyalty_minimal_data_note))
                OutlinedTextField(firstName, { firstName = it.take(100) }, label = { Text(stringResource(R.string.loyalty_first_name)) }, singleLine = true, modifier = Modifier.keyboardAwareField())
                OutlinedTextField(lastName, { lastName = it.take(100) }, label = { Text(stringResource(R.string.loyalty_last_name)) }, singleLine = true, modifier = Modifier.keyboardAwareField())
                OutlinedTextField(phone, { phone = it.filter { c -> c.isDigit() || c == '+' }.take(16) }, label = { Text(stringResource(R.string.loyalty_phone)) }, singleLine = true, modifier = Modifier.keyboardAwareField())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it }, enabled = !busy)
                    Text(stringResource(R.string.loyalty_consent_text))
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy && consent && firstName.isNotBlank() && lastName.isNotBlank() && phone.length >= 7,
                onClick = { onSave(firstName.trim(), lastName.trim(), phone.trim(), consent) }) {
                Text(stringResource(R.string.loyalty_create))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun LoyaltyQrCardDialog(qrCode: String, onDismiss: () -> Unit) {
    val image = remember(qrCode) { QrCodes.bitmap(qrCode, 760)?.asImageBitmap() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.loyalty_qr_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.loyalty_qr_keep_safe))
                image?.let { Image(bitmap = it, contentDescription = stringResource(R.string.loyalty_qr_title), modifier = Modifier.size(230.dp)) }
                Text(qrCode, fontWeight = FontWeight.Medium)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}
