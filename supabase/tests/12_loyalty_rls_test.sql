-- Тесты после 10_rls_test.sql. Данные этого теста откатываются.
begin;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}', true);
select public.test_assert(public.register_loyalty_customer(
  '00000000-0000-0000-0000-000000000101','00000000-0000-0000-0000-0000000000b1',
  'А','Б','992900000001',1990,'unspecified','branch',
  'darmoncust:v1:11111111111111111111111111111111',true) = 'created', 'директор создаёт карточку');
select public.test_assert(public.register_loyalty_customer(
  '00000000-0000-0000-0000-000000000101','00000000-0000-0000-0000-0000000000b1',
  'А','Б','992900000001',1990,'unspecified','branch',
  'darmoncust:v1:11111111111111111111111111111111',true) = 'duplicate', 'повтор не создаёт дубль');
select public.test_expect_error($q$select public.register_loyalty_customer(
  '00000000-0000-0000-0000-000000000101','00000000-0000-0000-0000-0000000000b1',
  'А','Б','992900000002',1990,'unspecified','branch',
  'darmoncust:v1:11111111111111111111111111111111',true)$q$, 'изменённый повтор отклоняется');
select public.test_expect_error($q$select public.register_loyalty_customer(
  '00000000-0000-0000-0000-000000000102','00000000-0000-0000-0000-0000000000b1',
  'А','Б','992900000001',1990,'unspecified','network',
  'darmoncust:v1:22222222222222222222222222222222',false)$q$, 'без согласия создание запрещено');
select public.test_assert(public.register_loyalty_customer(
  '00000000-0000-0000-0000-000000000103','00000000-0000-0000-0000-0000000000b1',
  'В','Г','992900000003',1990,'unspecified','network',
  'darmoncust:v1:33333333333333333333333333333333',true) = 'created', 'директор создаёт сетевую карточку');
select public.test_expect_error($q$select * from public.loyalty_card_tokens$q$, 'таблица кодов не читается клиентом');
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated"}', true);
select public.test_assert((select count(*) from public.loyalty_customers) = 0, 'кассир не видит реестр карточек');
select public.test_assert((select count(*) from public.lookup_loyalty_card(
  '00000000-0000-0000-0000-0000000000b1', 'darmoncust:v1:11111111111111111111111111111111') where verification_required) = 1,
  'кассир видит минимум и необходимость проверки личности');
select public.test_expect_error($q$select * from public.lookup_loyalty_card(
  '00000000-0000-0000-0000-0000000000b2', 'darmoncust:v1:11111111111111111111111111111111')$q$,
  'кассир не выбирает чужой филиал');
select public.test_expect_error($q$select public.register_loyalty_customer(
  '00000000-0000-0000-0000-000000000104','00000000-0000-0000-0000-0000000000b1',
  'А','Б','992900000001',1990,'unspecified','branch',
  'darmoncust:v1:44444444444444444444444444444444',true)$q$, 'кассир не регистрирует клиента');
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c4","role":"authenticated"}', true);
select public.test_assert((select count(*) from public.lookup_loyalty_card(
  '00000000-0000-0000-0000-0000000000b2', 'darmoncust:v1:11111111111111111111111111111111')) = 0,
  'карточка одного филиала не действует в другом');
select public.test_assert((select count(*) from public.lookup_loyalty_card(
  '00000000-0000-0000-0000-0000000000b2', 'darmoncust:v1:33333333333333333333333333333333')) = 1,
  'сетевая карточка находится в другом филиале');
reset role;
rollback;
