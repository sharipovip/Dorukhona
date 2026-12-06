# Проверка продажи, синхронизации и loyalty-карты

Дата проверки: 2026-12-05, проект Supabase `nfvduzoouqbgnzqqaupz`.

## Найденные причины

1. `register_loyalty_customer` из privacy-minimal POS имел 8 аргументов, но
   `loyalty_customers.birth_year` и `gender` оставались `NOT NULL` от старого
   10-аргументного RPC. Вставка новой карты падала до сохранения клиента.
2. В обоих старых RPC телефонная PostgreSQL regex была двойно экранирована и
   отвергала обычные номера, которые принимает Android.
3. Касса сохраняла локальную `shift_id`, но смена никогда не попадала в outbox.
   Серверная FK-проверка поэтому отклоняла продажу с открытой локальной сменой.
4. Немедленный WorkManager использовал `REPLACE`: новая продажа могла отменить
   текущую отправку и оставить строки `in_flight`. При `KEEP` продажа, добавленная
   в момент завершения текущей пачки, могла ждать периодический запуск.
5. Worker превращал временную ошибку Supabase в `rejected` конкретной операции,
   из-за чего Android переводил продажу в постоянный конфликт вместо retry.

## Исправления

- `0023_loyalty_legacy_fields_optional.sql` делает только два устаревших поля
  nullable, не удаляя данные и не меняя старый RPC.
- `0024_fix_loyalty_phone_validation.sql` исправляет regex в обеих overload-функциях.
- `0025_atomic_shift_sync.sql` добавляет идемпотентные `shift_open` и
  `shift_close` в тот же authenticated atomic sync RPC. Android пишет смену и
  outbox в одной Room-транзакции; checkout также восстанавливает outbox для
  смены, созданной старой версией приложения.
- Продажа локально проверяет остаток условным SQL `UPDATE` внутри транзакции.
  Если параллельная касса уже забрала остаток, вся транзакция продажи
  откатывается; чек не появляется частично.
- `SyncEngine` сериализует одновременные periodic/immediate запуски. Scheduler
  использует `APPEND_OR_REPLACE`, поэтому отправка не отменяется и новая продажа
  получает отдельный follow-up worker.
- Worker различает `applied`/`duplicate`, а неизвестный ответ, 408, 429, 5xx и
  сетевой сбой остаются retryable. Авторизационные и бизнес-отказы сохраняются
  как видимый конфликт.
- Незавершённая регистрация карты сохраняет UUID, QR и введённые данные в
  app-private DataStore до HTTP-запроса. Повтор после потери ответа использует
  тот же UUID/QR и получает `duplicate`; pending-запись не смешивается с другой
  организацией, директором или аптекой.

## Read-only/live-safe проверки

Через Supabase были выполнены rollback-тесты в транзакции, данные не оставлены:

- регистрация privacy-minimal карты: `created`;
- второй вызов с тем же UUID/QR: `duplicate`;
- QR lookup на созданную в тестовой транзакции карту: найден тот же customer;
- checkout quote для тестовой карты и действующей политики: customer совпал;
- `shift_open` → `duplicate` retry → `shift_close`: подтверждения корректны;
- `shift_open` → sale с `shift_id` → duplicate sale: `applied`, затем `duplicate`;
- после rollback номер тестового телефона отсутствует в `loyalty_customers`.

Также подтверждены live-права: нужные RPC доступны `authenticated`, недоступны
`anon`; после применения миграций поля legacy nullable, regex исправлена, а
`apply_sync_operation_v1` содержит shift-контракт.

## Что нельзя утверждать без CI/device

В sandbox нет JDK/Gradle/Kotlin, поэтому Android Room/Hilt/Compose не собирались.
Выполнены статические проверки `git diff --check`, Worker `node --check`, Python
syntax smoke, ordered SQL bundle check и HTTP mock-worker idempotency test. Перед
APK-релизом нужен CI `testDebugUnitTest`/`assembleRelease` и на устройстве пройти:
продажа online, продажа offline → перезапуск → online, повторный запуск Worker,
регистрация карты с потерей ответа, QR lookup на другом кассовом устройстве и
скидка/loyalty accrual после подтверждённой продажи.
