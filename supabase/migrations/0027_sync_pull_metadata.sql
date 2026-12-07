-- =============================================================================
-- Dorukhona 0027: complete the inventory pull payload.
--
-- 0018 exposed only the aggregate inventory row.  That was enough for a
-- dashboard, but an offline POS also needs the custom medicine definition and
-- the batch/expiry rows that produced the aggregate.  Keep the established
-- stable inventory cursor and augment the same response, so old clients can
-- continue reading `inventory` while new clients hydrate all local tables.
-- =============================================================================

alter function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer)
  rename to pull_inventory_delta_v1_legacy;

create or replace function public.pull_inventory_delta_v1(
  p_pharmacy_id uuid,
  p_after_updated_at timestamptz default null,
  p_after_id uuid default null,
  p_limit integer default 500
) returns jsonb
language plpgsql
volatile
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_base jsonb;
  v_high_water timestamptz;
  v_inventory jsonb;
  v_batches jsonb;
  v_medicines jsonb;
  v_medicine_ids uuid[];
begin
  if v_user_id is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;

  select s.* into v_staff
  from public.staff_profiles s
  where s.user_id = v_user_id
    and s.is_active
    and s.deleted_at is null
  order by s.created_at
  limit 1;
  if v_staff.id is null then
    raise exception 'staff_profile_not_found' using errcode = '42501';
  end if;

  -- The legacy function remains the authority for argument validation,
  -- pharmacy/tenant access and the (server_updated_at, id) high-water cursor.
  v_base := public.pull_inventory_delta_v1_legacy(
    p_pharmacy_id, p_after_updated_at, p_after_id, p_limit
  );
  v_high_water := coalesce(
    nullif(v_base ->> 'server_time', '')::timestamptz,
    clock_timestamp()
  );

  -- Add nearest_expiry without changing the old inventory field names/order.
  -- The result is limited to the exact inventory page returned by the cursor.
  select coalesce(
    jsonb_agg(
      x.value || jsonb_build_object('nearest_expiry', i.nearest_expiry)
      order by x.ord
    ),
    '[]'::jsonb
  ) into v_inventory
  from jsonb_array_elements(coalesce(v_base -> 'inventory', '[]'::jsonb))
    with ordinality as x(value, ord)
  left join public.inventory i
    on i.id = nullif(x.value ->> 'id', '')::uuid;

  select coalesce(
    array_agg(distinct nullif(x.value ->> 'medicine_id', '')::uuid)
      filter (where nullif(x.value ->> 'medicine_id', '') is not null),
    '{}'::uuid[]
  ) into v_medicine_ids
  from jsonb_array_elements(coalesce(v_base -> 'inventory', '[]'::jsonb)) x(value);

  -- A batch is part of the same page as its inventory aggregate.  Returning
  -- zero-quantity rows is intentional: a locally cached batch must be reduced,
  -- not left looking available after a sale/write-off on another device.
  select coalesce(
    jsonb_agg(
      jsonb_build_object(
        'id', b.id,
        'medicine_id', b.medicine_id,
        'batch_number', b.batch_number,
        'expiry_date', b.expiry_date,
        'quantity', b.quantity,
        'purchase_price', b.purchase_price,
        'retail_price', b.retail_price,
        'server_updated_at', b.server_updated_at
      ) order by b.server_updated_at, b.id
    ),
    '[]'::jsonb
  ) into v_batches
  from public.inventory_batches b
  where b.pharmacy_id = p_pharmacy_id
    and b.server_updated_at <= v_high_water
    and b.medicine_id = any(v_medicine_ids);

  -- Custom medicines are organization-owned rather than pharmacy-owned. They
  -- are intentionally returned on every authorized pull: this covers a
  -- catalog-only medicine with no inventory row and avoids a second cursor
  -- whose failure could strand the medicine after the stock pull succeeds.
  select coalesce(
    jsonb_agg(
      jsonb_build_object(
        'id', m.id,
        'external_key', m.external_key,
        'name_tg', m.name_tg,
        'name_ru', m.name_ru,
        'name_en', m.name_en,
        'search_name', m.search_name,
        'active_ingredient_tg', m.active_ingredient_tg,
        'active_ingredient_ru', m.active_ingredient_ru,
        'dosage', m.dosage,
        'dosage_form_tg', m.dosage_form_tg,
        'dosage_form_ru', m.dosage_form_ru,
        'barcode', m.barcode,
        'analog_group_id', m.analog_group_id,
        'unit', m.unit,
        'is_prescription', m.is_prescription,
        'is_verified', m.is_verified,
        'category_key', m.category_key,
        'is_otc', m.is_otc,
        'dose_mg', m.dose_mg,
        'deleted_at', m.deleted_at,
        'version', m.version,
        'server_updated_at', m.server_updated_at
      ) order by m.server_updated_at, m.id
    ),
    '[]'::jsonb
  ) into v_medicines
  from public.medicines m
  where m.org_id = v_staff.org_id
    and m.external_key like 'custom-%'
    and m.server_updated_at <= v_high_water;

  return v_base || jsonb_build_object(
    'inventory', v_inventory,
    'batches', v_batches,
    'medicines', v_medicines
  );
end $$;

revoke all on function public.pull_inventory_delta_v1_legacy(uuid,timestamptz,uuid,integer)
  from public, anon, authenticated;
grant execute on function public.pull_inventory_delta_v1_legacy(uuid,timestamptz,uuid,integer)
  to service_role;
revoke all on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer)
  from public, anon;
grant execute on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer)
  to authenticated, service_role;

comment on function public.pull_inventory_delta_v1(uuid,timestamptz,uuid,integer) is
  'Tenant-checked inventory cursor plus batch/expiry metadata and organization custom medicines.';
