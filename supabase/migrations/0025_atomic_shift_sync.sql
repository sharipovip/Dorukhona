-- Dorukhona 0025: sync cashier shifts before sales.
--
-- Sales carry a local shift_id. Before this contract existed, shifts were only
-- stored in Room, so the server rejected an otherwise valid sale on the shifts
-- foreign key. Keep shift open/close in the same idempotent operation contract;
-- the outbox order guarantees shift_open is applied before its sale.

create or replace function public.apply_sync_operation_v1(p_operation jsonb)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_staff public.staff_profiles;
  v_operation_id uuid;
  v_type text;
  v_payload jsonb;
  v_sale jsonb;
  v_item jsonb;
  v_items jsonb;
  v_pharmacy_id uuid;
  v_client_uuid uuid;
  v_occurred_at timestamptz;
  v_sale_id uuid;
  v_shift_id uuid;
  v_return_id uuid;
  v_target_id uuid;
  v_target_user_id uuid;
  v_medicine_id uuid;
  v_batch_id uuid;
  v_qty numeric;
  v_price numeric;
  v_purchase_price numeric;
  v_discount numeric;
  v_total numeric;
  v_subtotal numeric;
  v_total_discount numeric;
  v_payment_method public.payment_method;
  v_result jsonb;
  v_duplicate_result jsonb;
  v_inserted boolean;
  v_row_count integer;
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

  -- Reserve the idempotency key before any business side effect.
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

  if v_type = 'sale' then
    v_sale := v_payload -> 'sale';
    v_items := v_payload -> 'items';
    if v_sale is null or jsonb_typeof(v_sale) <> 'object'
       or v_items is null or jsonb_typeof(v_items) <> 'array'
       or jsonb_array_length(v_items) = 0 then
      raise exception 'sale_requires_head_and_items' using errcode = '22023';
    end if;

    v_pharmacy_id := nullif(v_sale ->> 'pharmacy_id', '')::uuid;
    if v_pharmacy_id is null then
      raise exception 'sale_pharmacy_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'sale_pharmacy_access_denied' using errcode = '42501';
    end if;
    if nullif(v_sale ->> 'cashier_id', '') is not null
       and (v_sale ->> 'cashier_id')::uuid <> v_staff.id then
      raise exception 'sale_cashier_mismatch' using errcode = '42501';
    end if;

    v_occurred_at := coalesce(
      nullif(v_sale ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz
    );
    if v_occurred_at is null then
      raise exception 'sale_occurred_at_required' using errcode = '22023';
    end if;
    if nullif(v_sale ->> 'total_amount', '') is null then
      raise exception 'sale_total_required' using errcode = '22023';
    end if;

    v_total := (v_sale ->> 'total_amount')::numeric;
    v_total_discount := coalesce(nullif(v_sale ->> 'discount_amount', '')::numeric, 0);
    v_subtotal := coalesce(nullif(v_sale ->> 'subtotal', '')::numeric, v_total + v_total_discount);
    if v_total < 0 or v_total_discount < 0 or v_subtotal < 0 then
      raise exception 'sale_amounts_invalid' using errcode = '22023';
    end if;
    v_payment_method := coalesce(nullif(lower(v_sale ->> 'payment_method'), '')::public.payment_method, 'cash');
    v_sale_id := coalesce(nullif(v_sale ->> 'id', '')::uuid, gen_random_uuid());

    insert into public.sales(
      id, client_uuid, pharmacy_id, cashier_id, shift_id, receipt_no,
      subtotal, total_discount, total_amount, payment_method,
      note, device_uuid, occurred_at
    ) values (
      v_sale_id, v_client_uuid, v_pharmacy_id, v_staff.id,
      nullif(v_sale ->> 'shift_id', '')::uuid,
      nullif(left(v_sale ->> 'receipt_no', 160), ''),
      v_subtotal, v_total_discount, v_total, v_payment_method,
      nullif(left(v_sale ->> 'note', 1000), ''),
      nullif(left(coalesce(v_sale ->> 'device_id', p_operation ->> 'device_id'), 128), ''),
      v_occurred_at
    );

    for v_item in select value from jsonb_array_elements(v_items) loop
      v_medicine_id := nullif(v_item ->> 'medicine_id', '')::uuid;
      v_qty := nullif(v_item ->> 'quantity', '')::numeric;
      v_price := coalesce(nullif(v_item ->> 'price_at_sale', '')::numeric, 0);
      v_purchase_price := coalesce(nullif(v_item ->> 'purchase_price', '')::numeric, 0);
      v_discount := coalesce(nullif(v_item ->> 'discount', '')::numeric, 0);
      if v_medicine_id is null or v_qty is null or v_qty <= 0
         or v_price < 0 or v_purchase_price < 0 or v_discount < 0 then
        raise exception 'sale_item_invalid' using errcode = '22023';
      end if;
      v_batch_id := nullif(v_item ->> 'batch_id', '')::uuid;

      insert into public.sale_items(
        id, sale_id, pharmacy_id, occurred_at, medicine_id, batch_id,
        medicine_name, quantity, price_at_sale, purchase_price, discount
      ) values (
        coalesce(nullif(v_item ->> 'id', '')::uuid, gen_random_uuid()),
        v_sale_id, v_pharmacy_id, v_occurred_at, v_medicine_id, v_batch_id,
        left(coalesce(nullif(v_item ->> 'medicine_name', ''), v_medicine_id::text), 220),
        v_qty, v_price, v_purchase_price, v_discount
      );

      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, batch_id, movement_type,
        qty_delta, unit_cost, retail_price, ref_type, ref_id,
        reason, created_by, device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id, v_batch_id, 'sale',
        -v_qty, v_purchase_price, v_price, 'sale', v_sale_id,
        'продажа', v_staff.id,
        nullif(left(coalesce(v_sale ->> 'device_id', p_operation ->> 'device_id'), 128), ''),
        v_occurred_at
      );
    end loop;

    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_sale_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type = 'shift_open' then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist', 'cashier') then
      raise exception 'shift_open_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_shift_id := nullif(coalesce(v_payload ->> 'shift_id', v_payload ->> 'id'), '')::uuid;
    v_target_id := nullif(v_payload ->> 'cashier_id', '')::uuid;
    v_occurred_at := coalesce(
      nullif(v_payload ->> 'opened_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    if v_pharmacy_id is null or v_shift_id is null or v_target_id is null
       or v_target_id <> v_staff.id then
      raise exception 'shift_open_fields_invalid' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'shift_open_pharmacy_access_denied' using errcode = '42501';
    end if;
    if exists (
      select 1 from public.shifts s
      where s.pharmacy_id = v_pharmacy_id and s.cashier_id = v_target_id and s.closed_at is null
        and s.id <> v_shift_id
    ) then
      raise exception 'shift_already_open' using errcode = '23505';
    end if;
    insert into public.shifts(
      id, client_uuid, pharmacy_id, cashier_id, device_uuid, opened_at, opening_cash
    ) values (
      v_shift_id, v_client_uuid, v_pharmacy_id, v_target_id,
      nullif(left(coalesce(p_operation ->> 'device_id', v_payload ->> 'device_id'), 128), ''),
      v_occurred_at,
      coalesce(nullif(v_payload ->> 'opening_cash', '')::numeric, 0)
    ) on conflict do nothing;
    get diagnostics v_row_count = row_count;
    v_result := jsonb_build_object(
      'status', case when v_row_count = 0 then 'duplicate' else 'applied' end,
      'client_uuid', v_client_uuid, 'server_id', v_shift_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type = 'shift_close' then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist', 'cashier') then
      raise exception 'shift_close_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_shift_id := nullif(v_payload ->> 'shift_id', '')::uuid;
    v_target_id := nullif(v_payload ->> 'cashier_id', '')::uuid;
    v_occurred_at := coalesce(
      nullif(v_payload ->> 'closed_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    if v_pharmacy_id is null or v_shift_id is null or v_target_id is null
       or v_target_id <> v_staff.id then
      raise exception 'shift_close_fields_invalid' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'shift_close_pharmacy_access_denied' using errcode = '42501';
    end if;
    update public.shifts
       set closed_at = v_occurred_at,
           closing_cash_actual = coalesce(nullif(v_payload ->> 'closing_cash_actual', '')::numeric, 0),
           updated_at = now(),
           server_updated_at = clock_timestamp()
     where id = v_shift_id and pharmacy_id = v_pharmacy_id and cashier_id = v_target_id
       and closed_at is null;
    get diagnostics v_row_count = row_count;
    if v_row_count = 0 then
      raise exception 'shift_not_open' using errcode = '40901';
    end if;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_shift_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type in ('stock_receipt', 'write_off', 'stocktake') then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist') then
      raise exception 'stock_operation_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(coalesce(v_payload ->> 'pharmacy_id', v_payload -> 'sale' ->> 'pharmacy_id'), '')::uuid;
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
    if v_type = 'stock_receipt' then
      if v_qty <= 0 then raise exception 'receipt_quantity_must_be_positive' using errcode = '22023'; end if;
    elsif v_type = 'write_off' then
      if v_qty > 0 then v_qty := -v_qty; end if;
      if v_qty = 0 then raise exception 'write_off_quantity_must_be_nonzero' using errcode = '22023'; end if;
    elsif v_qty = 0 then
      -- A stocktake with no delta is a valid idempotent no-op. It still gets
      -- recorded in processed_operations, but must not create a zero movement.
      v_result := jsonb_build_object(
        'status', 'applied', 'client_uuid', v_client_uuid,
        'pharmacy_id', v_pharmacy_id, 'no_op', true
      );
    end if;
    if v_result is null then
      v_occurred_at := coalesce(
        nullif(v_payload ->> 'occurred_at', '')::timestamptz,
        nullif(p_operation ->> 'occurred_at', '')::timestamptz,
        clock_timestamp()
      );

      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, movement_type, qty_delta,
        unit_cost, retail_price, ref_type, reason, created_by, device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id,
        case when v_type = 'stock_receipt' then 'receipt' else v_type end::public.movement_type,
        v_qty,
        nullif(v_payload ->> 'purchase_price', '')::numeric,
        nullif(v_payload ->> 'retail_price', '')::numeric,
        'sync', left(coalesce(v_payload ->> 'reason', v_type), 300), v_staff.id,
        nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
      );
      v_result := jsonb_build_object(
        'status', 'applied', 'client_uuid', v_client_uuid,
        'pharmacy_id', v_pharmacy_id
      );
    end if;

  elsif v_type = 'sale_return' then
    if v_staff.role::text not in ('director', 'manager', 'pharmacist', 'cashier') then
      raise exception 'return_role_denied' using errcode = '42501';
    end if;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    v_return_id := nullif(v_payload ->> 'return_id', '')::uuid;
    v_items := v_payload -> 'items';
    if v_pharmacy_id is null or v_return_id is null or v_items is null
       or jsonb_typeof(v_items) <> 'array' or jsonb_array_length(v_items) = 0 then
      raise exception 'return_fields_required' using errcode = '22023';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id
        and p.is_active and p.deleted_at is null
    ) or (v_staff.role::text <> 'director' and v_staff.pharmacy_id is distinct from v_pharmacy_id) then
      raise exception 'return_pharmacy_access_denied' using errcode = '42501';
    end if;
    if nullif(v_payload ->> 'sale_id', '') is not null and not exists (
      select 1 from public.sales s
      where s.id = (v_payload ->> 'sale_id')::uuid and s.pharmacy_id = v_pharmacy_id
    ) then
      raise exception 'return_sale_not_found' using errcode = '23503';
    end if;
    v_occurred_at := coalesce(
      nullif(v_payload ->> 'occurred_at', '')::timestamptz,
      nullif(p_operation ->> 'occurred_at', '')::timestamptz,
      clock_timestamp()
    );
    v_payment_method := coalesce(nullif(lower(v_payload ->> 'payment_method'), '')::public.payment_method, 'cash');
    insert into public.sale_returns(
      id, client_uuid, sale_id, pharmacy_id, cashier_id, shift_id,
      total_amount, payment_method, reason, device_uuid, occurred_at
    ) values (
      v_return_id, v_client_uuid, nullif(v_payload ->> 'sale_id', '')::uuid,
      v_pharmacy_id, v_staff.id, nullif(v_payload ->> 'shift_id', '')::uuid,
      coalesce(nullif(v_payload ->> 'total_amount', '')::numeric, 0), v_payment_method,
      left(nullif(v_payload ->> 'reason', ''), 300),
      nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
    );

    for v_item in select value from jsonb_array_elements(v_items) loop
      v_medicine_id := nullif(v_item ->> 'medicine_id', '')::uuid;
      v_qty := nullif(v_item ->> 'quantity', '')::numeric;
      if v_medicine_id is null or v_qty is null or v_qty <= 0 then
        raise exception 'return_item_invalid' using errcode = '22023';
      end if;
      v_batch_id := nullif(v_item ->> 'batch_id', '')::uuid;
      insert into public.sale_return_items(
        id, return_id, pharmacy_id, medicine_id, batch_id, quantity, price_at_sale
      ) values (
        coalesce(nullif(v_item ->> 'id', '')::uuid, gen_random_uuid()),
        v_return_id, v_pharmacy_id, v_medicine_id, v_batch_id, v_qty,
        coalesce(nullif(v_item ->> 'price_at_sale', '')::numeric, 0)
      );
      insert into public.stock_movements(
        client_uuid, pharmacy_id, medicine_id, batch_id, movement_type,
        qty_delta, retail_price, ref_type, ref_id, reason, created_by,
        device_uuid, occurred_at
      ) values (
        v_client_uuid, v_pharmacy_id, v_medicine_id, v_batch_id, 'return',
        v_qty, nullif(v_item ->> 'price_at_sale', '')::numeric,
        'return', v_return_id, 'возврат покупателя', v_staff.id,
        nullif(left(p_operation ->> 'device_id', 128), ''), v_occurred_at
      );
    end loop;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_return_id, 'pharmacy_id', v_pharmacy_id
    );

  elsif v_type = 'staff_upsert' then
    if v_staff.role::text <> 'director' then
      raise exception 'staff_write_role_denied' using errcode = '42501';
    end if;
    v_target_user_id := nullif(v_payload ->> 'user_id', '')::uuid;
    v_pharmacy_id := nullif(v_payload ->> 'pharmacy_id', '')::uuid;
    if v_target_user_id is null or v_pharmacy_id is null
       or nullif(btrim(v_payload ->> 'full_name'), '') is null then
      raise exception 'staff_fields_required' using errcode = '22023';
    end if;
    if not exists (select 1 from auth.users u where u.id = v_target_user_id) then
      raise exception 'auth_user_not_found' using errcode = '23503';
    end if;
    if not exists (
      select 1 from public.pharmacies p
      where p.id = v_pharmacy_id and p.org_id = v_staff.org_id and p.is_active and p.deleted_at is null
    ) then
      raise exception 'staff_pharmacy_access_denied' using errcode = '42501';
    end if;
    if lower(coalesce(v_payload ->> 'role', 'cashier')) = 'director' then
      raise exception 'staff_director_role_requires_owner_flow' using errcode = '42501';
    end if;
    v_target_id := coalesce(nullif(v_payload ->> 'id', '')::uuid, gen_random_uuid());
    insert into public.staff_profiles(
      id, user_id, org_id, pharmacy_id, full_name, role, phone, is_active, created_by
    ) values (
      v_target_id, v_target_user_id, v_staff.org_id, v_pharmacy_id,
      left(btrim(v_payload ->> 'full_name'), 160),
      lower(coalesce(v_payload ->> 'role', 'cashier'))::public.staff_role,
      nullif(left(v_payload ->> 'phone', 32), ''), true, v_staff.id
    ) on conflict (user_id) where deleted_at is null do update set
      org_id = excluded.org_id,
      pharmacy_id = excluded.pharmacy_id,
      full_name = excluded.full_name,
      role = excluded.role,
      phone = excluded.phone,
      is_active = true,
      deleted_at = null,
      updated_at = now();
    select s.id into v_target_id from public.staff_profiles s
    where s.user_id = v_target_user_id and s.deleted_at is null;
    v_result := jsonb_build_object(
      'status', 'applied', 'client_uuid', v_client_uuid,
      'server_id', v_target_id, 'pharmacy_id', v_pharmacy_id
    );

  else
    raise exception 'unsupported_sync_operation_type' using errcode = '22023';
  end if;

  update public.processed_operations
  set pharmacy_id = v_pharmacy_id,
      result = v_result,
      processed_at = clock_timestamp()
  where client_uuid = v_client_uuid;

  return v_result;
end $$;

revoke all on function public.apply_sync_operation_v1(jsonb) from public, anon;
grant execute on function public.apply_sync_operation_v1(jsonb) to authenticated, service_role;

comment on function public.apply_sync_operation_v1(jsonb) is
  'Authenticated atomic sale/return/stock/staff/shift sync. Idempotency marker and all side effects share one transaction.';
