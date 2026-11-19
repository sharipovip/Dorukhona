// =============================================================================
//  Дорухона / Dorukhona — ПК-версия (Windows) для директора.
//
//  ВАЖНО: это ОТДЕЛЬНЫЙ Gradle-проект. Он лежит внутри репозитория, но НЕ
//  подключён к корневому settings.gradle.kts, поэтому релизная сборка
//  Android его не видит и не может из-за него сломаться.
//  Сборка ПК идёт своим workflow: .github/workflows/desktop-ci.yml
// =============================================================================

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        // Google Maven нужен и плагинам: часть androidx-артефактов лежит
        // только там (dl.google.com/dl/android/maven2).
        google()
        // Compose Multiplatform 1.7.3 — стабильная версия, все артефакты есть
        // на Maven Central. Репозиторий maven.pkg.jetbrains.space удалён:
        // сборка EXE падала с java.net.UnknownHostException на этом хосте
        // (прогон 44544075277), и Gradle не мог продолжить разрешение зависимостей.
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()

        // ПРИЧИНА ПАДЕНИЯ EXE (прогон 19.11.2026):
        //   Could not find androidx.annotation:annotation:1.8.0
        //   Could not find androidx.collection:collection:1.4.0
        //   Could not find androidx.lifecycle:lifecycle-*:2.8.5
        //   Could not find androidx.arch.core:core-common:2.2.0
        // Compose Multiplatform тянет androidx-артефакты через
        // *-internal-обёртки, а они публикуются ТОЛЬКО в Google Maven.
        // Пока здесь был один mavenCentral(), Gradle искал их в
        // repo.maven.apache.org и build падал на :packageExe.
        google()

        // Никаких dev-репозиториев JetBrains (maven.pkg.jetbrains.space):
        // на этом хосте был UnknownHostException. Все нужные версии
        // Compose 1.7.3 есть в Maven Central.
    }
}

rootProject.name = "dorukhona-desktop"
