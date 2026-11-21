-- Запускается после 10_rls_test.sql, использует его test_as/test_assert и данные.
-- Все изменения этого теста откатываются.
begin;
insert into auth.users(id, email) values ('00000000-0000-0000-0000-0000000000e1', 'other-director@darmon.tj');
insert into public.organizations(id,name,owner_id) values
  ('00000000-0000-0000-0000-0000000000e2','Other','00000000-0000-0000-0000-0000000000e1');
insert into public.pharmacies(id,org_id,name) values
  ('00000000-0000-0000-0000-0000000000e3','00000000-0000-0000-0000-0000000000e2','Other pharmacy');
insert into public.staff_profiles(id,user_id,org_id,full_name,role) values
  ('00000000-0000-0000-0000-0000000000e4','00000000-0000-0000-0000-0000000000e1','00000000-0000-0000-0000-0000000000e2','Other director','director');

set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated","app_meta":{"org_role":"director"}}', true);
select public.test_assert(public.create_pharmacy_expense(
  '00000000-0000-0000-0000-0000000000f1','00000000-0000-0000-0000-0000000000b1',
  'Барқ','',1000,'2026-01-01T00:00:00Z',null,null) = 'created', 'директор добавляет расход');
select public.test_assert(public.create_pharmacy_expense(
  '00000000-0000-0000-0000-0000000000f1','00000000-0000-0000-0000-0000000000b1',
  'Барқ','',1000,'2026-01-01T00:00:00Z',null,null) = 'duplicate', 'повтор не дублирует');
select public.test_expect_error($q$select public.create_pharmacy_expense(
  '00000000-0000-0000-0000-0000000000f1','00000000-0000-0000-0000-0000000000b1',
  'Барқ','',1001,'2026-01-01T00:00:00Z',null,null)$q$, 'изменённый повтор запрещён');
select public.test_expect_error($q$select public.create_pharmacy_expense(
  '00000000-0000-0000-0000-0000000000f2','00000000-0000-0000-0000-0000000000e3',
  'Об','',100,'2026-01-01T00:00:00Z',null,null)$q$, 'чужой филиал запрещён');
select public.test_expect_error($q$insert into public.pharmacy_expenses(id, org_id, pharmacy_id, created_by, category, amount_minor, occurred_at)
  values('00000000-0000-0000-0000-0000000000f3','00000000-0000-0000-0000-0000000000a1',
  '00000000-0000-0000-0000-0000000000b1','00000000-0000-0000-0000-0000000000d1','X',1,now())$q$, 'прямой insert запрещён');
select public.test_expect_error($q$delete from public.pharmacy_expenses$q$, 'удаление запрещено');
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated","app_meta":{"org_role":"director"}}', true);
select public.test_assert((select count(*) from public.pharmacy_expenses) = 0, 'кассир не видит расходы');
select public.test_expect_error($q$select public.create_pharmacy_expense(
  '00000000-0000-0000-0000-0000000000f4','00000000-0000-0000-0000-0000000000b1',
  'Об','',100,'2026-01-01T00:00:00Z',null,null)$q$, 'кассир не может создавать расход');
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000e1","role":"authenticated","app_meta":{"org_role":"director"}}', true);
select public.test_assert((select count(*) from public.pharmacy_expenses) = 0, 'директор другой организации не видит расходы');
reset role;
-- Старый JWT может утверждать, что пользователь директор: проверяется живая роль.
update public.staff_profiles set role = 'cashier' where id = '00000000-0000-0000-0000-0000000000d1';
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated","app_meta":{"org_role":"director"}}', true);
select public.test_assert((select count(*) from public.pharmacy_expenses) = 0, 'старая роль в JWT не даёт доступ после изменения профиля');
reset role;
rollback;
