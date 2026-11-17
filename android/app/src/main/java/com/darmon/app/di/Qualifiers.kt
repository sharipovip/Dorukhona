package com.darmon.app.di

import javax.inject.Qualifier

/** Адрес шлюза (Cloudflare Worker или локальный мок). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class BaseUrl

/** Ключ, который уходит шлюзу в заголовке apikey (publishable-ключ Supabase). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApiKey

/** Версия приложения — уходит шлюзу, чтобы старые APK были видны в статистике. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppVersion
