package com.darmon.app.core

import android.content.Context
import com.darmon.app.R
import timber.log.Timber
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Страховка на случай падения приложения.
 *
 * Зачем: если приложение закрывается на старте, из телефона невозможно понять,
 * что именно сломалось. Здесь стектрейс складывается в файл, а при следующем
 * запуске показывается человеку прямо на экране — с возможностью скопировать.
 *
 * Файлы лежат во внутренней памяти приложения, наружу ничего не уходит:
 * в чеке и остатках есть данные аптеки.
 */
object CrashGuard {

    private const val PREF = "darmon_crash"
    private const val KEY_PENDING = "pending_crash"
    private const val FILE_NAME = "last_crash.txt"

    /**
     * Ставит глобальный обработчик. Вызывать первым делом в Application.onCreate,
     * до всего остального — иначе падение в инициализации не поймается.
     */
    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // Пишем в logcat ПЕРВЫМ делом и с заметным маркером.
            //
            // Зачем отдельная строка: системный «FATAL EXCEPTION» появляется в
            // логе силами платформы, но на части прошивок (и в момент
            // аварийного завершения) он не успевает дойти до буфера. Тогда в
            // артефакте CI остаётся пустой crash.txt, хотя приложение упало.
            // Строка с маркером DORUKHONA_CRASH гарантированно попадает в
            // лог, потому что пишется до системной обработки.
            runCatching {
                android.util.Log.e(
                    "DORUKHONA_CRASH",
                    "Причина падения: " + (throwable.toString().lineSequence().firstOrNull() ?: "?"),
                    throwable,
                )
            }
            runCatching { persist(appContext, thread, throwable) }
            // Обязательно отдаём управление дальше: система должна корректно
            // завершить процесс, иначе телефон зависнет на чёрном экране.
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun persist(context: Context, thread: Thread, throwable: Throwable) {
        val texts = AppLocale.contextFor(context, AppLocale.current(context))
        val sw = StringWriter()
        PrintWriter(sw).use { pw ->
            pw.println(texts.getString(R.string.crash_log_time, SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())))
            pw.println(texts.getString(R.string.crash_log_thread, thread.name))
            pw.println(texts.getString(R.string.crash_log_version, appVersion(context, texts)))
            pw.println(texts.getString(R.string.crash_log_android, android.os.Build.VERSION.RELEASE, android.os.Build.VERSION.SDK_INT))
            pw.println(texts.getString(R.string.crash_log_device, android.os.Build.MANUFACTURER, android.os.Build.MODEL))
            pw.println(texts.getString(R.string.crash_log_abi, android.os.Build.SUPPORTED_ABIS.joinToString()))
            pw.println("---")
            throwable.printStackTrace(pw)
        }
        val text = sw.toString()

        runCatching {
            File(context.filesDir, FILE_NAME).writeText(text)
        }
        runCatching {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PENDING, text)
                .commit()
        }
        Timber.e(throwable, "Необработанное исключение")
    }

    /**
     * Сохранить отчёт вручную — для ошибок, которые мы перехватили сами
     * (например, при построении первого экрана). Формат тот же, что у
     * автоматического перехвата, поэтому экран показа читает его так же.
     */
    fun saveManual(context: Context, throwable: Throwable) {
        runCatching {
            val texts = AppLocale.contextFor(context, AppLocale.current(context))
            val sw = StringWriter()
            PrintWriter(sw).use { pw ->
                pw.println(texts.getString(R.string.crash_log_time, SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())))
                pw.println(texts.getString(R.string.crash_log_version, appVersion(context, texts)))
                pw.println(texts.getString(R.string.crash_log_android, android.os.Build.VERSION.RELEASE, android.os.Build.VERSION.SDK_INT))
                pw.println(texts.getString(R.string.crash_log_device, android.os.Build.MANUFACTURER, android.os.Build.MODEL))
                pw.println("---")
                throwable.printStackTrace(pw)
            }
            val text = sw.toString()
            File(context.filesDir, FILE_NAME).writeText(text)
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putString(KEY_PENDING, text).commit()
        }
    }

    /** Текст последнего падения, если оно ещё не показано человеку. */
    fun consumePending(context: Context): String? {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val text = prefs.getString(KEY_PENDING, null) ?: return null
        prefs.edit().remove(KEY_PENDING).apply()
        return text
    }

    /** Текст падения только для чтения (для экрана «сообщить об ошибке»). */
    fun lastCrash(context: Context): String? = runCatching {
        File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText()
    }.getOrNull()

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
        runCatching {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    private fun appVersion(context: Context, texts: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrDefault(texts.getString(R.string.crash_log_unknown))
}
