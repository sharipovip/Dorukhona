import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// ---------------------------------------------------------------------------
//  Пуш-уведомления (Firebase Cloud Messaging) подключаются ТОЛЬКО если в
//  проекте есть google-services.json.
//
//  Зачем так: плагин com.google.gms.google-services падает с непонятной
//  ошибкой «File google-services.json is missing», если файла нет. Без этой
//  проверки любая сборка без Firebase была бы сломана.
//
//  Как включить: положить google-services.json в app/ (или задать
//  секрет GOOGLE_SERVICES_JSON в GitHub — тогда его создаст CI).
// ---------------------------------------------------------------------------
val hasFirebaseConfig = file("google-services.json").exists()
if (hasFirebaseConfig) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
    logger.lifecycle("[Дорухона] Firebase подключён — пуш-уведомления включены")
} else {
    logger.lifecycle("[Дорухона] google-services.json не найден — сборка без пуш-уведомлений")
}

// ---------------------------------------------------------------------------
//  Секреты читаются из local.properties (в .gitignore) или из переменных
//  окружения (GitHub Actions). В BuildConfig попадают только публичные значения.
// ---------------------------------------------------------------------------
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun cfg(key: String, fallback: String = ""): String =
    project.findProperty(key)?.toString()?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: fallback

/**
 * Значение для buildConfigField.
 *
 * Люди часто вставляют секреты вместе с кавычками или пробелами по краям.
 * Без экранирования это ломает генерацию BuildConfig («незакрытая строка»),
 * и сборка падает на ровном месте. Здесь чистим и экранируем всё опасное.
 *
 * Адрес Supabase дополнительно приводится к виду https://project.supabase.co —
 * из панели его часто копируют вместе с хвостом /rest/v1/.
 */
fun cfgString(key: String, fallback: String = ""): String {
    var value = cfg(key, fallback).trim()
    // срезаем обрамляющие кавычки, если их вставили вместе со значением
    if (value.length >= 2 &&
        ((value.startsWith("\"") && value.endsWith("\"")) ||
         (value.startsWith("'") && value.endsWith("'")))
    ) {
        value = value.substring(1, value.length - 1).trim()
    }
    if (key == "SUPABASE_URL" || key == "API_BASE_URL") {
        value = value.trimEnd('/')
        if (value.endsWith("/rest/v1")) value = value.removeSuffix("/rest/v1").trimEnd('/')
        if (value.endsWith("/rest")) value = value.removeSuffix("/rest").trimEnd('/')
    }
    return value.replace("\\", "\\\\").replace("\"", "\\\"")
}

val resolvedVersionCode: Int = cfg("VERSION_CODE").toIntOrNull() ?: 2
val resolvedVersionName: String = cfg("VERSION_NAME", "1.0.0")
val enableR8Minify: Boolean = cfg("R8_MINIFY", "true").toBooleanStrictOrNull() ?: true

