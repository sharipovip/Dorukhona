package com.darmon.app.core.catalog

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Sick
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Vaccines
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Wc
import androidx.compose.ui.graphics.vector.ImageVector
import com.darmon.app.R

/**
 * Категории препаратов для покупателя БЕЗ рецепта.
 *
 * Зачем: человек приходит не за «Парацетамолом», а «от головы» или
 * «от живота». Кассир нажимает категорию и сразу видит подходящие
 * лекарства, которые есть на складе.
 *
 * `key` совпадает с `medicines.category_key` в каталоге
 * (tools/catalog/categories.py) — если меняете ключ, меняйте в двух местах.
 */
enum class MedCategory(
    val key: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    PAIN("pain", R.string.cat_pain, Icons.Filled.Healing),
    STOMACH("stomach", R.string.cat_stomach, Icons.Filled.Restaurant),
    HEART("heart", R.string.cat_heart, Icons.Filled.Favorite),
    COLD("cold", R.string.cat_cold, Icons.Filled.Sick),
    ALLERGY("allergy", R.string.cat_allergy, Icons.Filled.Spa),
    SKIN("skin", R.string.cat_skin, Icons.Filled.Face),
    EYES("eyes", R.string.cat_eyes, Icons.Filled.Visibility),
    NERVES("nerves", R.string.cat_nerves, Icons.Filled.Hotel),
    VITAMINS("vitamins", R.string.cat_vitamins, Icons.Filled.Star),
    ANTIBIOTICS("antibiotics", R.string.cat_antibiotics, Icons.Filled.Medication),
    WOMENS("womens", R.string.cat_womens, Icons.Filled.Wc),
    DIABETES("diabetes", R.string.cat_diabetes, Icons.Filled.Medication),
    LIVER("liver", R.string.cat_liver, Icons.Filled.Medication),
    BLOOD("blood", R.string.cat_blood, Icons.Filled.Medication),
    HORMONES("hormones", R.string.cat_hormones, Icons.Filled.Medication),
    VACCINES("vaccines", R.string.cat_vaccines, Icons.Filled.Vaccines),
    ONCOLOGY("oncology", R.string.cat_oncology, Icons.Filled.LocalHospital),
    OTHER("other", R.string.cat_other, Icons.Filled.LocalPharmacy),
    ;

    companion object {
        /** Порядок показа на кассе: сначала самое частое. */
        val forSale: List<MedCategory> = listOf(
            PAIN, STOMACH, HEART, COLD, ALLERGY, SKIN, EYES, NERVES,
            VITAMINS, ANTIBIOTICS, WOMENS, DIABETES, LIVER, BLOOD,
            HORMONES, VACCINES, ONCOLOGY, OTHER,
        )

        fun byKey(key: String?): MedCategory? =
            entries.firstOrNull { it.key == key }

        fun labelRes(key: String?): Int = byKey(key)?.labelRes ?: R.string.cat_other
    }
}

/** Как сортировать список в категории. */
enum class MedSort(val key: String, @StringRes val labelRes: Int) {
    /** Сначала самое высокодозное — просьба владельца аптеки. */
    DOSE_DESC("dose", R.string.sort_dose),
    /** Сначала дешёвое. */
    PRICE_ASC("price", R.string.sort_price),
    /** По названию, как в справочнике. */
    NAME("name", R.string.sort_name),
}
