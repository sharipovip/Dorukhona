-- ============================================================================
--  Дорухона — демонстрационные остатки (НЕ ОБЯЗАТЕЛЬНО)
--
--  Зачем: касса и склад показывают только то, что есть в таблице inventory.
--  Пока приёмка товара не сделана, склад пустой — и касса честно пишет
--  «нет в наличии» у всех препаратов. Этот файл заполняет склад правдоподобными
--  числами, чтобы можно было потрогать поиск, аналоги и продажу.
--
--  Когда делать: сразу после СОЗДАТЬ_ДИРЕКТОРА.sql.
--  Как убрать: удалить эти строки — см. последний блок файла.
--  Запускать можно повторно: существующие остатки не перезаписываются.
-- ============================================================================

do $$
declare
  v_email  text := 'zamonavitv@gmail.com';   -- почта директора
  v_user   uuid;
  v_org    uuid;
  v_pharm  uuid;
  v_added  int;
begin
  -- пользователя ищем по почте, а не по жёстко записанному UID
  select u.id into v_user from auth.users u
   where lower(u.email) = lower(v_email) order by u.created_at desc limit 1;

  if v_user is null then
    raise exception 'Аккаунт % не найден. Сначала создай пользователя и запусти СОЗДАТЬ_ДИРЕКТОРА.sql', v_email;
  end if;

  select o.id into v_org from public.organizations o where o.owner_id = v_user order by o.created_at limit 1;
  select p.id into v_pharm from public.pharmacies p where p.org_id = v_org and p.deleted_at is null order by p.created_at limit 1;

  if v_org is null or v_pharm is null then
    raise exception 'Сначала запусти СОЗДАТЬ_ДИРЕКТОРА.sql — нет организации или филиала';
  end if;

  insert into public.inventory (pharmacy_id, medicine_id, quantity, min_threshold, purchase_price, retail_price, nearest_expiry)
  select
    v_pharm,
    m.id,
    -- каждый 5-й препарат — «нет в наличии» (проверяем подбор аналогов),
    -- каждый 7-й — дефицит (проверяем предупреждение заведующему),
    -- остальные — нормальный остаток
    case when rn % 5 = 0 then 0
         when rn % 7 = 0 then 3
         else 60 end::numeric,
    case when rn % 7 = 0 then 10 else 10 end::numeric,
    -- закупочная ≈ 70% от розничной
    round((10 + (rn * 7) % 40) * 0.7, 2),
    10 + (rn * 7) % 40,
    -- у части препаратов срок годности истекает скоро
    case when rn % 4 = 0 then (current_date + 25) else (current_date + 400) end
  from (
    select m.id, row_number() over (order by m.name_tg) as rn
    from public.medicines m
  ) m
  on conflict (pharmacy_id, medicine_id) do nothing;

  get diagnostics v_added = row_count;
  raise notice 'Добавлено строк склада: %', v_added;
end $$;

-- ============================================================================
--  ПРОВЕРКА: что теперь на складе
--  Ожидаем: всего = все препараты каталога, из них «нет в наличии» ≈ 1/5
-- ============================================================================
select
  count(*)                                                       as "всего позиций",
  count(*) filter (where quantity = 0)                           as "нет в наличии",
  count(*) filter (where quantity > 0 and quantity <= min_threshold) as "дефицит",
  count(*) filter (where nearest_expiry <= current_date + 60)    as "истекает срок",
  count(distinct pharmacy_id)                                     as "филиалов"
from public.inventory;

-- ============================================================================
--  КАК УБРАТЬ ДЕМО-ОСТАТКИ (раскомментировать, когда появится настоящий товар)
-- ============================================================================
-- delete from public.inventory
--  where pharmacy_id = (
--    select p.id
--      from public.pharmacies p
--      join public.organizations o on o.id = p.org_id
--      join auth.users u on u.id = o.owner_id
--     where lower(u.email) = lower('zamonavitv@gmail.com')
--     order by p.created_at
--     limit 1
--  );