// Room выгружает схему БД в app/schemas — по ней потом пишутся миграции.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.darmon.app"
    compileSdk = 35

    defaultConfig {
        // Только реальные архитектуры телефонов. x86/x86_64 нужны лишь
        // эмулятору — без них APK почти вдвое легче, на устройствах разницы нет.
        applicationId = "com.darmon.app"
        minSdk = 24
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resourceConfigurations += listOf("tg", "ru")

        buildConfigField("String", "SUPABASE_URL", "\"${cfgString("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${cfgString("SUPABASE_ANON_KEY")}\"")
        buildConfigField("String", "API_KEY", "\"${cfgString("API_KEY", cfg("SUPABASE_ANON_KEY"))}\"")
        buildConfigField("String", "API_BASE_URL", "\"${cfgString("API_BASE_URL")}\"")
        buildConfigField("String", "SENTRY_DSN", "\"${cfgString("SENTRY_DSN")}\"")
        buildConfigField("String", "DEFAULT_LOCALE", "\"tg\"")
    }

    signingConfigs {
        // GitHub Actions кладёт расшифрованный keystore в KEYSTORE_FILE,
        // но для локальной проверки удобнее абсолютный KEYSTORE_PATH.
        val keystorePath = cfg("KEYSTORE_FILE").ifBlank { cfg("KEYSTORE_PATH") }
        val keystoreFile = if (keystorePath.isNotBlank()) rootProject.file(keystorePath) else null
        if (keystoreFile != null && keystoreFile.exists()) {
            create("release") {
                storeFile = keystoreFile
                storePassword = cfg("KEYSTORE_PASSWORD")
                keyAlias = cfg("KEY_ALIAS")
                keyPassword = cfg("KEY_PASSWORD")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // Суффикс ".debug" специально НЕ используется.
            //
            // Причина: Firebase сопоставляет приложение с google-services.json
            // по имени пакета. В файле зарегистрирован ровно «com.darmon.app»,
            // а с суффиксом получается «com.darmon.app.debug» — и сборка падает:
            // «No matching client found for package name».
            //
            // Чтобы отличить отладочную сборку, достаточно versionNameSuffix:
            // он виден в настройках телефона и при этом не меняет пакет.
            versionNameSuffix = "-debug"
            isMinifyEnabled = false

            // ------------------------------------------------------------------
            //  Отладочная сборка содержит x86_64 дополнительно к ARM.
            //
            //  Зачем: release-сборка намеренно оставлена только под ARM (APK
            //  вдвое легче, на телефонах разницы нет). Но тогда её нельзя
            //  поставить ни на один эмулятор x86_64 — а именно на x86_64
            //  работает большинство локальных эмуляторов и часть раннеров CI.
            //  Debug APK уходит только в тесты, на телефон его никто не ставит,
            //  поэтому лишняя архитектура ничего не стоит.
            //
            //  Проверка запуска в CI (задание smoke) использует arm64-v8a,
            //  то есть проверяет ровно ту архитектуру, что и на телефоне.
            // ------------------------------------------------------------------
            ndk {
                abiFilters.clear()
                abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a", "x86_64"))
            }
        }
        release {
            // Release никогда не подписываем временным debug.keystore: на CI он
            // может меняться между запусками, и Android запретит обновление поверх.
            // Если постоянный release keystore не настроен, лучше завершить сборку
            // с ясной ошибкой, чем выдать APK с неповторяемой подписью.
            signingConfig = signingConfigs.findByName("release")
                ?: throw GradleException(
                    "Release keystore is required. Set KEYSTORE_FILE/KEYSTORE_PATH and signing secrets."
                )
            isMinifyEnabled = enableR8Minify
            isShrinkResources = enableR8Minify
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        // java.time на minSdk 24 требует десугаризации — иначе краш на Android 7
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.RequiresOptIn")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/INDEX.LIST",
            "/META-INF/DEPENDENCIES",
        )
        jniLibs {
            // .so лежат распакованными: старт быстрее, MMAP работает напрямую,
            // меньше риск «сбой при открытии» на бюджетных телефонах.
            useLegacyPackaging = false
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    // Библиотека FCM подключена всегда — она не требует google-services.json
    // и весит немного. Сам плагин google-services включается только при
    // наличии файла (см. выше). Без конфига код просто не активируется.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // DI
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)

    // Локальная БД (офлайн-ядро)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.room.paging)
    ksp(libs.room.compiler)

    // Фоновая синхронизация
    implementation(libs.work.runtime.ktx)
    implementation(libs.datastore.preferences)

    // Сеть. Supabase дёргается напрямую по REST/Auth (см. SupabaseCloudApi) —
    // SDK supabase-kt не нужен, а его автозапуск через androidx.startup
    // падал при старте приложения на релизных сборках.
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.logging)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Касса: сканер штрихкодов
    // ZXing вместо ML Kit: распознаёт те же штрихкоды офлайн, но весит
    // ~500 КБ вместо ~30 МБ. ML Kit раздувал dex настолько, что сборка
    // не проходила на слабых машинах и APK получался огромным.
    implementation(libs.zxing.core)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)

    implementation(libs.timber)

    // Крашлитика (DSN приходит из local.properties / GitHub Secrets)
    implementation(libs.sentry.android)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.room.testing)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.compose.ui.test.junit4)
}
