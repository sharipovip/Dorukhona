pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Dorukhona"

// Пока один модуль. Модульная нарезка (:core:database, :core:domain, :core:data,
// :core:sync, :feature:pos, :feature:inventory, :feature:director, ...) добавляется
// вместе со слоями данных — иначе получится 16 пустых модулей без кода.
include(":app")
