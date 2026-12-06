package com.darmon.app.ui.pos

import androidx.compose.foundation.layout.imePadding

import com.darmon.app.ui.components.keyboardAwareField

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.darmon.app.R
import com.darmon.app.core.payments.QrBank
import com.darmon.app.core.payments.QrPaymentConfig
import com.darmon.app.core.payments.QrPaymentSettings
import com.darmon.app.core.qr.QrCodes
import com.darmon.app.ui.components.CenterCardDialog

/**
 * Пардохти QR дар касса.
 *
 * Чӣ тавр кор мекунад (ин муҳим аст, то кассир интизори мӯъҷиза набошад):
 *   1. дар экран QR-коди дорухона нишон дода мешавад — ҳамон QR, ки бонк додааст;
 *   2. мизоҷ онро бо барномаи бонкии худ месконад ва маблағро худаш ворид мекунад;
 *   3. кассир паёмро дар телефони худ/директор мебинад ва «Пардохт гирифта шуд»-ро
 *      пахш мекунад — ҳамин лаҳза чек баста мешавад.
 *
 * Тасдиқи худкор (бе пахши кассир) танҳо вақте мумкин аст, ки бонк ба
 * дорухона дастрасӣ ба API-и эквайринг диҳад. То он вақт система рост мегӯяд:
 * «тасдиқи дастӣ».
 */
@Composable
fun QrPaymentDialog(
    config: QrPaymentConfig,
    amountText: String,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var phone by rememberSaveable { mutableStateOf("") }
    var showPhoneError by rememberSaveable { mutableStateOf(false) }

    val needPhone = config.askClientPhone
    val qrText = remember(config.payload) { config.qrText() }
    val image = remember(qrText) { QrCodes.bitmap(qrText, 720)?.asImageBitmap() }

    // Реквизитҳои корт: рақам + штрих-код. Мизоҷ онро месконад ва маблағро
    // бо барномаи бонкии худ мефиристад — бе хатои дастӣ.
    val cardNumber = remember(config.cardDc, config.cardAmonat, config.bank) {
        config.cardForSelectedBank()
    }
    val cardGrouped = remember(cardNumber) { QrPaymentSettings.groupCard(cardNumber) }
    val barcodeImage = remember(cardNumber) {
        QrCodes.barcode(cardNumber, 900, 240)?.asImageBitmap()
    }
    val clipboard = LocalClipboardManager.current
    val hasAnyMethod = image != null || barcodeImage != null

    CenterCardDialog(onDismiss = onDismiss) {
        Text(
            text = stringResource(R.string.qr_pay_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "${QrPaymentSettings.bankTitle(config.bank)}" +
                if (config.merchantName.isBlank()) "" else " · ${config.merchantName}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .imePadding().verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = amountText,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.qr_pay_amount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(12.dp))

            if (image != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(12.dp))
                        .padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = image,
                        contentDescription = stringResource(R.string.qr_pay_title),
                        modifier = Modifier.size(220.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.qr_pay_scan_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    textAlign = TextAlign.Center,
                )
            } else if (barcodeImage == null) {
                Text(
                    text = stringResource(R.string.qr_pay_not_configured),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    textAlign = TextAlign.Center,
                )
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.qr_pay_setup)) }
            }

            // --- пардохт ба корт ---
            if (cardNumber.isNotBlank() && barcodeImage != null) {
                Text(
                    text = stringResource(R.string.qr_pay_card_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = cardGrouped,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    textAlign = TextAlign.Center,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(10.dp))
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = barcodeImage,
                        contentDescription = stringResource(R.string.qr_pay_card_title),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.qr_pay_card_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    textAlign = TextAlign.Center,
                )
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(cardNumber)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) { Text(stringResource(R.string.qr_pay_copy_card)) }
            }

            if (needPhone && hasAnyMethod) {
                OutlinedTextField(
                    value = phone,
                    onValueChange = {
                        phone = it
                        showPhoneError = false
                    },
                    label = { Text(stringResource(R.string.qr_pay_phone_label)) },
                    placeholder = { Text("992XXXXXXXXX") },
                    singleLine = true,
                    isError = showPhoneError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    supportingText = {
                        if (showPhoneError) Text(stringResource(R.string.qr_pay_phone_invalid))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp).keyboardAwareField(),
                )
            }

            Text(
                text = stringResource(R.string.qr_pay_manual_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(
                onClick = {
                    val trimmed = phone.trim()
                    if (needPhone && trimmed.isNotEmpty() &&
                        !QrPaymentSettings.isPhoneLooksValid(trimmed)
                    ) {
                        showPhoneError = true
                    } else {
                        onConfirm(trimmed.ifEmpty { null })
                    }
                },
                enabled = hasAnyMethod,
                modifier = Modifier.weight(1.6f),
            ) { Text(stringResource(R.string.qr_pay_confirm)) }
        }
    }
}

