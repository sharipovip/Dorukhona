-- =============================================================================
--  Дорухона — тесты безопасности (RLS)
--  Запуск локально: ./run_sql_test.sh
--  Проверяем главное, что нельзя ломать:
--    * кассир не видит чужие аптеки и выручку сети
--    * кассир не может продать чек в чужую аптеку от чужого имени
--    * кассир не может править остаток/цену и удалять чеки
--    * заведующий не может управлять сотрудниками
--    * директор видит всю сеть и управляет людьми
--    * служебные таблицы (очередь идемпотентности, аудит) недоступны приложению
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 0. Утилиты теста
-- -----------------------------------------------------------------------------
create or replace function public.test_assert(p_ok boolean, p_label text)
returns void language plpgsql as $$
begin
  if p_ok is not true then
    raise exception 'ПРОВАЛ: %', p_label;
  end if;
  raise notice '  OK  %', p_label;
end $$;

create or replace function public.test_count(p_sql text)
returns bigint language plpgsql as $$
declare v bigint;
begin
  execute p_sql into v;
  return coalesce(v, 0);
end $$;

create or replace function public.test_expect_error(p_sql text, p_label text)
returns void language plpgsql as $$
begin
  begin
    execute p_sql;
  exception when others then
    raise notice '  OK  (запрещено) %', p_label;
    return;
  end;
  raise exception 'ПРОВАЛ: операция НЕ запрещена — %', p_label;
end $$;

-- «Войти» пользователем: собираем настоящие claims через тот же хук, что в проде
create or replace function public.test_as(p_user uuid)
returns void language plpgsql as $$
declare v jsonb;
begin
  if p_user is null then
    perform set_config('request.jwt.claims', '{"role":"authenticated"}', false);
    return;
  end if;
  v := public.custom_access_token_hook(jsonb_build_object(
         'user_id', p_user,
         'claims',  jsonb_build_object('sub', p_user, 'role', 'authenticated')));
  perform set_config('request.jwt.claims', (v -> 'claims')::text, false);
  perform set_config('request.jwt.claim.role', 'authenticated', false);
end $$;

grant execute on function public.test_assert(boolean, text) to authenticated;
grant execute on function public.test_count(text) to authenticated;
grant execute on function public.test_expect_error(text, text) to authenticated;
grant execute on function public.test_as(uuid) to authenticated;

-- -----------------------------------------------------------------------------
-- 1. Демо-данные: организация, 2 аптеки, 4 сотрудника
-- -----------------------------------------------------------------------------
insert into auth.users (id, email) values
  ('00000000-0000-0000-0000-0000000000c1', 'director@darmon.tj'),
  ('00000000-0000-0000-0000-0000000000c2', 'manager@darmon.tj'),
  ('00000000-0000-0000-0000-0000000000c3', 'cashier1@darmon.tj'),
  ('00000000-0000-0000-0000-0000000000c4', 'cashier2@darmon.tj'),
  ('00000000-0000-0000-0000-0000000000c5', 'newhire@darmon.tj')
on conflict (id) do nothing;

insert into organizations (id, name, owner_id) values
  ('00000000-0000-0000-0000-0000000000a1', 'Дорухонаи Дармон', '00000000-0000-0000-0000-0000000000c1')
on conflict (id) do nothing;

insert into pharmacies (id, org_id, name, address) values
  ('00000000-0000-0000-0000-0000000000b1', '00000000-0000-0000-0000-0000000000a1',
   'Дорухона №1 (Хуҷанд, Панҷшанбе)', 'ш. Хуҷанд, кӯчаи Ленин 12'),
  ('00000000-0000-0000-0000-0000000000b2', '00000000-0000-0000-0000-0000000000a1',
   'Дорухона №2 (Хуҷанд, Бӯстон)', 'ш. Хуҷанд, кӯчаи И.Сомонӣ 4')
on conflict (id) do nothing;

insert into staff_profiles (id, user_id, org_id, pharmacy_id, full_name, role) values
  ('00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000c1',
   '00000000-0000-0000-0000-0000000000a1', null, 'Дармон Раҷабов', 'director'),
  ('00000000-0000-0000-0000-0000000000d2', '00000000-0000-0000-0000-0000000000c2',
   '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000b1', 'Фирӯза Каримова', 'manager'),
  ('00000000-0000-0000-0000-0000000000d3', '00000000-0000-0000-0000-0000000000c3',
   '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000b1', 'Ситора Назарова', 'cashier'),
  ('00000000-0000-0000-0000-0000000000d4', '00000000-0000-0000-0000-0000000000c4',
   '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000b2', 'Меҳрӣ Сафаров', 'cashier')
