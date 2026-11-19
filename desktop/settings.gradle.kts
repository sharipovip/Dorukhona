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
        // Compose Multiplatform берётся из стабильного Maven Central,
        // dev-репозиторий оставлен на случай отладки предрелизных версий.
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
}

rootProject.name = "dorukhona-desktop"
