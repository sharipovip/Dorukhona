package com.darmon.app.di

import com.darmon.app.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.http.HttpHeaders
import io.ktor.http.headers
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideHttpClient(json: Json): HttpClient = HttpClient(OkHttp) {
        expectSuccess = true               // 4xx/5xx — исключение, а не тихо пустой ответ
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 30_000
            socketTimeoutMillis = 30_000
        }
        install(Logging) {
            // В релизе тело запроса не логируем: в нём суммы и состав чека
            level = if (BuildConfig.DEBUG) LogLevel.INFO else LogLevel.NONE
            // INFO может включать заголовки даже без тела. Никогда не писать
            // токены, ключи и cookies в журналы debug-сборки.
            sanitizeHeader { name ->
                name.equals(HttpHeaders.Authorization, ignoreCase = true) ||
                    name.equals(HttpHeaders.Cookie, ignoreCase = true) ||
                    name.equals(HttpHeaders.SetCookie, ignoreCase = true) ||
                    name.equals("apikey", ignoreCase = true) ||
                    name.equals("x-api-key", ignoreCase = true)
            }
        }
        defaultRequest {
            headers {
                append("apikey", BuildConfig.API_KEY)
                append("x-api-key", BuildConfig.API_KEY)
                append(HttpHeaders.UserAgent, "Dorukhona/${BuildConfig.VERSION_NAME} (Android)")
                append(HttpHeaders.AcceptLanguage, "tg, ru;q=0.8")
            }
        }
    }

    @Provides
    @Singleton
    @BaseUrl
    fun provideBaseUrl(): String = BuildConfig.API_BASE_URL

    @Provides
    @Singleton
    @AppVersion
    fun provideAppVersion(): String = BuildConfig.VERSION_NAME
}