on conflict (id) do nothing;

-- движения товара (остаток считается триггером из журнала)
-- аптека 1: Парацетамол 100, Ибупрофен 5, Амоксициллин 3 -> 0
-- аптека 2: Омепразол 50, Лоратадин 20
insert into stock_movements(pharmacy_id, medicine_id, movement_type, qty_delta, occurred_at)
select '00000000-0000-0000-0000-0000000000b1', m.id, 'receipt', v.qty, now()
from (values
  ('TJ-0001-2024', 100::numeric),
  ('TJ-0010-2024',   5::numeric),
  ('TJ-0020-2024',   3::numeric)
) as v(reg, qty)
join medicines m on m.registry_number = v.reg;

insert into stock_movements(pharmacy_id, medicine_id, movement_type, qty_delta, occurred_at)
select '00000000-0000-0000-0000-0000000000b2', m.id, 'receipt', v.qty, now()
from (values
  ('TJ-0030-2024', 50::numeric),
  ('TJ-0050-2024', 20::numeric)
) as v(reg, qty)
join medicines m on m.registry_number = v.reg;

-- списание всего Амоксициллина -> должен появиться алерт out_of_stock
insert into stock_movements(pharmacy_id, medicine_id, movement_type, qty_delta, occurred_at)
select '00000000-0000-0000-0000-0000000000b1', m.id, 'write_off', -3, now()
from medicines m where m.registry_number = 'TJ-0020-2024';

-- порог дефицита для Ибупрофена = 10 (остаток 5) -> low_stock
update inventory set min_threshold = 10
where pharmacy_id = '00000000-0000-0000-0000-0000000000b1'
  and medicine_id = (select id from medicines where registry_number = 'TJ-0010-2024');

insert into stock_movements(pharmacy_id, medicine_id, movement_type, qty_delta, occurred_at)
select '00000000-0000-0000-0000-0000000000b1', m.id, 'adjustment', 1, now()
from medicines m where m.registry_number = 'TJ-0010-2024';

-- цены
update inventory set purchase_price = 10, retail_price = 15
where pharmacy_id in ('00000000-0000-0000-0000-0000000000b1','00000000-0000-0000-0000-0000000000b2');

-- проверка данных до тестов RLS
do $$
begin
  perform public.test_assert(
    (select count(*) from inventory where pharmacy_id = '00000000-0000-0000-0000-0000000000b1') = 3,
    'setup: в аптеке 1 три позиции');
  perform public.test_assert(
    (select quantity from inventory
      where pharmacy_id = '00000000-0000-0000-0000-0000000000b1'
        and medicine_id = (select id from medicines where registry_number = 'TJ-0010-2024')) = 6,
    'setup: остаток считается из журнала движений (5 + 1 = 6)');
  perform public.test_assert(
    (select count(*) from low_stock_alerts
      where pharmacy_id = '00000000-0000-0000-0000-0000000000b1' and is_resolved = false) >= 1,
    'setup: алерты дефицита созданы триггером');
end $$;

-- =============================================================================
--  ДАЛЬШЕ ВСЁ ВЫПОЛНЯЕТСЯ ОТ ИМЕНИ ПРИЛОЖЕНИЯ (роль authenticated + RLS)
-- =============================================================================
set role authenticated;

-- -----------------------------------------------------------------------------
-- 2. КАССИР №1 (аптека 1)
-- -----------------------------------------------------------------------------
select public.test_as('00000000-0000-0000-0000-0000000000c3');

select public.test_assert(public.test_count('select count(*) from inventory') = 3,
  'кассир видит остатки только своей аптеки');
select public.test_assert(public.test_count(
  $q$select count(*) from inventory where pharmacy_id = '00000000-0000-0000-0000-0000000000b2'$q$) = 0,
  'кассир НЕ видит остатки другой аптеки');
select public.test_assert(public.test_count('select count(*) from staff_profiles') = 1,
  'кассир видит только свой профиль сотрудника');

