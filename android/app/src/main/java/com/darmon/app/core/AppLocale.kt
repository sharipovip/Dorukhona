package com.darmon.app.core

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import com.darmon.app.data.local.entity.MedicineEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Локализация приложения.
 * Таджикский — основной язык по умолчанию, русский — второй.
 * Поддерживает мгновенное переключение в настройках/шапке без потери состояния.
 */
object AppLocale {

    private const val PREFS = "darmon_settings"
    private const val KEY_LOCALE = "app_locale"

    const val TAJIK = "tg"
    const val RUSSIAN = "ru"
    const val DEFAULT = TAJIK

    val supported: List<String> = listOf(TAJIK, RUSSIAN)

    private val _localeFlow = MutableStateFlow(DEFAULT)
    val localeFlow: StateFlow<String> = _localeFlow.asStateFlow()

    fun current(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOCALE, DEFAULT)
            ?.takeIf { it in supported }
            ?: DEFAULT
        if (_localeFlow.value != saved) {
            _localeFlow.value = saved
        }
        return saved
    }

    fun set(context: Context, tag: String) {
        val valid = if (tag in supported) tag else DEFAULT
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LOCALE, valid).apply()
        Locale.setDefault(Locale(valid))
        _localeFlow.value = valid
    }

    fun toggle(context: Context): String {
        val next = if (current(context) == TAJIK) RUSSIAN else TAJIK
        set(context, next)
        return next
    }

    /** Обернуть базовый контекст выбранной локалью. */
    fun wrap(base: Context): Context {
        val tag = current(base)
        return contextFor(base, tag)
    }

    /**
     * Контекст для Compose: ОБЯЗАТЕЛЬНО остаётся ContextWrapper поверх Activity.
     *
     * Раньше здесь вызывался base.createConfigurationContext(), который
     * возвращает «голый» ContextImpl без Activity. hiltViewModel() ищет
     * Activity, разворачивая цепочку ContextWrapper, не находит её и бросает
     * IllegalStateException при первой же отрисовке — приложение закрывалось.
     */
    fun composeContextFor(base: Context, tag: String): Context {
        val locale = Locale(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        val localized: Resources = base.createConfigurationContext(config).resources
        return object : ContextWrapper(base) {
            override fun getResources(): Resources = localized
        }
    }

    fun contextFor(base: Context, tag: String): Context {
        val locale = Locale(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}

fun MedicineEntity.primaryName(lang: String): String =
    if (lang == AppLocale.RUSSIAN && !nameRu.isNullOrBlank()) nameRu else nameTg

fun MedicineEntity.secondaryName(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) nameTg.takeIf { it != nameRu } else nameRu?.takeIf { it != nameTg }

fun MedicineEntity.localizedIngredient(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) activeIngredientRu ?: activeIngredientTg
    else activeIngredientTg ?: activeIngredientRu

fun MedicineEntity.localizedForm(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) dosageFormRu ?: dosageFormTg
    else dosageFormTg ?: dosageFormRu

fun MedicineEntity.localizedDescription(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) descriptionRu ?: descriptionTg
    else descriptionTg ?: descriptionRu
