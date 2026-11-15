-- ============================================================================
--  ДОРУХОНА — ПРОВЕРКА ЭТАПА 1 (база данных)
--
--  Где запускать: Supabase → SQL Editor → вставить целиком → Run.
--  Когда: ПОСЛЕ того как выполнил ВСЯ_БАЗА_ОДНИМ_ФАЙЛОМ.sql,
--         СОЗДАТЬ_ДИРЕКТОРА.sql и ДЕМО_ОСТАТКИ.sql.
--
--  Что делает: ничего не меняет. Только смотрит и выводит таблицу:
--  что должно быть, что есть на самом деле, и галочку.
--
--  Ниже таблицы — расшифровка, что делать с каждой красной строкой.
-- ============================================================================

with checks as (

  -- 1. Таблицы приложения
  select
    1 as n,
    'Таблиц приложения' as what,
    '26' as need,
    (select count(*)::text from information_schema.tables
      where table_schema = 'public' and table_type = 'BASE TABLE') as have
  union all

  -- 2. Политики безопасности (RLS)
  select
    2,
    'Политик RLS',
    '53',
    (select count(*)::text from pg_policies where schemaname = 'public')
  union all

  -- 3. Функция хука токена
  select
    3,
    'Функция custom_access_token_hook',
    'есть',
    case when exists (
      select 1 from pg_proc p join pg_namespace s on s.oid = p.pronamespace
      where s.nspname = 'public' and p.proname = 'custom_access_token_hook'
    ) then 'есть' else 'НЕТ' end
  union all

  -- 4. Права на хук для службы авторизации
  select
    4,
    'Права на хук для auth',
    'есть',
    case when exists (
      select 1 from pg_proc p
      join pg_namespace s on s.oid = p.pronamespace
      join pg_roles r on r.rolname = 'supabase_auth_admin'
      where s.nspname = 'public' and p.proname = 'custom_access_token_hook'
        and has_function_privilege('supabase_auth_admin', p.oid, 'EXECUTE')
    ) then 'есть' else 'НЕТ' end
  union all

  -- 5. Пользователи в авторизации
  select
    5,
    'Пользователей (auth.users)',
    '>= 1',
    (select count(*)::text from auth.users)
  union all

  -- 6. Организация
  select
    6,
    'Организаций',
    '>= 1',
    (select count(*)::text from public.organizations)
  union all

  -- 7. Филиал
  select
    7,
    'Филиалов (аптек)',
    '>= 1',
    (select count(*)::text from public.pharmacies)
  union all

  -- 8. Профиль директора
  select
    8,
    'Сотрудников с ролью director',
    '>= 1',
    (select count(*)::text from public.staff_profiles where role = 'director')
  union all

  -- 9. Справочник лекарств
  select
    9,
    'Препаратов в справочнике',
    '> 0',
    (select count(*)::text from public.medicines)
  union all

  -- 10. Остатки на складе
  select
    10,
    'Позиций на складе (inventory)',
    '> 0',
    (select count(*)::text from public.inventory)
  union all

  -- 11. Версия каталога (для дельта-обновлений)
  select
    11,
    'Версий каталога',
    '>= 1',
    (select count(*)::text from public.catalog_versions)
  union all

  -- 12. Таблица возвратов (понадобится на этапе 5)
  select
    12,
    'Таблица sale_returns (для возвратов)',
    'есть',
    case when exists (
      select 1 from information_schema.tables
      where table_schema = 'public' and table_name = 'sale_returns'
    ) then 'есть' else 'НЕТ' end
)

select
  n as "№",
  what as "Что проверяем",
  need as "Надо",
  have as "Есть",
  case
    when what like '%хук%' or what like '%Права%' or what like '%sale_returns%'
      then case when have = 'есть' then '✅' else '❌' end
    when what like '%Таблиц%'   then case when have::int >= 26 then '✅' else '❌' end
    when what like '%Политик%'  then case when have::int >= 53 then '✅' else '❌' end
    when what like '%Препаратов%' or what like '%складе%' or what like '%Версий%'
      then case when have::int > 0 then '✅' else '❌' end
    else case when have::int >= 1 then '✅' else '❌' end
  end as "Статус"
from checks
order by n;


-- ============================================================================
--  ЧТО ДЕЛАТЬ С КРАСНЫМИ СТРОКАМИ
-- ============================================================================
--
--  ❌ 1. Таблиц меньше 26
--       → ВСЯ_БАЗА_ОДНИМ_ФАЙЛОМ.sql выполнен не полностью.
--         Прокрути вниз: там должно быть «Success. No rows returned».
--         Если была ошибка — обычно не хватает расширения pg_cron
--         (в облаке Supabase оно есть; ошибка про него — не критична).
--
--  ❌ 2. Политик меньше 53
--       → Тот же файл, часть 2 (RLS). Прогони его ещё раз — он повторяемый.
--
--  ❌ 3 или 4. Хук
--       → Часть 2 файла не выполнилась до конца, либо роль
--         supabase_auth_admin недоступна. Прогони файл ещё раз.
--
--  ❌ 5. Пользователей 0
--       → Authentication → Users → Add user → Create new user.
--         Галочка «Auto Confirm User» обязательна. Почту запомни.
--
--  ❌ 6, 7, 8. Нет организации/филиала/директора
--       → Открой СОЗДАТЬ_ДИРЕКТОРА.sql, проверь первую строку:
--             v_email text := 'ТВОЯ_ПОЧТА';
--         Там должна быть почта того пользователя, которого создал.
--         Потом выдели весь файл и Run.
--
--  ❌ 9. Нет препаратов
--       → Нормально на этом этапе. Появится на этапе 3 (каталог).
--
--  ❌ 10. Нет остатков
--       → Запусти ДЕМО_ОСТАТКИ.sql (там тоже почта в первой строке).
--
--  ❌ 11. Нет версии каталога
--       → Нормально на этом этапе. Появится на этапе 3.
--
--  ❌ 12. Нет sale_returns
--       → Часть 1 файла не выполнилась. Прогони ВСЯ_БАЗА ещё раз.
--
--
--  ВАЖНО: этого скрипта недостаточно, чтобы проверить главное —
--  включён ли Custom Access Token Hook. Его видно только в панели:
--
--      Authentication → Hooks → Custom Access Token
--      → должно быть выбрано  public.custom_access_token_hook
--
--  Без хука вход сработает, но приложение покажет ПУСТОЙ склад и
--  НУЛЕВЫЕ продажи — потому что база не будет знать, к какой аптеке
--  относится вошедший сотрудник.
-- ============================================================================