-- продажа в свою аптеку
insert into sales (id, client_uuid, pharmacy_id, cashier_id, occurred_at, total_amount, payment_method)
values ('00000000-0000-0000-0000-00000000e001', gen_random_uuid(),
        '00000000-0000-0000-0000-0000000000b1', '00000000-0000-0000-0000-0000000000d3',
        now(), 15, 'cash');
select public.test_assert(public.test_count('select count(*) from sales') = 1,
  'кассир может пробить чек в своей аптеке');

select public.test_expect_error(
  $q$insert into sales (client_uuid, pharmacy_id, cashier_id, occurred_at, total_amount)
     values (gen_random_uuid(), '00000000-0000-0000-0000-0000000000b2',
             '00000000-0000-0000-0000-0000000000d3', now(), 99)$q$,
  'кассир не может пробить чек в чужую аптеку');

-- RLS-политика на UPDATE у кассира отсутствует: строка просто не обновляется
update inventory set quantity = 999
where pharmacy_id = '00000000-0000-0000-0000-0000000000b1';
select public.test_assert((
  select quantity from inventory
  where pharmacy_id = '00000000-0000-0000-0000-0000000000b1'
    and medicine_id = (select id from medicines where registry_number = 'TJ-0001-2024')) = 100,
  'кассир не может править остаток напрямую (остаток не изменился)');

update inventory set retail_price = 1
where pharmacy_id = '00000000-0000-0000-0000-0000000000b1';
select public.test_assert((
  select count(*) from inventory
  where pharmacy_id = '00000000-0000-0000-0000-0000000000b1' and retail_price = 1) = 0,
  'кассир не может менять розничную цену');

select public.test_expect_error(
  $q$insert into stock_movements(pharmacy_id, medicine_id, movement_type, qty_delta, occurred_at)
     select '00000000-0000-0000-0000-0000000000b1', id, 'receipt', 1000, now()
     from medicines limit 1$q$,
  'кассир не может создавать движения товара (только сервер)');

select public.test_expect_error(
  $q$insert into staff_profiles(user_id, org_id, full_name, role)
     values ('00000000-0000-0000-0000-0000000000c3', '00000000-0000-0000-0000-0000000000a1', 'Взлом', 'director')$q$,
  'кассир не может создать себе учётку директора');

select public.test_expect_error('select * from processed_operations',
  'кассир не имеет доступа к реестру идемпотентности');
select public.test_expect_error('select * from audit_log',
  'кассир не имеет доступа к журналу аудита');

delete from sales;
select public.test_assert(public.test_count('select count(*) from sales') = 1,
  'удаление чека запрещено (политики DELETE нет)');

select public.test_expect_error(
  $q$insert into medicines(name_tg, name_ru) values ('Вред', 'Вред')$q$,
  'кассир не может добавлять препараты в каталог');

-- -----------------------------------------------------------------------------
-- 3. КАССИР №2 (аптека 2)
-- -----------------------------------------------------------------------------
select public.test_as('00000000-0000-0000-0000-0000000000c4');

select public.test_assert(public.test_count('select count(*) from inventory') = 2,
  'кассир №2 видит только свою аптеку (2 позиции)');
insert into sales (id, client_uuid, pharmacy_id, cashier_id, occurred_at, total_amount, payment_method)
values ('00000000-0000-0000-0000-00000000e002', gen_random_uuid(),
        '00000000-0000-0000-0000-0000000000b2', '00000000-0000-0000-0000-0000000000d4',
        now(), 20, 'card');
select public.test_assert(public.test_count('select count(*) from sales') = 1,
  'кассир №2 видит только свой чек, а не чек аптеки №1');

-- -----------------------------------------------------------------------------
-- 4. ЗАВЕДУЮЩИЙ (аптека 1)
-- -----------------------------------------------------------------------------
select public.test_as('00000000-0000-0000-0000-0000000000c2');

select public.test_assert(public.test_count('select count(*) from inventory') = 3,
  'заведующий видит свою аптеку (3 позиции)');
select public.test_assert(public.test_count(
  $q$select count(*) from inventory where pharmacy_id = '00000000-0000-0000-0000-0000000000b2'$q$) = 0,
  'заведующий не видит чужую аптеку');
select public.test_assert(public.test_count('select count(*) from staff_profiles') = 2,
  'заведующий видит сотрудников своей аптеки (себя + кассира)');

