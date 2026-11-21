import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}

// Версию можно передать из GitHub Actions: -PappVersion=1.2.0
// jpackage принимает только цифры через точку, поэтому лишнее отрезаем.
val rawVersion: String = (findProperty("appVersion") as String?) ?: "1.0.0"
val appVersion: String = rawVersion.trim().removePrefix("v").ifBlank { "1.0.0" }

group = "com.darmon.desktop"
version = appVersion

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(compose.components.resources)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    implementation("io.ktor:ktor-client-core:3.0.3")
    implementation("io.ktor:ktor-client-okhttp:3.0.3")
    implementation("io.ktor:ktor-client-content-negotiation:3.0.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.0.3")
}

compose.desktop {
    application {
        mainClass = "com.darmon.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "Dorukhona"
            packageVersion = appVersion
            // ASCII-метаданные обходят ошибку кодировки аргументов jpackage на Windows.
            description = "Dorukhona pharmacy management for directors"
            vendor = "Dorukhona"
            copyright = "Copyright Dorukhona"

            windows {
                // Одна и та же иконка, что и у APK — см. docs/16_ПК_ВЕРСИЯ.md
                iconFile.set(project.file("icons/dorukhona.ico"))
                menuGroup = "Dorukhona"
                // Ярлык на рабочем столе и в меню «Пуск»
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "7C1B5F1E-3E4A-4E2B-9C0D-2A7F5C6D8E90"
            }
        }
    }
}
