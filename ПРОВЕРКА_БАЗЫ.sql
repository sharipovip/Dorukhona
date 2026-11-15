-- ============================================================================
--  ДОРУХОНА — ПРОВЕРКА ЭТАПА 1 (база данных)   ·   версия 2
--
--  Где запускать: Supabase → SQL Editor → вставить целиком → Run.
--  Что делает: ничего не меняет. Только смотрит и выводит таблицу.
--
--  Исправлено в версии 2: статус считается по номеру строки, а не по тексту.
--  (В версии 1 строка про хук падала с ошибкой 22P02 — виноват был я.)
-- ============================================================================

with checks as (

  select 1 as n, 'Таблиц приложения' as what, '26 и больше' as need,
    (select count(*)::text from information_schema.tables
      where table_schema = 'public' and table_type = 'BASE TABLE') as have

  union all
  select 2, 'Политик RLS', '53 и больше',
    (select count(*)::text from pg_policies where schemaname = 'public')

  union all
  select 3, 'Функция custom_access_token_hook', 'есть',
    case when exists (
      select 1 from pg_proc p join pg_namespace s on s.oid = p.pronamespace
      where s.nspname = 'public' and p.proname = 'custom_access_token_hook'
    ) then 'есть' else 'НЕТ' end

  union all
  select 4, 'Права на хук для supabase_auth_admin', 'есть',
    case when exists (
      select 1 from pg_proc p
      join pg_namespace s on s.oid = p.pronamespace
      join pg_roles r on r.rolname = 'supabase_auth_admin'
      where s.nspname = 'public' and p.proname = 'custom_access_token_hook'
        and has_function_privilege('supabase_auth_admin', p.oid, 'EXECUTE')
    ) then 'есть' else 'НЕТ' end

  union all
  select 5, 'Пользователей (auth.users)', '1 и больше',
    (select count(*)::text from auth.users)

  union all
  select 6, 'Организаций', '1 и больше',
    (select count(*)::text from public.organizations)

  union all
  select 7, 'Филиалов (аптек)', '1 и больше',
    (select count(*)::text from public.pharmacies)

  union all
  select 8, 'Сотрудников с ролью director', '1 и больше',
    (select count(*)::text from public.staff_profiles where role = 'director')

  union all
  select 9, 'Препаратов в справочнике', 'больше 0',
    (select count(*)::text from public.medicines)

  union all
  select 10, 'Позиций на складе (inventory)', 'больше 0',
    (select count(*)::text from public.inventory)

  union all
  select 11, 'Версий каталога', '1 и больше',
    (select count(*)::text from public.catalog_versions)

  union all
  select 12, 'Таблица sale_returns (для возвратов)', 'есть',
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
  case n
    when 1  then case when have::int >= 26 then '✅' else '❌' end
    when 2  then case when have::int >= 53 then '✅' else '❌' end
    when 3  then case when have = 'есть'  then '✅' else '❌' end
    when 4  then case when have = 'есть'  then '✅' else '❌' end
    when 5  then case when have::int >= 1  then '✅' else '❌' end
    when 6  then case when have::int >= 1  then '✅' else '❌' end
    when 7  then case when have::int >= 1  then '✅' else '❌' end
    when 8  then case when have::int >= 1  then '✅' else '❌' end
    when 9  then case when have::int > 0   then '✅' else '❌' end
    when 10 then case when have::int > 0   then '✅' else '❌' end
    when 11 then case when have::int >= 1  then '✅' else '❌' end
    when 12 then case when have = 'есть'  then '✅' else '❌' end
  end as "Статус"
from checks
order by n;


-- ============================================================================
--  ВТОРОЙ ЗАПРОС — кто именно директор и к какой аптеке привязан.
--  Запусти отдельно (выдели только его) — пригодится, если вход в приложении
--  пройдёт, но склад окажется пустым.
-- ============================================================================

select
  u.email                        as "Почта",
  s.full_name                    as "Имя",
  s.role                         as "Роль",
  s.is_active                    as "Активен",
  o.name                         as "Организация",
  p.name                         as "Аптека",
  s.org_id                       as "org_id",
  s.pharmacy_id                  as "pharmacy_id"
from public.staff_profiles s
  left join auth.users  u on u.id = s.user_id
  left join public.organizations o on o.id = s.org_id
  left join public.pharmacies    p on p.id = s.pharmacy_id
order by s.created_at
limit 20;


-- ============================================================================
--  ЧТО ДЕЛАТЬ С КРАСНЫМИ СТРОКАМИ
-- ============================================================================
--
--  ❌ 1. Таблиц меньше 26
--       → ВСЯ_БАЗА_ОДНИМ_ФАЙЛОМ.sql выполнен не полностью.
--         Должно быть «Success. No rows returned».
--
--  ❌ 2. Политик меньше 53
--       → Тот же файл, часть 2 (RLS). Прогони ещё раз — он повторяемый.
--
--  ❌ 3 или 4. Хук
--       → Часть 2 файла не выполнилась до конца. Прогони файл ещё раз.
--
--  ❌ 5. Пользователей 0
--       → Authentication → Users → Add user → Create new user,
--         галочка «Auto Confirm User» обязательна.
--
--  ❌ 6, 7, 8. Нет организации / филиала / директора
--       → Открой СОЗДАТЬ_ДИРЕКТОРА.sql, проверь первую строку:
--             v_email text := 'ТВОЯ_ПОЧТА';
--         Потом выдели весь файл и Run.
--
--  ❌ 9 или 11. Нет препаратов или версии каталога
--       → Нормально на этом этапе. Появится на этапе 3.
--
--  ❌ 10. Нет остатков
--       → Запусти ДЕМО_ОСТАТКИ.sql (там тоже почта в первой строке).
--         Внимание: он заполняет склад только для тех препаратов,
--         которые уже есть в medicines. Без справочника будет 0 строк.
--
--  ❌ 12. Нет sale_returns
--       → Часть 1 файла не выполнилась. Прогони ВСЯ_БАЗА ещё раз.
--
--
--  ВАЖНО: этого скрипта недостаточно, чтобы проверить главное —
--  включён ли Custom Access Token Hook в панели:
--
--      Authentication → Hooks → Custom Access Token
--      → должно быть выбрано  public.custom_access_token_hook
--
--  Без хука вход сработает, но приложение покажет ПУСТОЙ склад.
-- ============================================================================
