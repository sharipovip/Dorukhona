-- Requires all ordered migrations including 0016; isolated and rolled back.
begin;
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}',true);
select public.test_assert(public.set_loyalty_policy(
  '00000000-0000-0000-0000-0000000000b1','branch','fixed',500,'[]',0)=1,
  'director saves fixed 5% branch program');
select public.test_assert(public.register_loyalty_customer(
  '00000000-0000-0000-0000-000000000701','00000000-0000-0000-0000-0000000000b1',
  'A','B','992900000701','branch','darmoncust:v1:77777777777777777777777777777777',true)='created',
  'minimum-data card registration works');
select public.test_assert(not exists(
  select 1 from information_schema.columns where table_schema='public' and table_name='loyalty_customers'
    and column_name in ('birth_year','gender')),'birth year and gender are not retained');

select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated"}',true);
select public.test_assert((select discount_basis_points=500 from public.get_loyalty_checkout_quote_v1(
  '00000000-0000-0000-0000-0000000000d3','00000000-0000-0000-0000-0000000000b1',
  'darmoncust:v1:77777777777777777777777777777777')),'cashier gets current fixed quote online');
reset role;
-- A sale head contains no customer id; a separate idempotent RPC adds only the monthly aggregate.
insert into public.sales(id,client_uuid,pharmacy_id,cashier_id,subtotal,total_discount,total_amount,occurred_at)
values('00000000-0000-0000-0000-000000000702','00000000-0000-0000-0000-000000000703',
  '00000000-0000-0000-0000-0000000000b1','00000000-0000-0000-0000-0000000000d3',10,0,10,clock_timestamp());
select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated"}',true);
set local role authenticated;
select public.test_assert(public.record_loyalty_monthly_accrual_v1(
  '00000000-0000-0000-0000-0000000000d3','00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000000701','00000000-0000-0000-0000-000000000702',
  (select occurred_at from public.sales where id='00000000-0000-0000-0000-000000000702'),1000)='recorded',
  'cashier records minimal aggregate through checked RPC');
select public.test_assert(public.record_loyalty_monthly_accrual_v1(
  '00000000-0000-0000-0000-0000000000d3','00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000000701','00000000-0000-0000-0000-000000000702',
  (select occurred_at from public.sales where id='00000000-0000-0000-0000-000000000702'),1000)='duplicate',
  'retry does not double-count purchase');
select public.test_expect_sqlstate($q$select * from public.get_loyalty_monthly_summary_v1(
  '00000000-0000-0000-0000-0000000000d3','00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000000701',24)$q$,'42501','cashier cannot read history summary');
select public.test_expect_sqlstate($q$select * from public.loyalty_monthly_totals$q$,'42501','aggregate table is not directly readable');
reset role;
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}',true);
select public.test_assert((select count(*) from public.get_loyalty_monthly_summary_v1(
  '00000000-0000-0000-0000-0000000000d1','00000000-0000-0000-0000-0000000000b1',
  '00000000-0000-0000-0000-000000000701',24))=1,'director gets only monthly summary');
select public.test_assert((select purchase_count=1 and purchase_amount_minor=1000
  from public.get_loyalty_monthly_summary_v1(
    '00000000-0000-0000-0000-0000000000d1','00000000-0000-0000-0000-0000000000b1',
    '00000000-0000-0000-0000-000000000701',24)),'summary is counted once without item rows');
reset role;
rollback;
