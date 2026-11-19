package com.darmon.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenLight

/**
 * Заголовок экрана и название аптеки В ОДНУ СТРОКУ.
 *
 * Раньше название аптеки стояло второй строкой под заголовком и съедало
 * высоту шапки на каждом рабочем экране. Теперь оно справа от заголовка
 * мелким шрифтом и обрезается, если не помещается, — заголовок раздела
 * не обрезается никогда.
 */
@Composable
fun ScreenTitleRow(
    title: String,
    pharmacyName: String?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!pharmacyName.isNullOrBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = pharmacyName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/**
 * Компактный переключатель языка для шапки: «ТҶ» / «РУ».
 *
 * Язык применяется через AppLocale — Activity пересоздаётся, состояние
 * экранов сохраняется (rememberSaveable / ViewModel).
 */
@Composable
fun LanguageToggleButton(
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 38.dp,
) {
    val context = LocalContext.current
    // Берём из потока, а не читаем SharedPreferences на каждой перерисовке.
    val language by AppLocale.localeFlow.collectAsStateWithLifecycle()
    val label = stringResource(
        if (language == AppLocale.TAJIK) R.string.lang_short_tg else R.string.lang_short_ru,
    )

    Surface(
        onClick = { AppLocale.toggle(context) },
        modifier = modifier.size(size),
        shape = CircleShape,
        color = BrandGreenLight,
        contentColor = BrandGreen,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}
