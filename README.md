# Дорухона / Dorukhona — `com.darmon.app`

Offline-first Android-приложение для аптеки и аптечной сети: касса, склад, аналоги, дефицит, отчёты директора.
Языки интерфейса: **таджикский (основной)**, русский (второй).
Стек: **Kotlin · Jetpack Compose · MVVM + Clean · Room (SQLite) · Supabase (Postgres + Auth + RLS) · GitHub Actions**

## Документы

| Файл | Что внутри |
|---|---|
| [`docs/01_ПЛАН_И_ПРЕДЛОЖЕНИЯ.md`](docs/01_ПЛАН_И_ПРЕДЛОЖЕНИЯ.md) | Разбор ТЗ: 5 обязательных правок, архитектура, модули, sync engine, разрешение конфликтов остатков, схема БД с моими дополнениями, индексы, расчёт нагрузки на 100k, риски, план работ, 8 вопросов к тебе |
| [`docs/02_РЕГИСТРАЦИЯ_И_КЛЮЧИ.md`](docs/02_РЕГИСТРАЦИЯ_И_КЛЮЧИ.md) | На каких сайтах регистрироваться, что оттуда получить, полная таблица переменных: что в APK, что в GitHub Actions |
| [`docs/03_КЛЮЧИ_ПОШАГОВО_И_ПЛАН.md`](docs/03_КЛЮЧИ_ПОШАГОВО_И_ПЛАН.md) | Пошагово: какой сайт, какой секрет, куда сохранять + поэтапный план |
| [`docs/04_КАТАЛОГ_И_ДВУЯЗЫЧНОСТЬ.md`](docs/04_КАТАЛОГ_И_ДВУЯЗЫЧНОСТЬ.md) | Еженедельный автосбор каталога, двуязычность tg/ru, снапшот + дельты в Room, Supabase Storage |
| [`docs/05_ПОДКЛЮЧЕНИЕ_БЭКЕНДА.md`](docs/05_ПОДКЛЮЧЕНИЕ_БЭКЕНДА.md) | Подключение реального проекта Supabase: `db push`, проверочный SQL, Auth Hook, локальный мок шлюза, новые ключи `sb_publishable_/sb_secret_` |
| [`docs/06_СИНХРОНИЗАЦИЯ.md`](docs/06_СИНХРОНИЗАЦИЯ.md) | как работает синхронизация простыми словами: очередь, идемпотентность, дельты, задержки повторов |
| [`docs/07_СООТВЕТСТВИЕ_ТЗ.md`](docs/07_СООТВЕТСТВИЕ_ТЗ.md) | **Сверка ТЗ с кодом**: что реализовано, чем именно в коде, что отличается и почему |
| [`docs/08_УСТАНОВКА_APK_И_РЕЛИЗ.md`](docs/08_УСТАНОВКА_APK_И_РЕЛИЗ.md) | **Почему APK не ставился на телефон**: 4 корневые причины, что исправлено, как собрать и проверить подписанный релиз |
| [`.env.example`](.env.example) | Шаблон серверных/CLI-переменных (Supabase, FCM, SMTP) |
| [`local.properties.example`](local.properties.example) | Шаблон того, что попадает в APK (только 3 значения) |
| [`docs/09_ПРОВЕРКА_НА_ТЕЛЕФОНЕ.md`](docs/09_ПРОВЕРКА_НА_ТЕЛЕФОНЕ.md) | **Чек-лист проверки на телефоне** (Samsung A15) + ручные шаги: Resend/SMTP, Firebase, каталог |
| [`docs/10_GOOGLE_PLAY.md`](docs/10_GOOGLE_PLAY.md) | **Публикация в Play Console** шаг за шагом + `play/` (иконка 512, баннер, тексты RU/TG) |
| [`docs/privacy-policy.md`](docs/privacy-policy.md) | **Политика конфиденциальности** (хостится через GitHub Pages) |

## Статус

