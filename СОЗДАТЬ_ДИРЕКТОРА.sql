-- ============================================================================
--  Дорухона — первый директор
--
--  Что делает: создаёт организацию, первый филиал и профиль директора.
--  Пользователя находит ПО E-MAIL, поэтому файл не сломается, если аккаунт
--  пересоздали и UID поменялся.
--
--  Где запускать: Supabase → SQL Editor → вставить целиком → Run.
--  Запускать можно повторно: дубликатов не будет.
-- ============================================================================

do $$
declare
  v_email  text := 'zamonavitv@gmail.com';   -- е-mail директора
  v_user   uuid;
  v_org    uuid;
  v_pharm  uuid;
  v_total  int;
begin
  -- 1. Ищем пользователя по почте (последний созданный, если их несколько)
  select u.id into v_user
    from auth.users u
   where lower(u.email) = lower(v_email)
   order by u.created_at desc
   limit 1;

  if v_user is null then
    select count(*) into v_total from auth.users;
    raise exception
      'Аккаунт с почтой % не найден. Всего пользователей в проекте: %. Создай пользователя: Authentication → Users → Add user → Create new user (галочка Auto Confirm User).',
      v_email, v_total;
  end if;

  -- 2. Организация
  select o.id into v_org
    from public.organizations o
   where o.owner_id = v_user
   order by o.created_at
   limit 1;

  if v_org is null then
    insert into public.organizations (name, owner_id, currency, timezone, locale)
    values ('Дорухона', v_user, 'TJS', 'Asia/Dushanbe', 'tg')
    returning id into v_org;
    raise notice 'Создана организация %', v_org;
  else
    raise notice 'Организация уже есть: %', v_org;
  end if;

  -- 3. Первый филиал
  select p.id into v_pharm
    from public.pharmacies p
   where p.org_id = v_org and p.deleted_at is null
   order by p.created_at
   limit 1;

  if v_pharm is null then
    insert into public.pharmacies (org_id, name, address)
    values (v_org, 'Дорухона №1', 'Хуҷанд')
    returning id into v_pharm;
    raise notice 'Создан филиал %', v_pharm;
  else
    raise notice 'Филиал уже есть: %', v_pharm;
  end if;

  -- 4. Профиль директора
  if exists (select 1 from public.staff_profiles where user_id = v_user and deleted_at is null) then
    raise notice 'Профиль директора уже существует (user_id %)', v_user;
  else
    insert into public.staff_profiles (user_id, org_id, pharmacy_id, full_name, role)
    values (v_user, v_org, v_pharm, 'Директор', 'director');
    raise notice 'Создан профиль директора для %', v_email;
  end if;
end $$;

-- ============================================================================
--  ПРОВЕРКА 1: что получилось
--  Ожидаем: 1 строка, роль = director
-- ============================================================================
select
  u.email                    as "Почта",
  s.full_name                as "Сотрудник",
  s.role                     as "Роль",
  o.name                     as "Организация",
  p.name                     as "Филиал",
  s.id                       as "staff_id",
  s.org_id                   as "org_id",
  s.pharmacy_id              as "pharmacy_id"
from public.staff_profiles s
join auth.users u            on u.id = s.user_id
join public.organizations o  on o.id = s.org_id
left join public.pharmacies p on p.id = s.pharmacy_id
where lower(u.email) = lower('zamonavitv@gmail.com')
  and s.deleted_at is null;

-- ============================================================================
--  ПРОВЕРКА 2: что попадёт в токен при входе
--  Ожидаем: app_meta с четырьмя полями и org_role = director
-- ============================================================================
select public.custom_access_token_hook(
  jsonb_build_object(
    'user_id', (select id from auth.users
                 where lower(email) = lower('zamonavitv@gmail.com')
                 order by created_at desc limit 1),
    'claims', jsonb_build_object('role', 'authenticated')
  )
) -> 'claims' -> 'app_meta' as "app_meta";
