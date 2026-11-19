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
        // Compose Multiplatform 1.7.3 — стабильная версия, все артефакты есть
        // на Maven Central. Репозиторий maven.pkg.jetbrains.space удалён:
        // сборка EXE падала с java.net.UnknownHostException на этом хосте
        // (прогон 44544075277), и Gradle не мог продолжить разрешение зависимостей.
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // Никаких dev-репозиториев JetBrains: только Maven Central.
        // Если когда-нибудь понадобится предрелизная версия Compose —
        // добавляйте репозиторий вместе с retry-обёрткой в workflow.
    }
}

rootProject.name = "dorukhona-desktop"
