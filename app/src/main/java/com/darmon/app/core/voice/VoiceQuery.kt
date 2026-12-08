package com.darmon.app.core.voice

/**
 * Разбор фразы, сказанной в микрофон, в поисковый запрос каталога.
 *
 * Зачем отдельный класс: кассир говорит «пять парацетамол», а каталог ищет
 * по названию. Если отдать в поиск всю фразу — не найдётся ничего, и
 * голосовой поиск будет выглядеть «сломанным». Здесь фраза чистится:
 *
 *  - убираются служебные слова: «добавь», «найди», «дай», «пожалуйста»;
 *  - убираются единицы: «таблетка», «шт», «упаковка», «мг» (они есть в
 *    описании, но мешают совпадению по названию);
 *  - число в начале («пять», «5») превращается в количество;
 *  - остаток — сам запрос.
 *
 * Ничего не пишет в базу и не знает про Android: легко тестируется.
 */
object VoiceQuery {

    /** Что удалить из фразы, чтобы осталось только название. */
    private val stopWords = listOf(
        "добавь", "добавить", "найди", "найти", "покажи", "показать",
        "дай", "дайте", "мне", "пожалуйста", "в", "на", "корзину", "чек",
        "таблетка", "таблетки", "таблеток", "табл", "капсула", "капсулы",
        "ампула", "ампулы", "флакон", "упаковка", "упаковки", "пачка", "пачки",
        "штука", "штуки", "штук", "шт", "мг", "мл", "гр", "грамм",
        "и", "по", "за",
        // таджикские служебные слова — интерфейс двуязычный
        "илова", "иловакун", "ёб", "ёбед", "нишон", "диҳед", "диҳад",
        "ба", "дар", "як", "дона", "донагӣ", "қуттӣ", "баста",
    ).toSet()

    /** Числа словами — только те, что реально говорят у кассы. */
    private val numberWords = mapOf(
        "ноль" to 0, "один" to 1, "одна" to 1, "два" to 2, "две" to 2,
        "три" to 3, "четыре" to 4, "пять" to 5, "шесть" to 6, "семь" to 7,
        "восемь" to 8, "девять" to 9, "десять" to 10,
        "як" to 1, "ду" to 2, "се" to 3, "чор" to 4, "панҷ" to 5,
        "шаш" to 6, "ҳафт" to 7, "ҳашт" to 8, "нӯҳ" to 9, "даҳ" to 10,
    )

    /**
     * Результат разбора.
     *
     * @property query то, что уходит в поиск (может быть пустым);
     * @property quantity сколько добавить (0 — количество не названо);
     * @property raw исходная фраза, чтобы показать её пользователю.
     */
    data class Parsed(
        val query: String,
        val quantity: Int,
        val raw: String,
    ) {
        /** Фразу не удалось разобрать в название. */
        val isEmpty: Boolean get() = query.isBlank()
    }

    /** Разобрать фразу распознавания речи. */
    fun parse(spoken: String): Parsed {
        val raw = spoken.trim()
        if (raw.isEmpty()) return Parsed("", 0, raw)

        val words = raw
            .lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(' ')
            .filter { it.isNotBlank() }

        var quantity = 0
        val kept = mutableListOf<String>()
        words.forEachIndexed { index, word ->
            // Число учитываем только в начале фразы: «5 парацетамол».
            if (quantity == 0 && index <= 1) {
                val asDigit = word.toIntOrNull()
                val asWord = numberWords[word]
                val value = asDigit ?: asWord
                if (value != null && value in 1..99) {
                    // «5 мг» — это дозировка, а не количество, поэтому
                    // отбрасываем число, если рядом есть единица.
                    val next = words.getOrNull(index + 1)
                    if (next == null || next !in measurementUnits) {
                        quantity = value
                        return@forEachIndexed
                    }
                }
            }
            if (word in stopWords) return@forEachIndexed
            if (word in measurementUnits) return@forEachIndexed
            if (word.all { it.isDigit() }) return@forEachIndexed
            kept += word
        }

        return Parsed(
            query = kept.joinToString(" ").trim(),
            quantity = quantity,
            raw = raw,
        )
    }

    private val measurementUnits = setOf("мг", "мл", "гр", "грамм", "мкг", "ме", "%")
}
