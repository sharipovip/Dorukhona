package com.darmon.app.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.darmon.app.R
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Экран с текстом ошибки, нарисованный обычными View — БЕЗ Compose.
 *
 * Зачем отдельный класс, а не Compose-экран:
 * если сломан сам Compose (или тема, или ресурсы, или граф зависимостей),
 * Compose-экран тоже не построится, и человек снова увидит только системное
 * «Приложение закрыто из-за ошибки» — без единой подсказки.
 *
 * Обычные View работают без Compose и темы; локализованные подписи читаются
 * напрямую из ресурсов текущей Activity. Поэтому этот экран — последняя линия обороны:
 * он покажет причину даже
 * тогда, когда не работает вообще ничего.
 */
object FallbackErrorView {

    /**
     * Показать ошибку вместо интерфейса.
     *
     * @param summary первая строка — то, что видно сразу (тип исключения + текст)
     * @param details полный стектрейс (показывается ниже мелким шрифтом)
     */
    @SuppressLint("SetTextI18n")
    fun build(context: Context, summary: String, details: String): View {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }

        root.addView(TextView(context).apply {
            text = context.getString(R.string.startup_error_title)
            setTextColor(Color.parseColor("#0F5138"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
        })

        root.addView(TextView(context).apply {
            text = context.getString(R.string.fallback_reason)
            setTextColor(Color.DKGRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        })

        root.addView(TextView(context).apply {
            text = summary
            setTextColor(Color.parseColor("#B3261E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            setTextIsSelectable(true)
        })

        // Полный стектрейс — в прокручиваемой области, чтобы не растянуть экран.
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        scroll.addView(TextView(context).apply {
            text = details
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(10), 0, dp(10))
        })
        root.addView(scroll)

        // Кнопки: скопировать в буфер и закрыть приложение.
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }

        val copyButton = Button(context).apply {
            text = context.getString(R.string.fallback_copy)
            setOnClickListener { view ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                    as? android.content.ClipboardManager
                clipboard?.setPrimaryClip(
                    android.content.ClipData.newPlainText(
                        context.getString(R.string.fallback_clip_title),
                        "$summary\n\n$details",
                    )
                )
                (view as Button).text = context.getString(R.string.fallback_copy_done)
                view.isEnabled = false
            }
        }
        buttons.addView(copyButton)

        buttons.addView(Button(context).apply {
            text = context.getString(R.string.fallback_close)
            setOnClickListener { android.os.Process.killProcess(android.os.Process.myPid()) }
        })
        root.addView(buttons)

        val info = buildString {
            append(context.getString(R.string.fallback_version))
            append(runCatching {
                val i = context.packageManager.getPackageInfo(context.packageName, 0)
                "${i.versionName} (${i.longVersionCode})"
            }.getOrDefault("?"))
            append("   ").append(context.getString(R.string.fallback_android)).append(' ').append(Build.VERSION.RELEASE)
            append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append(context.getString(R.string.fallback_device)).append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append("   ").append(context.getString(R.string.fallback_abi)).append(' ').append(Build.SUPPORTED_ABIS.joinToString())
        }
        root.addView(TextView(context).apply {
            text = info
            setTextColor(Color.GRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        })

        return root
    }

    /** Записать текст ошибки в файл — чтобы его можно было достать и без экрана. */
    fun persist(context: Context, summary: String, details: String) {
        runCatching {
            val text = buildString {
                append(context.getString(R.string.fallback_time))
                append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
                append('\n')
                append(context.getString(R.string.fallback_version))
                append(runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrDefault("?"))
                append('\n').append(context.getString(R.string.fallback_android)).append(' ').append(Build.VERSION.RELEASE)
                append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
                append(context.getString(R.string.fallback_device)).append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                append("\n---\n")
                append(summary).append("\n\n").append(details)
            }
            File(context.filesDir, "last_crash.txt").writeText(text)
        }
    }

    /** Первая строка исключения для крупного текста на экране. */
    fun summaryOf(throwable: Throwable): String =
        throwable.toString().lineSequence().firstOrNull()?.take(400) ?: throwable.javaClass.name

    fun detailsOf(throwable: Throwable, limit: Int = 6000): String {
        val sw = StringWriter()
        PrintWriter(sw).use { throwable.printStackTrace(it) }
        return sw.toString().take(limit)
    }
}
