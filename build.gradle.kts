plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    // Плагин Firebase объявлен здесь, но НЕ применяется ко всем модулям.
    // Приложение включает его само — и только если есть google-services.json.
    alias(libs.plugins.google.services) apply false
}