- [x] Разбор ТЗ, архитектура, модель данных, расчёт нагрузки на 100k+
- [x] Карта регистраций и переменных окружения
- [x] SQL-миграции Supabase (прогнаны на PostgreSQL 17, `./run_sql_test.sh`): **28 таблиц, 53 RLS-политики**
  - `0001_init` — ENUM-типы, индексы (GIN/trgm), партиционирование `sales`/`sale_items`/`stock_movements` по месяцам, триггер пересчёта остатка из журнала движений, авто-алерты дефицита, история цен
  - `0002_rls` — RLS, JWT-claims hook, запрет прямой правки остатка, аудит
  - `0003_catalog_pipeline` — версии каталога, источники, словарь терминов, `fn_catalog_manifest()`
  - `0004_seed_catalog` — двуязычный каталог: 24 препарата (`TJ-0001-2024` … `TJ-0101-2024`), 16 групп по АТХ
  - `0005_storage` — бакеты Supabase Storage (фото препаратов, накладные, снапшоты каталога) + RLS на `storage.objects`
- [x] Тесты безопасности `supabase/tests/10_rls_test.sql` — **30 проверок `test_assert`, все проходят**
- [x] Пайплайн каталога `tools/catalog/pipeline.py` (build / delta / verify / publish) + `.github/workflows/catalog-weekly.yml` (cron `0 3 * * 1` — каждый понедельник)
- [x] Каркас Android `com.darmon.app` — Gradle, Hilt, Compose, Room, WorkManager, локализация tg (основной) + ru, CI
- [x] **Room-слой**: две БД (`catalog.db` — справочники, `app.db` — остатки/чеки/очередь),
      9 Entity в `app.db` (v2) + 4 Entity в `catalog.db`, 6 DAO, `CatalogUpdater` (снапшот + дельта с проверкой sha256
      и одной транзакцией), деньги и количества в целых числах, Hilt-модуль, `MIGRATION_1_2`
- [x] **Sync Engine**: `SyncEngine` (каталог → отправка → приём), `SyncWorker` на WorkManager
      (каждые 15 минут + сразу после продажи + при появлении сети), идемпотентность по `client_uuid`,
      растущая задержка повторов (30 с → 1 ч), проверка `sha256` перед применением каталога,
      живая полоса «N чеков не отправлено» с кнопкой «отправить сейчас», два режима шлюза
      (прямой Supabase REST с `sb_publishable_/sb_secret_`)
- [x] **Supabase-интеграция**: Auth (вход, регистрация организации, сброс пароля по e-mail, офлайн-вход
      по последней сессии), PostgREST-репозитории, демо-наполнение при первом старте
- [x] **Локализация без перезапуска**: `AppLocale` на `CompositionLocal` + `AppCompatDelegate`, 135 строк
      в каждом из трёх наборов (`values`, `values-tg`, `values-ru`), переключатель `ТҶ / РУ` на экране входа
- [x] **Ролевая модель**: `PermissionMatrix` (director / manager / pharmacist / cashier / accountant),
      `DarmonNavHost` скрывает экраны и вкладки по роли, read-only режим для ролей без права на склад
- [x] **Касса** `ui/pos`: поиск по двум языкам с задержкой 250 мс, аналоги в один тап,
      **автоматический блок аналогов в наличии при остатке 0**, карточка препарата, сканер штрихкодов
      (CameraX + ML Kit, офлайн), открытие/закрытие смены, скидки, корзина с правилом «не больше остатка»,
      оплата наличными/картой/QR, цифровой чек с отправкой через `Intent.ACTION_SEND`
- [x] **Склад** `ui/screens/InventoryScreen`: KPI-карточки, вкладки Все / Дефицит / Сроки (FEFO) / Автозаказ,
      приход (партии), списание, ревизия, добавление своего препарата, выгрузка заказа поставщику
