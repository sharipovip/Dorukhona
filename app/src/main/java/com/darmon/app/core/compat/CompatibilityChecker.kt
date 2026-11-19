package com.darmon.app.core.compat

import android.content.Context
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.core.primaryName
import com.darmon.app.data.local.entity.MedicineEntity

/**
 * Справочная проверка «корзины» на очевидные проблемы.
 *
 * Осознанно БЕЗ выдуманных пар взаимодействий — у нас нет проверенного
 * справочника взаимодействий (MedlinePlus/RxNav требуют интеграции),
 * поэтому анализируем то, что знаем точно из каталога:
 *  1) дублирование действующего вещества (МНН) — двойная доза;
 *  2) несколько препаратов одной фармакологической группы — усиление эффекта;
 *  3) несколько рецептурных позиций — нужен контроль рецептов.
 *
 * Это НЕ медицинское заключение. Отвечает фармацевт.
 */
object CompatibilityChecker {

    enum class Level { OK, WARN, DANGER }

    data class Report(
        val level: Level,
        val title: String,
        val details: List<String>,
    )

    fun analyze(medicines: List<MedicineEntity>, context: Context): Report {
        if (medicines.size < 2) {
            return Report(
                level = Level.OK,
                title = context.getString(R.string.compat_too_few),
                details = emptyList(),
            )
        }

        val details = mutableListOf<String>()
        var level = Level.OK

        fun normMnn(raw: String?): String =
            (raw ?: "").trim().lowercase().replace('ё', 'е')

        fun ingredientKey(m: MedicineEntity): String =
            normMnn(m.activeIngredientRu).ifBlank { normMnn(m.activeIngredientTg) }

        // 1) Дубли МНН
        val byIngredient = medicines
            .groupBy(::ingredientKey)
            .filterKeys { it.isNotBlank() }
        val duplicated = byIngredient.filterValues { it.size > 1 }
        duplicated.forEach { (mnn, list) ->
            level = Level.DANGER
            val localizedNames = list.joinToString(", ") { it.primaryName(AppLocale.current(context)) }
            details += context.getString(
                R.string.compat_same_ingredient,
                mnn.replaceFirstChar { c -> c.uppercase() },
                localizedNames,
            )
        }

        // 2) Одна группа (без одинакового МНН) — мягкое усиление
        val byGroup = medicines
            .filter { !it.analogGroupId.isNullOrBlank() }
            .groupBy { it.analogGroupId!! }
        byGroup.forEach { (_, list) ->
            if (list.size > 1) {
                val keys = list.map(::ingredientKey).filter { it.isNotBlank() }.toSet()
                if (keys.size > 1) {
                    if (level == Level.OK) level = Level.WARN
                    val names = list.joinToString(", ") { it.primaryName(AppLocale.current(context)) }
                    details += context.getString(R.string.compat_same_group, names)
                }
            }
        }

        // 3) Рецептурные позиции
        val rxCount = medicines.count { it.isPrescription }
        if (rxCount >= 2) {
            if (level == Level.OK) level = Level.WARN
            details += context.getString(R.string.compat_rx_count, rxCount)
        }

        if (details.isEmpty()) {
            return Report(
                level = Level.OK,
                title = context.getString(R.string.compat_ok_title),
                details = listOf(
                    context.getString(R.string.compat_ok_details),
                    context.getString(R.string.pos_compat_disclaimer),
                ),
            )
        }
        return Report(
            level = level,
            title = context.getString(
                if (level == Level.DANGER) R.string.compat_danger_title else R.string.compat_warn_title,
            ),
            details = details,
        )
    }
}
