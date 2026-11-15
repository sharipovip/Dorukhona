package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.ui.theme.BrandGreenLight

/**
 * Панель директора: выручка, филиалы, сотрудники, отчёты.
 * Финансовые данные видны только роли "director" — это же продублировано в RLS.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectorScreen(
    onOpenPos: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.director_title)) },
                actions = { TextButton(onClick = onSignOut) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = BrandGreenLight),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(stringResource(R.string.director_revenue_today), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "12 480 ${stringResource(R.string.unit_tjs)}",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "2 ${stringResource(R.string.director_pharmacies)} · 7 ${stringResource(R.string.director_staff)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.director_staff))
                }
                OutlinedButton(onClick = { }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.director_reports))
                }
            }
            Button(onClick = onOpenPos, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pos_title))
            }
        }
    }
}