/**
 * Танзими QR-пардохт.
 *
 * Матни QR-ро худи дорухона аз бонк мегирад: дар барномаи мерчантии бонк
 * (ё дар шахсони ваколатдори бонк) QR-коди худро нишон медиҳанд ва онро
 * ҳамчун матн/пайванд нусха мекунанд. Мо онро танҳо нигоҳ медорем.
 */
@Composable
fun QrSetupDialog(
    config: QrPaymentConfig,
    onSave: (QrPaymentConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var bank by rememberSaveable { mutableStateOf(config.bank.id) }
    var merchant by rememberSaveable { mutableStateOf(config.merchantName) }
    var payload by rememberSaveable { mutableStateOf(config.payload) }
    var askPhone by rememberSaveable { mutableStateOf(config.askClientPhone) }
    var cardDc by rememberSaveable { mutableStateOf(config.cardDc) }
    var cardAmonat by rememberSaveable { mutableStateOf(config.cardAmonat) }
    var error by rememberSaveable { mutableStateOf(false) }
    var cardError by rememberSaveable { mutableStateOf(false) }

    CenterCardDialog(onDismiss = onDismiss) {
        Text(
            text = stringResource(R.string.qr_setup_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .imePadding().verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(R.string.qr_setup_bank),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BankChip(
                    text = stringResource(R.string.qr_bank_dc),
                    selected = bank == QrBank.DUSHANBE_CITY.id,
                    onClick = { bank = QrBank.DUSHANBE_CITY.id },
                    modifier = Modifier.weight(1f),
                )
                BankChip(
                    text = stringResource(R.string.qr_bank_amonat),
                    selected = bank == QrBank.AMONATBONK.id,
                    onClick = { bank = QrBank.AMONATBONK.id },
                    modifier = Modifier.weight(1f),
                )
                BankChip(
                    text = stringResource(R.string.qr_bank_other),
                    selected = bank == QrBank.OTHER.id,
                    onClick = { bank = QrBank.OTHER.id },
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text(stringResource(R.string.qr_setup_merchant)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp).keyboardAwareField(),
            )

            OutlinedTextField(
                value = payload,
                onValueChange = {
                    payload = it
                    error = false
                },
                label = { Text(stringResource(R.string.qr_setup_payload)) },
                placeholder = { Text(stringResource(R.string.qr_setup_payload_hint)) },
                minLines = 2,
                maxLines = 4,
                isError = error,
                supportingText = {
                    if (error) Text(stringResource(R.string.qr_setup_payload_required))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp).keyboardAwareField(),
            )

            // Рақами корт барои ҳар бонк алоҳида нигоҳ дошта мешавад:
            // дорухона метавонад ҳам корти ДС, ҳам корти Амонатро дошта бошад.
            OutlinedTextField(
                value = cardDc,
                onValueChange = { cardDc = it.filter { ch -> ch.isDigit() }.take(20); cardError = false },
                label = { Text(stringResource(R.string.qr_setup_card_dc)) },
                placeholder = { Text("1234 5678 9012 3456") },
                singleLine = true,
                isError = cardError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text(stringResource(R.string.qr_setup_card_hint)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp).keyboardAwareField(),
            )
            OutlinedTextField(
                value = cardAmonat,
                onValueChange = { cardAmonat = it.filter { ch -> ch.isDigit() }.take(20); cardError = false },
                label = { Text(stringResource(R.string.qr_setup_card_amonat)) },
                placeholder = { Text("1234 5678 9012 3456") },
                singleLine = true,
                isError = cardError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = {
                    if (cardError) Text(stringResource(R.string.qr_card_invalid))
                    else Text(stringResource(R.string.qr_setup_card_hint))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp).keyboardAwareField(),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.qr_setup_ask_phone),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = askPhone, onCheckedChange = { askPhone = it })
            }

            Text(
                text = stringResource(R.string.qr_setup_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(
                onClick = {
                    val cardOk = QrPaymentSettings.isCardLooksValid(cardDc) &&
                        QrPaymentSettings.isCardLooksValid(cardAmonat)
                    if (payload.isBlank() && cardDc.isBlank() && cardAmonat.isBlank()) {
                        error = true
                    } else if (!cardOk) {
                        cardError = true
                    } else {
                        onSave(
                            QrPaymentConfig(
                                bank = QrBank.from(bank),
                                merchantName = merchant.trim(),
                                payload = payload.trim(),
                                askClientPhone = askPhone,
                                cardDc = cardDc.filter { it.isDigit() },
                                cardAmonat = cardAmonat.filter { it.isDigit() },
                            )
                        )
                    }
                },
                modifier = Modifier.weight(1.4f),
            ) { Text(stringResource(R.string.qr_setup_save)) }
        }
    }
}

@Composable
private fun BankChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val content: @Composable () -> Unit = { Text(text, style = MaterialTheme.typography.labelMedium) }
    if (selected) {
        Button(
            onClick = onClick,
            modifier = modifier,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 6.dp,
                vertical = 8.dp,
            ),
        ) { content() }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 6.dp,
                vertical = 8.dp,
            ),
        ) { content() }
    }
}
