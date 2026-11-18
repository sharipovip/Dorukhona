package com.darmon.app.core.compat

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

    @Suppress("SameParameterValue")
    fun analyze(medicines: List<MedicineEntity>): Report {
        if (medicines.size < 2) {
            return Report(
                level = Level.OK,
                title = "В корзине меньше двух препаратов",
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
            details += "Одно действующее вещество «${mnn.replaceFirstChar { c -> c.uppercase() }}»: " +
                list.joinToString(", ") { it.nameTg } +
                ". Это та же молекула — суммарная доза удваивается. Оставьте один из них."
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
                    details += "Одна фармакологическая группа: " +
                        list.joinToString(", ") { it.nameTg } +
                        ". Эффекты складываются — сверьте суммарную дозировку со схемой лечения."
                }
            }
        }

        // 3) Рецептурные позиции
        val rxCount = medicines.count { it.isPrescription }
        if (rxCount >= 2) {
            if (level == Level.OK) level = Level.WARN
            details += "Рецептурных препаратов $rxCount — сверьте рецепты перед отпуском."
        }

        if (details.isEmpty()) {
            return Report(
                level = Level.OK,
                title = "Явных конфликтов не найдено",
                details = listOf(
                    "Проверены: действующее вещество (МНН), фармакологическая группа, рецептурность.",
                    "Справочная проверка — окончательное решение принимает фармацевт или врач.",
                ),
            )
        }
        return Report(
            level = level,
            title = if (level == Level.DANGER) "Срочно проверьте корзину" else "Есть предупреждения",
            details = details,
        )
    }
}
