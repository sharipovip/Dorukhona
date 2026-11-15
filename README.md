# Дорухона / Dorukhona — `com.darmon.app`

Offline-first Android-приложение для аптеки и аптечной сети: касса, склад, аналоги, дефицит, отчёты директора.
Языки интерфейса: **таджикский (основной)**, русский (второй).
Стек: **Kotlin · Jetpack Compose · MVVM + Clean · Room (SQLite) · Supabase (Postgres + Auth + RLS) · Cloudflare (Workers, R2) · GitHub Actions**

## Документы

| Файл | Что внутри |
|---|---|
| [`docs/01_ПЛАН_И_ПРЕДЛОЖЕНИЯ.md`](docs/01_ПЛАН_И_ПРЕДЛОЖЕНИЯ.md) | Разбор ТЗ: 5 обязательных правок, архитектура, модули, sync engine, разрешение конфликтов остатков, схема БД с моими дополнениями, индексы, расчёт нагрузки на 100k, риски, план работ, 8 вопросов к тебе |
| [`docs/02_РЕГИСТРАЦИЯ_И_КЛЮЧИ.md`](docs/02_РЕГИСТРАЦИЯ_И_КЛЮЧИ.md) | На каких сайтах регистрироваться, что оттуда получить, полная таблица переменных: что в APK, что в Cloudflare Worker, что в GitHub Actions |
| [`docs/03_КЛЮЧИ_ПОШАГОВО_И_ПЛАН.md`](docs/03_КЛЮЧИ_ПОШАГОВО_И_ПЛАН.md) | Пошагово: какой сайт, какой секрет, куда сохранять + поэтапный план |
| [`docs/04_КАТАЛОГ_И_ДВУЯЗЫЧНОСТЬ.md`](docs/04_КАТАЛОГ_И_ДВУЯЗЫЧНОСТЬ.md) | Еженедельный автосбор каталога, двуязычность tg/ru, снапшот + дельты в Room, Supabase Storage |
| [`docs/05_ПОДКЛЮЧЕНИЕ_БЭКЕНДА.md`](docs/05_ПОДКЛЮЧЕНИЕ_БЭКЕНДА.md) | Подключение реального проекта Supabase: `db push`, проверочный SQL, Auth Hook, локальный мок шлюза, новые ключи `sb_publishable_/sb_secret_` |
| [`docs/06_СИНХРОНИЗАЦИЯ.md`](docs/06_СИНХРОНИЗАЦИЯ.md) | как работает синхронизация простыми словами: очередь, идемпотентность, дельты, задержки повторов |
| [`.env.example`](.env.example) | Шаблон серверных/CLI-переменных (Supabase, Cloudflare, R2, FCM, SMTP) |
| [`local.properties.example`](local.properties.example) | Шаблон того, что попадает в APK (только 3 значения) |

## Статус

- [x] Разбор ТЗ, архитектура, модель данных, расчёт нагрузки на 100k+
- [x] Карта регистраций и переменных окружения
- [x] SQL-миграции Supabase (прогнаны на PostgreSQL 17, `./run_sql_test.sh`):
  - `0001_init` — 26 таблиц, ENUM-типы, индексы (GIN/trgm), партиционирование `sales`/`sale_items`/`stock_movements` по месяцам, триггер пересчёта остатка из журнала движений, авто-алерты дефицита, история цен
  - `0002_rls` — RLS на 22 таблицах, JWT-claims hook, запрет прямой правки остатка, аудит
  - `0003_catalog_pipeline` — версии каталога, источники, словарь терминов, `fn_catalog_manifest()`
  - `0004_seed_catalog` — двуязычный каталог: 24 препарата, 16 групп аналогов
  - `0005_storage` — бакеты Supabase Storage (фото препаратов, накладные, снапшоты каталога) + RLS-политики на `storage.objects`
- [x] Тесты безопасности `supabase/tests/10_rls_test.sql` — **36 проверок, все проходят**
- [x] Пайплайн каталога `tools/catalog/pipeline.py` (build / delta / verify / publish) + `.github/workflows/catalog-weekly.yml`
- [x] Каркас Android `com.darmon.app` — Gradle, Hilt, Compose, Room, WorkManager, локализация tg (основной) + ru, CI
- [x] **Room-слой (этап 3)**: две БД (`catalog.db` — справочники, `app.db` — остатки/чеки/очередь),
      8 Entity, 5 DAO, `CatalogUpdater` (снапшот + дельта с проверкой sha256 и одной транзакцией),
      репозитории `CatalogRepository` (поиск на двух языках + аналоги только с остатком > 0)
      и `SalesRepository` (чек + позиции + списание + очередь — одной транзакцией),
      деньги и количества в целых числах, Hilt-модуль, JVM-тесты
- [x] **Sync Engine (этап 4)**: `SyncEngine` (каталог → отправка → приём), `SyncWorker` на WorkManager
      (каждые 15 минут + сразу после продажи + при появлении сети), идемпотентность по `client_uuid`,
      растущая задержка повторов (30 с → 1 ч), проверка `sha256` перед применением каталога,
      живая полоса «N чеков не отправлено» с кнопкой «отправить сейчас»
- [x] **Касса (этап 5, часть 1)**: рабочий экран на реальных данных — поиск с задержкой 250 мс по двум языкам,
      аналоги в один тап, корзина с правилом «не больше остатка», оплата наличными/картой,
      скан штрихкода камерой (ML Kit, офлайн), живая полоса синхронизации
- [ ] Экраны: вход через Supabase Auth, склад (дефицит/сроки/приёмка), панель директора
- [ ] Cloudflare Worker (шлюз, bulk-push, presigned R2, FCM) + релиз в Google Play

## Быстрый старт для разработчика

```bash
# 1. Проверить SQL-миграции и тесты RLS локально (нужен postgres + sudo)
./run_sql_test.sh

# 2. Приложение
cd android
cp ../local.properties.example local.properties   # заполнить SUPABASE_URL / ANON_KEY
gradle wrapper --gradle-version 8.11.1            # один раз, если нет ./gradlew
./gradlew assembleDebug
```

```bash
# 3. Локальный мок шлюза (вместо Cloudflare Worker)
python3 tools/mock-worker/server.py --port 8787
curl http://localhost:8787/health -H "apikey: local-dev"

# 4. Каталог лекарств

cd tools/catalog
python3 pipeline.py build  --source-dir data/incoming --out build
python3 pipeline.py delta  --out build --previous state/prev
python3 pipeline.py verify --out build
```

## Технологии

Kotlin · Jetpack Compose · MVVM + Clean Architecture · Room (SQLite) · WorkManager ·
Supabase (PostgreSQL + Auth + RLS + Storage) · Cloudflare (Workers, WAF) · GitHub Actions
