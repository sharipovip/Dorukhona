package com.darmon.app.ui.pos

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darmon.app.R
import com.darmon.app.core.catalog.MedCategory
import com.darmon.app.core.catalog.MedSort
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenLight

/**
 * Раздел «бе ретсепт» на кассе.
 *
 * Покупатель без рецепта не знает названий — он говорит «боли голова»,
 * «болит живот», «сердце». Кассир нажимает категорию и получает готовый
 * список того, что есть на складе.
 */
@Composable
fun CategoryChipsRow(
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // «Ҳама» — выход из режима категории, обычная витрина + поиск
        CategoryChip(
            label = stringResource(R.string.cat_all),
            selected = selected == null,
            icon = null,
            onClick = { onSelect(null) },
        )
        MedCategory.forSale.forEach { category ->
            CategoryChip(
                label = stringResource(category.labelRes),
                selected = selected == category.key,
                icon = category,
                onClick = { onSelect(category.key) },
            )
        }
    }
}

@Composable
private fun CategoryChip(
    label: String,
    selected: Boolean,
    icon: MedCategory?,
    onClick: () -> Unit,
) {
    val bg = if (selected) BrandGreen else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon.icon,
                contentDescription = null,
                tint = fg,
                // крупнее обычного: кассир нажимает на ходу
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Переключатель сортировки внутри категории. */
@Composable
fun SortChipsRow(
    selected: MedSort,
    onSelect: (MedSort) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.sort_title),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MedSort.entries.forEach { mode ->
                val active = selected == mode
                Text(
                    text = stringResource(mode.labelRes),
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) BrandGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (active) BrandGreenLight else MaterialTheme.colorScheme.surface)
                        .clickable { onSelect(mode) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * Выбор категории при добавлении нового препарата на склад.
 * По желанию: можно не выбирать — тогда попадёт в «Дигар».
 */
@Composable
fun CategoryPickerRow(
    selected: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.cat_pick_hint),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MedCategory.forSale.forEach { category ->
                CategoryChip(
                    label = stringResource(category.labelRes),
                    selected = selected == category.key,
                    icon = category,
                    onClick = { onSelect(category.key) },
                )
            }
        }
    }
}