update inventory set retail_price = 17
where pharmacy_id = '00000000-0000-0000-0000-0000000000b1'
  and medicine_id = (select id from medicines where registry_number = 'TJ-0001-2024');
select public.test_assert((
  select retail_price from inventory
  where pharmacy_id = '00000000-0000-0000-0000-0000000000b1'
    and medicine_id = (select id from medicines where registry_number = 'TJ-0001-2024')) = 17,
  'заведующий может менять розничную цену своей аптеки');
select public.test_assert((
  select count(*) from price_history
  where pharmacy_id = '00000000-0000-0000-0000-0000000000b1' and new_price = 17) = 1,
  'изменение цены записано в историю');

update inventory set retail_price = 1
where pharmacy_id = '00000000-0000-0000-0000-0000000000b2';
select public.test_assert((
  select count(*) from inventory where pharmacy_id = '00000000-0000-0000-0000-0000000000b2' and retail_price = 1) = 0,
  'заведующий не может менять цены чужой аптеки');

-- заведующий ДОПУЩЕН к inventory, но остаток всё равно нельзя перезаписать:
-- срабатывает защитный триггер fn_guard_inventory_quantity
select public.test_expect_error(
  $q$update inventory set quantity = 999
     where pharmacy_id = '00000000-0000-0000-0000-0000000000b1'$q$,
  'заведующий не может перезаписать остаток — только движения товара');

select public.test_expect_error(
  $q$insert into staff_profiles(user_id, org_id, pharmacy_id, full_name, role)
     values ('00000000-0000-0000-0000-0000000000c4', '00000000-0000-0000-0000-0000000000a1',
             '00000000-0000-0000-0000-0000000000b1', 'Новый', 'cashier')$q$,
  'заведующий не может создавать сотрудников');

-- -----------------------------------------------------------------------------
-- 5. ДИРЕКТОР
-- -----------------------------------------------------------------------------
select public.test_as('00000000-0000-0000-0000-0000000000c1');

select public.test_assert(public.test_count('select count(*) from inventory') = 5,
  'директор видит остатки всей сети (5 позиций)');
select public.test_assert(public.test_count('select count(*) from sales') = 2,
  'директор видит выручку всех аптек');
select public.test_assert(public.test_count('select count(*) from staff_profiles') = 4,
  'директор видит всех сотрудников');

insert into staff_profiles(id, user_id, org_id, pharmacy_id, full_name, role)
values ('00000000-0000-0000-0000-0000000000d5', '00000000-0000-0000-0000-0000000000c5',
        '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000b2',
        'Проверочный', 'pharmacist');
select public.test_assert(public.test_count('select count(*) from staff_profiles') = 5,
  'директор может создавать сотрудников');

update inventory set retail_price = 22
where pharmacy_id = '00000000-0000-0000-0000-0000000000b2'
  and medicine_id = (select id from medicines where registry_number = 'TJ-0030-2024');
select public.test_assert((
  select retail_price from inventory
  where pharmacy_id = '00000000-0000-0000-0000-0000000000b2'
    and medicine_id = (select id from medicines where registry_number = 'TJ-0030-2024')) = 22,
  'директор может менять цены в любом филиале');

delete from sales;
select public.test_assert(public.test_count('select count(*) from sales') = 2,
  'даже директор не может удалять чеки');

select public.test_assert(public.test_count('select count(*) from medicines') > 20,
  'каталог препаратов доступен всем авторизованным');

-- -----------------------------------------------------------------------------
-- 6. Пользователь без профиля сотрудника (не привязан к аптеке)
-- -----------------------------------------------------------------------------
select public.test_as(null);
select public.test_assert(public.test_count('select count(*) from inventory') = 0,
  'без профиля сотрудника данных не видно');
select public.test_assert(public.test_count('select count(*) from sales') = 0,
  'без профиля сотрудника выручка не видна');
select public.test_assert(public.test_count('select count(*) from medicines') > 20,
  'но общий каталог препаратов виден (для поиска)');

reset role;

-- -----------------------------------------------------------------------------
-- Итог
-- -----------------------------------------------------------------------------
do $$ begin raise notice '=== ВСЕ ТЕСТЫ RLS ПРОЙДЕНЫ ==='; end $$;
