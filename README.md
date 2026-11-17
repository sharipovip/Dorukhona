# Dorukhona — Аптека (Android)

Полное Android-приложение аптеки. Kotlin + Jetpack Compose + MVVM, Offline-First (SQLite Room), двуязычное TG/RU, работает на демо-данных без бэкенда. Бэкенд Supabase подключается позже без переписывания экранов.

## Как собрать через GitHub Actions (APK + AAB)

1. Загрузи этот проект в GitHub: создай репозиторий **Dorukhona**, загрузи все файлы (включая скрытую папку `.github`).
2. Открой вкладку **Actions** → **Build Dorukhona APK and AAB** → **Run workflow** (или просто сделай push в `main`).
3. Дождись зелёной галочки (~5-10 минут).
4. Итоговые APK и AAB появятся в разделе **Releases** (справа на странице репозитория → Releases → последний релиз):
   - **Dorukhona-….apk** — установи на телефон для проверки
   - **Dorukhona-….aab** — для загрузки в Google Play (после подписи)
   
   (Файлы публикуются в Releases, чтобы не расходовать лимит хранилища артефактов Actions.)

## Демо-аккаунты (пароль у всех: 1234)

| Логин | Роль | Что видит |
|---|---|---|
| `director` | Директор | Всё: касса, склад, деньги, сотрудники |
| `head` | Заведующий | Касса + склад + закупки |
| `cashier` | Кассир | Только кассу |

## Что внутри (28 экранов)

Вход/регистрация/сброс пароля · Касса (поиск, сканер штрихкода, корзина, чек, **умные аналоги при нулевом остатке**) · Склад (остатки, приход, списание, ревизия, низкие остатки, сроки годности, список закупки) · Директор (выручка, отчёты, сотрудники, цены, филиалы) · История продаж · Синхронизация оффлайн · Уведомления · Настройки (язык TG/RU) · Обновление базы лекарств.

## Подключение бэкенда позже

Открой `app/src/main/java/com/dorukhona/app/core/BackendConfig.kt` и впиши Supabase URL + Anon Key, Cloudflare API URL и Resend ключ. Затем замени `AppRepository` (Mock/Room) на Supabase-запросы — экраны менять не нужно.

## Еженедельное обновление базы

Скрипт `scripts/weekly_update.py` + GitHub Actions по расписанию (каждый понедельник) собирает справочник лекарств в `scripts/medicines_db.json`. Приложение скачивает обновление на экран «Обновление базы».

## Структура

```
app/src/main/java/com/dorukhona/app/
  MainActivity.kt, DorukhonaApp.kt
  domain/Models.kt
  data/local/AppDatabase.kt   (SQLite Room)
  data/mock/MockData.kt       (демо-данные)
  data/repository/            (слой данных — сюда встанет Supabase)
  ui/screens/                 (все экраны)
  ui/navigation/              (навигация)
  ui/i18n/                    (таджикский / русский)
  core/BackendConfig.kt       (ключи бэкенда — заполнить позже)
.github/workflows/            (сборка APK/AAB + еженедельное обновление)
scripts/weekly_update.py
```
