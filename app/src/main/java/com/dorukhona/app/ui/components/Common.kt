package com.dorukhona.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dorukhona.app.domain.Language
import com.dorukhona.app.ui.i18n.Strings

fun tr(lang: Language, key: String): String = Strings.get(lang, key)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DorukhonaTopBar(title: String, onBack: (() -> Unit)? = null) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back") }
            }
        },
        colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    )
}

@Composable
fun SearchField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp)
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth()) { Text(text, fontWeight = FontWeight.Bold) }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
fun EmptyState(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Color.Gray)
    }
}

@Composable
fun StockBadge(quantity: Int, lang: Language) {
    val (bg, txt) = when {
        quantity <= 0 -> Color(0xFFFFEBEE) to tr(lang, "out_of_stock")
        quantity <= 10 -> Color(0xFFFFF3E0) to "$quantity ${tr(lang, "in_stock")}"
        else -> Color(0xFFE8F5E9) to "$quantity ${tr(lang, "in_stock")}"
    }
    Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
        Text(txt, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun MedicineRow(
    name: String, active: String, price: Double, quantity: Int, lang: Language,
    onClick: () -> Unit, onAdd: (() -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold)
                Text(active, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                Spacer(Modifier.height(4.dp))
                StockBadge(quantity, lang)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${price} c.", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                if (onAdd != null && quantity > 0) {
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = onAdd) { Text(tr(lang, "add")) }
                }
            }
        }
    }
}

@Composable
fun StatCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier, elevation = CardDefaults.cardElevation(2.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = Color.Gray)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun LanguageToggle(current: Language, onChange: (Language) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            color = if (current == Language.TG) MaterialTheme.colorScheme.primary else Color.LightGray,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.clickable { onChange(Language.TG) }
        ) {
            Text(" Тоҷикӣ", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White)
        }
        Surface(
            color = if (current == Language.RU) MaterialTheme.colorScheme.primary else Color.LightGray,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.clickable { onChange(Language.RU) }
        ) {
            Text(" Русский", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White)
        }
    }
}

@Composable
fun LogoBox(sizeDp: Int = 96) {
    Box(
        Modifier.size(sizeDp.dp).padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(24.dp), modifier = Modifier.size(sizeDp.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text("+", color = Color.White, style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
            }
        }
    }
}
