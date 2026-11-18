# Дорухона — Cloudflare Worker (`dorukhona-gateway`)

Продакшн-шлюз между приложением и Supabase. Контракт тот же, что у локального
мока (`tools/mock-worker/server.py`) — приложение не различает.

**Зачем он есть:** телефоны не ходят в Supabase напрямую; `service_role` лежит
только здесь; манифест каталога кэшируется на edge (5 минут), файлы отдаются
только по актуальным опубликованным ключам (бакет `snapshots` наружу закрыт);
`/v1/sync/push` идемпотентен по `processed_operations`.

## Что он делает

| Маршрут | Назначение |
|---|---|
| `GET /health` | живость |
| `GET /v1/catalog/manifest` | версия каталога + sha256 снапшота/дельты (edge cache 5 мин) |
| `GET /v1/catalog/file/<name>` | файл каталога (только ключи текущего манифеста) |
| `POST /v1/sync/push` | чеки/движения/возвраты/сотрудники — идемпотентно |
| `GET /v1/sync/pull?pharmacy_id=<uuid>&since=<iso>` | дельта остатков филиала (до 500) |
| `GET /v1/reference/pharmacies` | публичный минимум для входа |

Продажа применяется атомарно «по шагам»: `sales` (upsert по стабильному id) →
`sale_items` → отрицательное движение в `stock_movements` (триггер БД сам
пересчитывает остаток). Возврат зеркально: `sale_returns` → `sale_return_items` →
положительное движение. `staff_upsert` — upsert в `staff_profiles`.

## Деплой (один раз)

1. Cloudflare → **My Profile → API Tokens → Create Token** → шаблон «Edit Cloudflare
   Workers». Скопируй токен и ваш Account ID (справа в дашборде).
2. GitHub → репозиторий → **Settings → Secrets and variables → Actions**:
   - `CLOUDFLARE_API_TOKEN` = тот токен;
   - `CLOUDFLARE_ACCOUNT_ID` = ваш Account ID.
3. Секрет воркера ставится автоматически из GitHub-секрета `SUPABASE_SERVICE_ROLE_KEY`
   при каждом деплое (шаг «Секрет воркера» в workflow). Вручную — только если захочешь:
   дашборд Cloudflare → Workers & Pages → `dorukhona-gateway` → Settings →
   Variables and secrets → Add secret.
4. Проверить: `curl https://dorukhona-gateway.<subdomain>.workers.dev/health`
   (поддомен виден в дашборде после первого деплоя).
5. В APK прописать адрес воркера: `API_BASE_URL=https://dorukhona-gateway.<subdomain>.workers.dev`
   — в GitHub Secrets (`API_BASE_URL`), он же попадает в `local.properties` при CI.
   Секрет `API_BASE_URL` уже есть в списке секретов CI.

## Деплой (каждый push)

Workflow `.github/workflows/cloudflare-worker.yml` автоматически выкатывает
воркер и обновляет его секрет `SUPABASE_SERVICE_ROLE_KEY` из одноимённого
GitHub-секрета — запускается при изменении `cloudflare-worker/**`
(или вручную: Actions → «Cloudflare Worker (deploy)» → Run workflow).
Ничего в терминале делать не нужно.

`SUPABASE_URL` в `wrangler.toml` — ref твоего проекта (`nfvduzoouqbgnzqqaupz`);
если проект переедет — поправь одну строку.

## Сколько это выдерживает

| Уровень | Лимит | Что значит для сети аптек |
|---|---|---|
| Cloudflare **Free** | 100 000 запросов/день, 10 мс CPU | при ~15-минутной синхронизации это **сотни аптек** |
| Supabase **Free** | 500 МБ БД, 1 ГБ Storage | узкое место: **~10–20 аптек** |
| Supabase **Pro** ($25/мес) | 8 ГБ БД, 100 ГБ Storage | **сотни–тысячи аптек**; воркер тот же |

Вывод: масштабирование упирается в Supabase, не в воркер. Edge-кэш манифеста
снимает львиную долю повторяющихся запросов на прочтение каталога.

## Локальная проверка контракта без Cloudflare

```bash
python3 tools/mock-worker/server.py --port 8787   # тот же контракт
API_BASE_URL=http://10.0.2.2:8787 ./gradlew assembleDebug
```
