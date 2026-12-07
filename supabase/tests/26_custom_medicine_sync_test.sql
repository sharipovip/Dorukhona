-- =============================================================================
-- Custom medicine + stock sync contract smoke test.
--
-- The preceding RLS fixture creates the director, organization and pharmacy.
-- Every assertion is inside a transaction so this test leaves no catalog,
-- inventory, batch or idempotency rows behind.
-- =============================================================================

begin;
set local role authenticated;
select public.test_as('00000000-0000-0000-0000-0000000000c1');

select public.test_assert(
  (public.apply_sync_operation_v1(jsonb_build_object(
    'client_uuid', '00000000-0000-0000-0000-00000000f101',
    'type', 'medicine_upsert',
    'occurred_at', clock_timestamp(),
    'device_id', 'sql-smoke',
    'payload', jsonb_build_object(
      'medicine_id', '00000000-0000-0000-0000-00000000f102',
      'name_tg', 'Тести нави синхронӣ',
      'name_ru', 'Тестовая синхронизация',
      'active_ingredient_tg', 'Моддаи тестӣ',
      'active_ingredient_ru', 'Тестовое вещество',
      'dosage', '500 мг',
      'dosage_form_tg', 'ҳабҳо',
      'dosage_form_ru', 'таблетки',
      'category_key', 'other',
      'is_otc', true,
      'dose_mg', '500',
      'unit', 'дона'
    )
  )) ->> 'status') = 'applied',
  'custom medicine operation is applied');

select public.test_assert(
  (select org_id = '00000000-0000-0000-0000-0000000000a1'
     and name_ru = 'Тестовая синхронизация'
     and is_otc
   from public.medicines
   where id = '00000000-0000-0000-0000-00000000f102'),
  'custom medicine is stored in the authenticated staff organization');

select public.test_assert(
  (public.apply_sync_operation_v1(jsonb_build_object(
    'client_uuid', '00000000-0000-0000-0000-00000000f101',
    'type', 'medicine_upsert',
    'occurred_at', clock_timestamp(),
    'payload', jsonb_build_object(
      'medicine_id', '00000000-0000-0000-0000-00000000f102',
      'name_tg', 'Дубль набора',
      'name_ru', 'Дубль набора'
    )
  )) ->> 'status') = 'duplicate',
  'retrying the medicine operation is idempotent');

select public.test_assert(
  (public.apply_sync_operation_v1(jsonb_build_object(
    'client_uuid', '00000000-0000-0000-0000-00000000f103',
    'type', 'stock_receipt',
    'occurred_at', clock_timestamp(),
    'device_id', 'sql-smoke',
    'payload', jsonb_build_object(
      'pharmacy_id', '00000000-0000-0000-0000-0000000000b1',
      'medicine_id', '00000000-0000-0000-0000-00000000f102',
      'quantity_delta', '3',
      'purchase_price', '11.50',
      'retail_price', '18.00',
      'min_threshold', '1',
      'batch_id', '00000000-0000-0000-0000-00000000f104',
      'batch_number', 'SYNC-1',
      'expiry_date', '2030-01-02'
    )
  )) ->> 'status') = 'applied',
  'stock receipt referencing the new medicine is applied');

select public.test_assert(
  (select quantity = 3 and min_threshold = 1 and purchase_price = 11.50 and retail_price = 18.00
   from public.inventory
   where pharmacy_id = '00000000-0000-0000-0000-0000000000b1'
     and medicine_id = '00000000-0000-0000-0000-00000000f102'),
  'stock quantity and changed warehouse metadata reach inventory');

select public.test_assert(
  (select quantity = 3 and batch_number = 'SYNC-1' and expiry_date = '2030-01-02'
   from public.inventory_batches
   where id = '00000000-0000-0000-0000-00000000f104'),
  'receipt batch reaches the server with the client id');

select public.test_assert(
  (public.pull_inventory_delta_v1(
    '00000000-0000-0000-0000-0000000000b1', null, null, 500
  ) -> 'inventory') @> jsonb_build_array(jsonb_build_object(
    'medicine_id', '00000000-0000-0000-0000-00000000f102',
    'quantity', 3,
    'retail_price', 18.00,
    'purchase_price', 11.50,
    'min_threshold', 1,
    'nearest_expiry', '2030-01-02'
  )),
  'pull keeps inventory prices threshold and expiry');

select public.test_assert(
  (public.pull_inventory_delta_v1(
    '00000000-0000-0000-0000-0000000000b1', null, null, 500
  ) -> 'batches') @> jsonb_build_array(jsonb_build_object(
    'id', '00000000-0000-0000-0000-00000000f104',
    'medicine_id', '00000000-0000-0000-0000-00000000f102',
    'batch_number', 'SYNC-1',
    'expiry_date', '2030-01-02',
    'quantity', 3
  )),
  'pull keeps the receipt batch');

select public.test_assert(
  (public.pull_inventory_delta_v1(
    '00000000-0000-0000-0000-0000000000b1', null, null, 500
  ) -> 'medicines') @> jsonb_build_array(jsonb_build_object(
    'id', '00000000-0000-0000-0000-00000000f102',
    'external_key', 'custom-00000000-0000-0000-0000-00000000f102',
    'name_ru', 'Тестовая синхронизация',
    'is_otc', true,
    'dose_mg', 500
  )),
  'pull returns the organization custom medicine');

rollback;
reset role;
