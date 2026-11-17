# --- Kotlin / Coroutines ---
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
-dontwarn kotlinx.coroutines.**

# --- kotlinx.serialization ---
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.darmon.app.**$$serializer { *; }
-keepclassmembers class com.darmon.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.darmon.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# --- Room ---
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# --- Hilt / Dagger ---
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }

# --- Сеть: Ktor 3 / OkHttp ---
# (supabase-kt в проекте не используется: сеть идёт через REST в SupabaseCloudApi)
-dontwarn io.ktor.**
-keep class io.ktor.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.slf4j.**

# --- Sentry ---
-keepattributes LineNumberTable,SourceFile
-dontwarn io.sentry.**

# --- ML Kit & CameraX ---
-keep class com.google.android.libraries.barhopper.** { *; }

# ---------------------------------------------------------------------------
#  ZXing (сканер штрихкодов).
#  Библиотека почти вся статическая, но часть декодеров подгружается по имени —
#  без этих строк R8 может их выкинуть, и сканер перестанет видеть коды.
# ---------------------------------------------------------------------------
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**
