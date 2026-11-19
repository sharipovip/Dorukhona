package com.darmon.app.core

/**
 * Приведение «сырых» текстов из реестра Минздрава к читаемому виду.
 *
 * Проблема, которую это решает: в выгрузке реестра поле дозировки содержит
 * несколько форм выпуска через точку с запятой, пустые куски («;;») и мусор
 * вроде «(ABC)». Пример реальной записи:
 *
 *   "Ҳабҳо; 300 мг (сулфат) Маҳлул барои истифодаи дарунӣ 100 мг/5 мл; 20 мг/мл
 *    (сулфат); ; (ABC) Ҳабҳо; 300 мг (сулфат)"
 *
 * Такая строка попадала прямо в карточку препарата — владелец аптеки видел
 * «старые ;» и непонятный набор слов.
 *
 * Здесь тот же алгоритм, что и в конвейере каталога (tools/catalog/pipeline.py),
 * но на стороне приложения: благодаря этому уже установленные базы выглядят
 * нормально без переустановки каталога.
 */
object DrugText {

    /** Куски, состоящие только из знаков препинания. */
    private val JUNK = Regex("^[()\\[\\]{}\\-–—.,;:/\\s]*$")

    /** Одиночная скобка вида «(ABC)» — служебная пометка, не текст для человека. */
    private val PAREN_ONLY = Regex("^\\([A-Za-zА-Яа-я0-9\\s.]{1,8}\\)$")

    /** Первая дозировка в тексте: «300 мг», «5 мг/мл», «2 %», «100 МЕ». */
    private val DOSE = Regex(
        "(\\d+(?:[.,]\\d+)?)\\s*(мкг|мг/мл|мг|мл|г|%|МЕ|ЕД)",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Разбить поле на осмысленные куски: без пустых, без дублей,
     * без «(ABC)» и без висящих знаков препинания.
     */
    fun split(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (part in raw.split(';')) {
            val seg = cleanSegment(part)
            if (seg.isEmpty()) continue
            if (JUNK.matches(seg)) continue
            if (PAREN_ONLY.matches(seg)) continue
            val key = seg.lowercase()
            if (!seen.add(key)) continue
            out += seg
        }
        return out
    }

    /**
     * Читаемый текст для карточки: до [maxParts] уникальных кусков через « · ».
     * Возвращает null, если показывать нечего.
     */
    fun readable(raw: String?, maxParts: Int = 3): String? =
        split(raw).take(maxParts).joinToString(" · ").ifBlank { null }

    /**
     * Короткая дозировка для плотного списка: «300 мг».
     * Берётся самое первое упоминание дозы, иначе — первый кусок без обрезки
     * до разумной длины.
     */
    fun shortDose(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        DOSE.find(raw)?.let { m ->
            val value = m.groupValues[1].replace(',', '.')
            val unit = m.groupValues[2].lowercase()
            return if (value.endsWith(".0")) {
                "${value.dropLast(2)} $unit"
            } else {
                "$value $unit"
            }
        }
        return split(raw).firstOrNull()?.let { if (it.length > 28) it.take(27) + "…" else it }
    }

    /** Основная лекарственная форма без «;» — например «ҳаб» вместо «ҳаб; маҳлул». */
    fun form(raw: String?): String? = split(raw).firstOrNull()

    /** Склеить форму и дозировку, не дублируя одинаковые куски. */
    fun formAndDose(form: String?, dosage: String?): String? {
        val parts = buildList {
            form(form)?.let { add(it) }
            readable(dosage, maxParts = 2)?.let { add(it) }
        }.distinct()
        return parts.joinToString(" · ").ifBlank { null }
    }

    private fun cleanSegment(text: String): String =
        text.trim()
            .trim(';', ',', '.', ' ', '-', '–', '—')
            .replace(Regex("\\s+"), " ")
}
