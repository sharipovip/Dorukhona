package com.darmon.app.core.expenses

import java.util.Locale

data class ExpenseCategoryOption(
    val label: String,
    val isElectricity: Boolean,
    val isBuiltIn: Boolean,
)

/**
 * Suggestions for the local expense form. Built-ins come first; previously used
 * labels are pharmacy-local because the caller supplies only the active branch's
 * saved categories and expense rows. A custom label is added to the local branch
 * catalogue transactionally when its first expense is saved.
 */
object ExpenseCategoryOptions {
    fun build(
        builtInLabels: List<String>,
        previouslyUsedLabels: Iterable<String>,
        electricityLabel: String,
        maxRecentCustom: Int = 12,
    ): List<ExpenseCategoryOption> {
        require(maxRecentCustom in 0..100)
        val seen = linkedSetOf<String>()
        val result = mutableListOf<ExpenseCategoryOption>()
        val electricityKey = normalize(electricityLabel)

        fun add(label: String, builtIn: Boolean): Boolean {
            val clean = label.trim()
            val key = normalize(clean)
            if (clean.isEmpty() || clean.length > 100 || !seen.add(key)) return false
            result += ExpenseCategoryOption(
                label = clean,
                isElectricity = builtIn && key == electricityKey,
                isBuiltIn = builtIn,
            )
            return true
        }

        builtInLabels.forEach { add(it, builtIn = true) }
        var customCount = 0
        for (label in previouslyUsedLabels) {
            if (customCount >= maxRecentCustom) break
            // Increment only when a new option was actually added.
            if (add(label, builtIn = false)) customCount++
        }
        return result
    }

    private fun normalize(label: String): String = label.trim().lowercase(Locale.ROOT)
}
