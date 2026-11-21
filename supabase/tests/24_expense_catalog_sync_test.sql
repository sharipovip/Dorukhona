-- Requires fixtures/functions from 10_rls_test.sql; transaction is rolled back.
begin;
create or replace function public.test_expect_sqlstate(p_sql text, expected text, label text)
returns void language plpgsql as $$
declare actual text;
begin
  begin execute p_sql;
  exception when others then
    get stacked diagnostics actual = returned_sqlstate;
    if actual <> expected then raise exception 'WRONG SQLSTATE %: expected %, got %', label, expected, actual; end if;
    raise notice '  OK  % [%]', label, actual; return;
  end;
  raise exception 'MISSING ERROR: %', label;
end $$;
grant execute on function public.test_expect_sqlstate(text,text,text) to authenticated;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated","app_meta":{"org_role":"director"}}', true);

select public.test_assert((select count(*) = 1 from public.upsert_pharmacy_expense_category_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000001201', 'Delivery', true)),
  'director creates a branch-scoped category');
select public.test_assert((select id = '00000000-0000-0000-0000-000000001201'::uuid
  from public.upsert_pharmacy_expense_category_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000001202', ' delivery ', true)),
  'same normalized category resolves to one canonical server row');
select public.test_assert((select count(*) = 1 from public.fetch_pharmacy_expense_categories_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1')),
  'category pull returns one row for one pharmacy');
select public.test_assert((select count(*) = 0 from public.fetch_pharmacy_expense_categories_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b2')),
  'category catalog is isolated between pharmacies');

select public.test_assert((select not is_active from public.upsert_pharmacy_expense_category_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000001201', 'Delivery', false)),
  'archive state is synchronized and retained');
select public.test_assert((select name = 'Delivery' from public.upsert_pharmacy_expense_category_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000001201', 'Courier', true)),
  'rename/reactivation updates the same category');

select public.test_assert((select tariff_text = '0,169' from public.upsert_pharmacy_electricity_settings_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1', '0,169')),
  'director saves a positive branch tariff');
select public.test_assert((select count(*) = 1 from public.fetch_pharmacy_electricity_settings_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1')),
  'tariff pull returns the saved setting');
select public.test_assert((select count(*) = 0 from public.fetch_pharmacy_electricity_settings_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b2')),
  'tariff is isolated between pharmacies');

select public.test_expect_sqlstate($q$select * from public.upsert_pharmacy_electricity_settings_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1', '0')$q$,
  '22023', 'zero tariff rejected');
select public.test_expect_sqlstate($q$select * from public.upsert_pharmacy_electricity_settings_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000b1', '1.12345')$q$,
  '22023', 'tariff precision rejected');
select public.test_expect_sqlstate($q$select * from public.fetch_pharmacy_expense_categories_v1(
  '00000000-0000-0000-0000-0000000000d3', '00000000-0000-0000-0000-0000000000b1')$q$,
  '42501', 'cashier cannot sync director catalog');
select public.test_expect_sqlstate($q$select * from public.fetch_pharmacy_electricity_settings_v1(
  '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000e3')$q$,
  '42501', 'director cannot access another organization');
select public.test_expect_sqlstate($q$select * from public.pharmacy_expense_categories$q$,
  '42501', 'authenticated cannot bypass category RPC');
select public.test_expect_sqlstate($q$select * from public.pharmacy_electricity_settings$q$,
  '42501', 'authenticated cannot bypass tariff RPC');

reset role;
rollback;
