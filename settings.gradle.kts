pluginManagement {
    // KSP marker находится на Plugin Portal, но broad com.google.* фильтр
    // направлял Gradle сначала в Google Maven и мешал разрешить marker в CI.
    // Используем опубликованный implementation напрямую.
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "com.google.devtools.ksp" -> useModule("com.google.devtools.ksp:symbol-processing-gradle-plugin:${requested.version}")
                "com.google.dagger.hilt.android" -> useModule("com.google.dagger:hilt-android-gradle-plugin:${requested.version}")
            }
        }
    }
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
