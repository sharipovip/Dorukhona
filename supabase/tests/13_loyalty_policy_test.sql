-- Выполняется после 10_rls_test.sql; изменения откатываются.
begin;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}', true);
select public.test_assert(public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','network','fixed',300,'[]',0)=1,
 'директор задаёт фиксированную скидку и область сети');
select public.test_assert(public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','tiered',0,
 '[{"minimum_purchases":5,"basis_points":300},{"minimum_purchases":10,"basis_points":500}]',1)=2,
 'директор задаёт ступени и область филиала');
select public.test_expect_error($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',300,'[]',1)$q$,
 'устаревшая версия настройки отклоняется');
select public.test_expect_error($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','tiered',0,
 '[{"minimum_purchases":5,"basis_points":300},{"minimum_purchases":5,"basis_points":400}]',2)$q$,
 'повторный порог запрещён');
select public.test_expect_error($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',10001,'[]',2)$q$,
 'скидка свыше 100 процентов запрещена');
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated"}', true);
select public.test_assert((select count(*) from public.loyalty_policies)=0, 'кассир не видит настройки директора');
select public.test_expect_error($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',0,'[]',2)$q$, 'кассир не меняет настройки');
reset role;
rollback;
