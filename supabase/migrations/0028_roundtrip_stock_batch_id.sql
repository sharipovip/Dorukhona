-- =============================================================================
-- Dorukhona 0028: make stock-receipt batch IDs round-trip safely.
--
-- 0026 is already installed in production. Recreate its wrapper body in place
-- with the optional client batch UUID; the idempotency and tenant checks remain
-- unchanged. This is additive and keeps old clients compatible.
-- =============================================================================

create or replace function public.apply_sync_operation_v1(p_operation jsonb)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_type text;
  v_payload jsonb;
  v_client_uuid uuid;
  v_duplicate_result jsonb;
  v_result jsonb;
  v_medicine_id uuid;
  v_pharmacy_id uuid;
  v_batch_id uuid;
  v_qty numeric;
  v_min_threshold numeric;
  v_purchase_price numeric;
  v_retail_price numeric;
  v_existing_min_threshold numeric;
  v_existing_purchase_price numeric;
  v_existing_retail_price numeric;
  v_occurred_at timestamptz;
  v_batch_number text;
  v_expiry_date date;
  v_existing boolean;
  v_existing_org_id uuid;
  v_is_otc boolean;
  v_analog_group_id uuid;
  v_unit text;
begin
  if v_user_id is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;
  if p_operation is null or jsonb_typeof(p_operation) <> 'object' then
    raise exception 'invalid_sync_operation' using errcode = '22023';
  end if;

  v_type := nullif(btrim(p_operation ->> 'type'), '');
  v_payload := coalesce(p_operation -> 'payload', '{}'::jsonb);
  v_client_uuid := nullif(p_operation ->> 'client_uuid', '')::uuid;
  if v_client_uuid is null or v_type is null or jsonb_typeof(v_payload) <> 'object' then
    raise exception 'invalid_sync_operation_fields' using errcode = '22023';
  end if;

  -- The legacy function performs its own authenticated staff lookup. We need
  -- the same lookup only for the new tenant-scoped paths below.
  if v_type = 'medicine_upsert'
     or v_type in ('stock_receipt', 'stocktake', 'write_off') then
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
  end if;

  if v_type = 'medicine_upsert' then
    if v_staff.role::text not in ('director', 'manager') then
      raise exception 'medicine_write_role_denied' using errcode = '42501';
    end if;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    if v_medicine_id is null
       or nullif(btrim(v_payload ->> 'name_tg'), '') is null then
      raise exception 'medicine_fields_required' using errcode = '22023';
    end if;

    -- Reserve the same idempotency key used by all other sync operations before
    -- touching the catalog. A failed transaction rolls this marker back.
    insert into public.processed_operations(
      client_uuid, op_type, pharmacy_id, device_uuid, staff_id, result
    ) values (
      v_client_uuid, v_type, null,
      nullif(left(coalesce(p_operation ->> 'device_id', v_payload ->> 'device_id'), 128), ''),
      v_staff.id,
      jsonb_build_object('status', 'processing', 'client_uuid', v_client_uuid)
    ) on conflict (client_uuid) do nothing;

    if not found then
      select result into v_duplicate_result
      from public.processed_operations
      where client_uuid = v_client_uuid;
      return jsonb_build_object(
        'status', 'duplicate',
        'client_uuid', v_client_uuid,
        'result', coalesce(v_duplicate_result, '{}'::jsonb)
      );
    end if;

    select exists(
      select 1 from public.medicines m where m.id = v_medicine_id
    ) into v_existing;
    if v_existing then
      select m.org_id into v_existing_org_id
      from public.medicines m
      where m.id = v_medicine_id
      for update;
      if v_existing_org_id is distinct from v_staff.org_id then
        raise exception 'medicine_org_access_denied' using errcode = '42501';
      end if;
    end if;

    v_is_otc := coalesce(nullif(v_payload ->> 'is_otc', '')::boolean, true);
    v_unit := coalesce(nullif(left(btrim(v_payload ->> 'unit'), 16), ''), 'дона');
    v_analog_group_id := nullif(v_payload ->> 'analog_group_id', '')::uuid;
    if v_analog_group_id is not null and not exists (
      select 1 from public.analog_groups g where g.id = v_analog_group_id
    ) then
      v_analog_group_id := null;
    end if;

    if v_existing then
      update public.medicines
         set name_tg = left(btrim(v_payload ->> 'name_tg'), 220),
             name_ru = nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
             active_ingredient_tg = nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_tg', '')), 180), ''),
             active_ingredient_ru = nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_ru', '')), 180), ''),
             dosage = nullif(left(btrim(coalesce(v_payload ->> 'dosage', '')), 120), ''),
             dosage_form_tg = nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_tg', '')), 80), ''),
             dosage_form_ru = nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_ru', '')), 80), ''),
             barcode = nullif(left(btrim(coalesce(v_payload ->> 'barcode', '')), 64), ''),
             analog_group_id = v_analog_group_id,
             unit = v_unit,
             is_prescription = not v_is_otc,
             is_verified = false,
             is_active = true,
             category_key = coalesce(nullif(left(btrim(v_payload ->> 'category_key'), 64), ''), 'other'),
             is_otc = v_is_otc,
             dose_mg = coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
             external_key = 'custom-' || v_medicine_id::text,
             deleted_at = null,
             version = version + 1,
             updated_at = now(),
             server_updated_at = clock_timestamp()
       where id = v_medicine_id;
    else
      insert into public.medicines(
        id, org_id, name_tg, name_ru,
        active_ingredient_tg, active_ingredient_ru, dosage,
        dosage_form_tg, dosage_form_ru, barcode, analog_group_id,
        unit, is_prescription, is_verified, is_active,
        category_key, is_otc, dose_mg, external_key
      ) values (
        v_medicine_id, v_staff.org_id,
        left(btrim(v_payload ->> 'name_tg'), 220),
        nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_tg', '')), 180), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'active_ingredient_ru', '')), 180), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage', '')), 120), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_tg', '')), 80), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'dosage_form_ru', '')), 80), ''),
        nullif(left(btrim(coalesce(v_payload ->> 'barcode', '')), 64), ''),
        v_analog_group_id,
        v_unit, not v_is_otc, false, true,
        coalesce(nullif(left(btrim(v_payload ->> 'category_key'), 64), ''), 'other'),
        v_is_otc,
        coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
        'custom-' || v_medicine_id::text
      );
    end if;

    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_medicine_id, 'org_id', v_staff.org_id
    );
    update public.processed_operations
       set result = v_result, processed_at = clock_timestamp()
     where client_uuid = v_client_uuid;
    return v_result;
  end if;

  if v_type in ('stock_receipt', 'stocktake', 'write_off') then
    -- Validate the target before the legacy delegate can write a movement.
    if v_staff.role::text not in ('director', 'manager', 'pharmacist') then
      raise exception 'stock_operation_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_medicine_id := nullif(v_payload ->> 'medicine_id', '')::uuid;
    v_qty := nullif(v_payload ->> 'quantity_delta', '')::numeric;
    if v_pharmacy_id is null or v_medicine_id is null or v_qty is null then
      raise exception 'stock_operation_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'stock_pharmacy_access_denied' using errcode = '42501';
    end if;
    if not exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and (m.org_id is null or m.org_id = v_staff.org_id)
        and m.is_active and m.deleted_at is null
    ) then
      raise exception 'stock_medicine_access_denied' using errcode = '42501';
    end if;

    -- A retry is delegated immediately. The legacy idempotency marker is the
    -- source of truth and prevents metadata/batch duplication on retries.
    if exists (select 1 from public.processed_operations where client_uuid = v_client_uuid) then
      return public.apply_sync_operation_v1_legacy(p_operation);
    end if;

    v_result := public.apply_sync_operation_v1_legacy(p_operation);
    if v_result ->> 'status' <> 'applied' then
      return v_result;
    end if;

    v_occurred_at := coalesce(
      nullif(v_payload ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    select i.min_threshold, i.purchase_price, i.retail_price
      into v_existing_min_threshold, v_existing_purchase_price, v_existing_retail_price
    from public.inventory i
    where i.pharmacy_id = v_pharmacy_id and i.medicine_id = v_medicine_id
    for update;
    v_min_threshold := case
      when v_payload ? 'min_threshold'
        then coalesce(nullif(v_payload ->> 'min_threshold', '')::numeric, 0)
      else coalesce(v_existing_min_threshold, 0)
    end;
    v_purchase_price := case
      when v_payload ? 'purchase_price'
        then coalesce(nullif(v_payload ->> 'purchase_price', '')::numeric, 0)
      else coalesce(v_existing_purchase_price, 0)
    end;
    v_retail_price := case
      when v_payload ? 'retail_price'
        then coalesce(nullif(v_payload ->> 'retail_price', '')::numeric, 0)
      else coalesce(v_existing_retail_price, 0)
    end;

    insert into public.inventory as i(
      pharmacy_id, medicine_id, min_threshold, purchase_price, retail_price,
      is_active, server_updated_at
    ) values (
      v_pharmacy_id, v_medicine_id, v_min_threshold, v_purchase_price, v_retail_price,
      true, clock_timestamp()
    ) on conflict (pharmacy_id, medicine_id) do update
      set min_threshold = excluded.min_threshold,
          purchase_price = excluded.purchase_price,
          retail_price = excluded.retail_price,
          is_active = true,
          version = i.version + 1,
          updated_at = now(),
          server_updated_at = clock_timestamp();

    if v_type = 'stock_receipt' then
      v_batch_number := nullif(left(btrim(v_payload ->> 'batch_number'), 120), '');
      v_expiry_date := nullif(v_payload ->> 'expiry_date', '')::date;
      -- New clients send the local batch UUID so a pull on the same device
      -- upserts the existing batch instead of creating a second local row.
      -- Older clients omit it and keep the server-generated fallback.
      v_batch_id := coalesce(nullif(v_payload ->> 'batch_id', '')::uuid, gen_random_uuid());
      if exists (select 1 from public.inventory_batches b where b.id = v_batch_id) then
        raise exception 'batch_id_conflict' using errcode = '23505';
      end if;
      insert into public.inventory_batches(
        id, pharmacy_id, medicine_id, batch_number, expiry_date, quantity,
        purchase_price, retail_price, received_at, server_updated_at
      ) values (
        v_batch_id, v_pharmacy_id, v_medicine_id, v_batch_number, v_expiry_date, v_qty,
        v_purchase_price, v_retail_price, v_occurred_at, clock_timestamp()
      );
      perform public.fn_recalc_inventory(v_pharmacy_id, v_medicine_id);
    end if;
    return v_result;
  end if;

  return public.apply_sync_operation_v1_legacy(p_operation);
end $$;

revoke all on function public.apply_sync_operation_v1_legacy(jsonb) from public, anon, authenticated;
grant execute on function public.apply_sync_operation_v1_legacy(jsonb) to service_role;
revoke all on function public.apply_sync_operation_v1(jsonb) from public, anon;
grant execute on function public.apply_sync_operation_v1(jsonb) to authenticated, service_role;

comment on function public.apply_sync_operation_v1(jsonb) is
  'Authenticated atomic medicine/sale/return/stock/staff/shift sync with round-trippable stock batch IDs.';
