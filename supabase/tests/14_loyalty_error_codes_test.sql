-- Явные SQLSTATE: ошибка не считается успехом, если причина оказалась иной.
begin;
create or replace function public.test_expect_sqlstate(p_sql text, expected text, label text)
returns void language plpgsql as $$
declare actual text;
begin
  begin
    execute p_sql;
  exception when others then
    get stacked diagnostics actual = returned_sqlstate;
    if actual <> expected then raise exception 'WRONG SQLSTATE %: expected %, got %', label, expected, actual; end if;
    raise notice '  OK  % [%]', label, actual;
    return;
  end;
  raise exception 'MISSING ERROR: %', label;
end $$;
grant execute on function public.test_expect_sqlstate(text,text,text) to authenticated;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}', true);
select public.test_expect_sqlstate($q$select public.register_loyalty_customer(
 '00000000-0000-0000-0000-000000000111','00000000-0000-0000-0000-0000000000b1',
 'A','B','992900000001',1990,'unspecified','branch',
 'darmoncust:v1:55555555555555555555555555555555',false)$q$,'22023','нет согласия');
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',10001,'[]',0)$q$,'22023','скидка выше 100');
select public.test_assert(public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',300,'[]',0)=1,'первое сохранение версии');
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',400,'[]',0)$q$,'40001','конфликт версии');
select public.test_assert(public.register_loyalty_customer(
 '00000000-0000-0000-0000-000000000111','00000000-0000-0000-0000-0000000000b1',
 'A','B','992900000001',1990,'unspecified','branch',
 'darmoncust:v1:55555555555555555555555555555555',true)='created','карточка создана');
select public.test_expect_sqlstate($q$select public.register_loyalty_customer(
 '00000000-0000-0000-0000-000000000111','00000000-0000-0000-0000-0000000000b1',
 'A','B','992900000002',1990,'unspecified','branch',
 'darmoncust:v1:55555555555555555555555555555555',true)$q$,'23505','повтор с иными данными');
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated"}', true);
select public.test_expect_sqlstate($q$select * from public.loyalty_card_tokens$q$,'42501','токены не выдаются');
select public.test_expect_sqlstate($q$select * from public.lookup_loyalty_card(
 '00000000-0000-0000-0000-0000000000b2','darmoncust:v1:55555555555555555555555555555555')$q$,'42501','кассир не выбирает другой филиал');
reset role;
insert into auth.users(id,email) values ('00000000-0000-0000-0000-000000000121','test-other-owner@example.test');
insert into public.organizations(id,name,owner_id) values ('00000000-0000-0000-0000-000000000122','Other','00000000-0000-0000-0000-000000000121');
insert into public.pharmacies(id,org_id,name) values ('00000000-0000-0000-0000-000000000123','00000000-0000-0000-0000-000000000122','Other');
insert into public.staff_profiles(id,user_id,org_id,full_name,role) values ('00000000-0000-0000-0000-000000000124','00000000-0000-0000-0000-000000000121','00000000-0000-0000-0000-000000000122','Director','director');
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}', true);
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-000000000123','network','fixed',300,'[]',0)$q$,'42501','директор не меняет настройки чужой организации');
select public.test_assert(public.register_loyalty_customer(
 '00000000-0000-0000-0000-000000000125','00000000-0000-0000-0000-0000000000b1',
 'C','D','992900000004',1990,'unspecified','network',
 'darmoncust:v1:66666666666666666666666666666666',true)='created','сетевая карточка создана');
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-000000000121","role":"authenticated"}', true);
select public.test_assert((select count(*) from public.lookup_loyalty_card(
 '00000000-0000-0000-0000-000000000123','darmoncust:v1:66666666666666666666666666666666'))=0,
 'сетевая карточка не видна в другой организации');
reset role;
rollback;
