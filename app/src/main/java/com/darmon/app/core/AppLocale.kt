package com.darmon.app.core

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import android.content.res.Configuration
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
        // Строки для слоя данных (AppStrings) должны перечитаться на новом языке.
        AppStrings.invalidate()
        _localeFlow.value = valid
    }

    fun toggle(context: Context): String {
        val next = if (current(context) == TAJIK) RUSSIAN else TAJIK
        set(context, next)
        return next
    }

    /**
     * Применить язык к Activity штатным способом Android.
     *
     * @param base объект Activity (Context), к которому применяем настройку
     * @return обёртка с переопределённой конфигурацией; её и надо передать
     *         в super.attachBaseContext()
     *
     * Почему именно так, а не через createConfigurationContext:
     *
     * createConfigurationContext() создаёт НОВЫЙ контекст (ContextImpl), а не
     * переопределяет конфигурацию существующего объекта. Для Activity это
     * означает, что объектом Activity остаётся он сам, но его
     * getResources().getConfiguration() берётся из новой базы — а вместе с
     * этим меняется и displayMetrics, density и т. д. На части прошивок
     * (особенно MIUI и EMUI) это даёт Resources$NotFoundException и падение
     * в момент раздувания базы Activity, то есть до первого экрана.
     *
     * applyOverrideConfiguration() — официальный механизм: он просит систему
     * переопределить ТОЛЬКО локаль у уже имеющегося объекта Activity, не
     * трогая метрики. Activity остаётся тем же объектом, цепочка
     * ContextWrapper → baseContext цела, hiltViewModel() находит Activity.
     *
     * Возвращаем обёртку только потому, что applyOverrideConfiguration()
     * можно вызывать лишь до создания собственных ресурсов контекста —
     * то есть внутри attachBaseContext на «чистом» base.
     */
    fun applyOverride(base: Context, tag: String): Context {
        val locale = Locale(tag)
        Locale.setDefault(locale)

        // Конфигурацию берём ОТ БАЗЫ и меняем только локаль: тогда плотность
        // экрана, размеры и ориентация остаются прежними, а не сбрасываются.
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)

        // Путь 1: base — уже ContextThemeWrapper (редкий случай, например
        // вложенный контекст). Штатный applyOverrideConfiguration.
        val themed = base as? android.view.ContextThemeWrapper
        if (themed != null) {
            runCatching { themed.applyOverrideConfiguration(config) }
            return base
        }

        // Путь 2 (основной): base — обычный ContextImpl, как в
        // attachBaseContext у Activity. applyOverrideConfiguration здесь
        // недоступен, поэтому отдаём локализованный контекст как новую базу.
        //
        // ЭТО И БЫЛ БАГ: раньше в этой ветке просто возвращался base, то есть
        // язык не применялся вообще, и телефон с русской системой показывал
        // русские строки, хотя в настройках стоял «Тоҷикӣ».
        return runCatching { base.createConfigurationContext(config) }.getOrDefault(base)
    }

    /** Обернуть базовый контекст выбранной локалью. */
    fun wrap(base: Context): Context {
        val tag = current(base)
        return applyOverride(base, tag)
    }

    /**
     * Контекст с подменённой локалью — для attachBaseContext.
     *
     * Здесь createConfigurationContext безопасен: Activity остаётся тем же
     * объектом, а этот контекст становится лишь его базой.
     */
    fun contextFor(base: Context, tag: String): Context {
        val locale = Locale(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    /**
     * Контекст с подменённой локалью ДЛЯ Compose.
     *
     * Почему нель­зя просто вернуть createConfigurationContext(): этот метод
     * отдаёт ContextImpl, который НЕ является ContextWrapper. Когда такой
     * контекст попадает в LocalContext, цепочка «ContextWrapper → Activity»
     * обрывается на первом шаге.
     *
     * А hiltViewModel() ищет Activity именно по этой цепочке:
     *
     *     while (context is ContextWrapper) {
     *         if (context is ComponentActivity) return context
     *         context = context.baseContext
     *     }
     *     throw IllegalStateException(...)
     *
     * ContextImpl под условие не подходит → Activity не найдена → исключение
     * на первой же отрисовке. Это и был крах «приложение закрыто при запуске».
     *
     * Поэтому оборачиваем ИСХОДНЫЙ контекст (Activity) в ContextWrapper, а
     * ресурсы берём из локализованного. Цепочка остаётся целой: обёртка →
     * Activity → ... → hiltViewModel() находит нужное.
     */
    fun composeContextFor(base: Context, tag: String): Context {
        val locale = Locale(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        val localized = base.createConfigurationContext(config)
        return LocaleContextWrapper(base, localized)
    }
}

/**
 * Обёртка, подменяющая только ресурсы.
 *
 * Всё остальное (в том числе baseContext, через который Hilt ищет Activity)
 * делегируется исходному контексту. Никакой магии — только getResources()
 * и getAssets().
 */
private class LocaleContextWrapper(
    base: Context,
    private val localized: Context,
) : ContextWrapper(base) {

    override fun getResources(): Resources = localized.resources

    override fun getAssets(): AssetManager = localized.assets
}

fun MedicineEntity.primaryName(lang: String): String =
    if (lang == AppLocale.RUSSIAN && !nameRu.isNullOrBlank()) nameRu else nameTg

fun MedicineEntity.secondaryName(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) nameTg.takeIf { it != nameRu } else nameRu?.takeIf { it != nameTg }

fun MedicineEntity.localizedIngredient(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) activeIngredientRu ?: activeIngredientTg
    else activeIngredientTg ?: activeIngredientRu

// Названия форм сохраняем как в каталоге/на упаковке; не переводим автоматически.
fun MedicineEntity.localizedForm(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) dosageFormRu ?: dosageFormTg
    else dosageFormTg ?: dosageFormRu

fun MedicineEntity.localizedDescription(lang: String): String? =
    if (lang == AppLocale.RUSSIAN) descriptionRu ?: descriptionTg
    else descriptionTg ?: descriptionRu
