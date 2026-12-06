# Дорухона — Cloudflare Worker (`dorukhona-gateway`)

Продакшн-шлюз между приложением и Supabase. Контракт тот же, что у локального
мока (`tools/mock-worker/server.py`) — приложение не различает.

## Модель безопасности

Телефон передаёт Supabase access token в заголовке:

```text
Authorization: Bearer <access_token>
```

Worker сначала проверяет токен через Supabase Auth и находит активный
`staff_profiles`. Только после этого разрешаются sync-запросы. `org_id`,
`pharmacy_id`, роль и сотрудник дополнительно проверяются в database RPC; поля
из JSON не могут выдать пользователю права другой организации.

`SUPABASE_SERVICE_ROLE_KEY` находится только в Cloudflare Worker. Он используется
для контролируемого server-side lookup и каталога, но не считается личностью
пользователя. Критические операции передаются в Supabase с пользовательским JWT.

## Маршруты

| Маршрут | Auth | Назначение |
|---|---|---|
| `GET /health` | нет | живость |
| `GET /v1/catalog/manifest` | нет | опубликованный каталог, edge cache 5 мин |
| `GET /v1/catalog/file/<name>` | нет | только файл из текущего манифеста |
| `POST /v1/sync/push` | JWT | атомарные продажи, custom medicine, движения, возвраты, staff operations |
| `GET /v1/sync/pull?pharmacy_id=<uuid>&cursor=<token>` | JWT | tenant-изолированная дельта остатков |
| `GET /v1/director/dashboard?pharmacy_id=<uuid>&since=<iso>` | JWT директора | один агрегированный ответ для ПК, edge cache 15 сек |
| `GET /v1/reference/pharmacies` | JWT | филиалы только организации текущего сотрудника |
| `POST /v1/admin/staff` | JWT директора | создание Auth-пользователя и staff profile одной защищённой операции |

`cursor` имеет формат `server_updated_at|id`; старый параметр `since` принимается
для совместимости. Максимум одной push-посылки — 100 операций и 2 MiB.

## Атомарность

Worker не пишет продажу, позиции и движения отдельными REST-запросами. Каждая
операция передаётся в `public.apply_sync_operation_v1`, где в одной транзакции:

- проверяется `auth.uid()`, staff, организация, аптека и роль;
- резервируется `processed_operations.client_uuid`;
- создаются чек/позиции/движения или возврат/движения;
- результат записывается в idempotency marker;
- при ошибке откатываются все side effects.

Повтор с тем же `client_uuid` возвращает `duplicate` и не уменьшает остаток
повторно.

## Деплой (один раз)

1. Cloudflare → **My Profile → API Tokens → Create Token** → шаблон «Edit Cloudflare
   Workers». Скопируй токен и Account ID.
2. В основном GitHub-репозитории установи:
   - `CLOUDFLARE_API_TOKEN`;
   - `CLOUDFLARE_ACCOUNT_ID`;
   - `SUPABASE_SERVICE_ROLE_KEY` — только как GitHub secret.
3. Workflow устанавливает `SUPABASE_SERVICE_ROLE_KEY` в Worker. Вручную это можно
   сделать в Cloudflare → Workers & Pages → `dorukhona-gateway` → Variables and
   secrets.
4. Проверить публичный health endpoint после deploy.
5. В APK и production EXE прописать только URL Worker через `API_BASE_URL`;
   service-role key в клиенты запрещён.

## Деплой (каждый push)

Workflow `.github/workflows/cloudflare-worker.yml` выкатывает Worker при изменении
`cloudflare-worker/**` или вручную. Перед первым production deploy нужно убедиться,
что GitHub secret содержит новый рабочий Supabase secret и только после проверки
отозвать старый ключ.

`SUPABASE_URL` в `wrangler.toml` указывает на проект `nfvduzoouqbgnzqqaupz`.

## Локальная проверка

```bash
python3 tools/mock-worker/server.py --port 8787
API_BASE_URL=http://10.0.2.2:8787 ./gradlew assembleDebug
```

Локальный mock не является production security boundary; production проверяется
только JWT и live Supabase RPC.