- [x] **Чеки** `ui/screens/ReceiptsScreen`: живой список из Room, бейджи статуса синхронизации, детализация, отправка чека
- [x] **Панель директора** `ui/screens/DirectorScreen`: периоды Сегодня / 7д / 30д / Всё время, фильтр по филиалу,
      выручка / себестоимость / валовая прибыль / маржа / число чеков / средний чек, разбивка по способам оплаты,
      топ-5 препаратов, оценка склада, экспорт налогового CSV + текст, сотрудники (создание/блокировка), филиалы
- [x] ~~Cloudflare Worker~~ — удалён из поставки (Supabase используется напрямую)
- [x] **CI упрощён**: одна кнопка **Run workflow** в workflow «Android» → подписанный
      Release APK/AAB → Releases. Jobs «Тесты» и «Проверка на эмуляторе» убраны —
      проверка запуска выполняется на телефоне (см. `docs/09_ПРОВЕРКА_НА_ТЕЛЕФОНЕ.md`)
- [x] **Подписанный релиз собран и проверен**: `app-release.apk` (43.3 МБ) и `app-release.aab` (28.4 МБ),
      `com.darmon.app`, versionCode 10 / versionName 1.0.0, `debuggable=false`, подпись v1 + v2 + v3
- [x] Секреты в GitHub Actions (URL, ключи, подпись) — подключены; миграции Supabase применены, Auth Hook включён
- [ ] Публикация в Play Console (финальная настройка — вручную, когда всё проверено на телефоне)

## Зафиксированные решения

- **Пакет остаётся `com.darmon.app`.** Специально НЕ переименовываем: `google-services.json`
  и подпись завязаны на него, база и пуш-уведомления работают как есть.
  Переименование (если когда-нибудь понадобится) — один раз перед публикацией в Play:
  обновить `google-services.json` под новый пакет + найти/заменить вхождения + новая сборка.
- **Бренд — «Дорухона»** (экранные названия, лаунчер, строки, `Dorukhona-1.0.N.apk`).
- **Сборка только через GitHub Actions** (`.github/workflows/android-ci.yml`):
  одна кнопка **Run workflow** → подписанный Release APK/AAB → GitHub Releases (`Dorukhona-1.0.N.apk/.aab`).
  Локальное JDK/SDK не требуется. В репозитории нет `local.properties`, `*.jks`, `google-services.json`.

## Быстрый старт для разработчика

```bash
# 1. Проверить SQL-миграции и тесты RLS локально (нужен postgres + sudo)
./run_sql_test.sh

# 2. Приложение (проект лежит в корне репозитория — app/, gradlew, gradle/)
cp local.properties.example local.properties   # заполнить SUPABASE_URL / ANON_KEY
gradle wrapper --gradle-version 8.11.1            # один раз, если нет ./gradlew
./gradlew assembleDebug
```

```bash
# 3. Локальный мок шлюза (опционально, для разработки)
python3 tools/mock-worker/server.py --port 8787
curl http://localhost:8787/health -H "apikey: local-dev"

# 4. Каталог лекарств
cd tools/catalog
python3 pipeline.py build  --source-dir data/incoming --out build
python3 pipeline.py delta  --out build --previous state/prev
python3 pipeline.py verify --out build
```

## Подписанный релиз

```bash
export KEYSTORE_FILE=/path/to/release.jks      # или прописать в local.properties
export KEYSTORE_PASSWORD=...  KEY_ALIAS=...  KEY_PASSWORD=...

./gradlew assembleRelease bundleRelease \
  -PVERSION_CODE=10 -PVERSION_NAME=1.0.0
```

Проверка артефакта:

```bash
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
# Verifies / v1: true / v2: true / v3: true
```

Ключи подписи перечислены в `local.properties.example` и в документах `docs/02` и `docs/03`.
Файл `local.properties` **не коммитится** — на GitHub Actions он генерируется из Repository Secrets.

## Технологии

Kotlin · Jetpack Compose · MVVM + Clean Architecture · Room (SQLite) · WorkManager ·
Supabase (PostgreSQL + Auth + RLS + Storage) · GitHub Actions
