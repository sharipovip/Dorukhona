begin;
create or replace function public.test_expect_sqlstate(p_sql text,expected text,label text)
returns void language plpgsql as $$
declare actual text;
begin
  begin execute p_sql;
  exception when others then
    get stacked diagnostics actual=returned_sqlstate;
    if actual<>expected then raise exception 'WRONG SQLSTATE % expected % got %',label,expected,actual; end if;
    raise notice '  OK  % [%]',label,actual; return;
  end;
  raise exception 'MISSING ERROR: %',label;
end $$;
grant execute on function public.test_expect_sqlstate(text,text,text) to authenticated;
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}',true);
select public.test_assert(public.register_loyalty_customer(
 '00000000-0000-0000-0000-000000000601','00000000-0000-0000-0000-0000000000b1','A','B','992900000001',
 1990,'unspecified','branch','darmoncust:v1:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',true)='created','карточка создана');
select public.test_assert((select count(*) from public.lookup_loyalty_card(
 '00000000-0000-0000-0000-0000000000b1','darmoncust:v1:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'))=1,'найдена карточка');
select public.test_assert((select count(*) from public.lookup_loyalty_card(
 '00000000-0000-0000-0000-0000000000b1','darmoncust:v1:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb'))=0,'неизвестная карточка не найдена');
select public.test_expect_sqlstate($q$select * from public.loyalty_lookup_audit$q$,'42501','прямой доступ к журналу закрыт');
select public.test_expect_sqlstate($q$select * from public.loyalty_lookup_limits$q$,'42501','прямой доступ к счётчикам закрыт');
select public.test_expect_sqlstate($q$select public.cleanup_loyalty_lookup_audit()$q$,'42501','клиент не удаляет журнал');
reset role;
select public.test_assert((select count(*) from public.loyalty_lookup_audit where customer_id='00000000-0000-0000-0000-000000000601' and found)=1,'попадание записано в аудит');
select public.test_assert((select count(*) from public.loyalty_lookup_audit where customer_id is null and not found)=1,'пустой поиск записан в аудит без идентификатора');
-- Срок хранения технический и предварительный: юридическое решение отдельно.
insert into public.loyalty_lookup_audit(staff_id,pharmacy_id,customer_id,found,occurred_at)
 values('00000000-0000-0000-0000-0000000000d1','00000000-0000-0000-0000-0000000000b1',null,false,clock_timestamp()-interval '91 days');
insert into public.loyalty_lookup_limits(staff_id,minute_start,attempts)
 values('00000000-0000-0000-0000-0000000000d1',date_trunc('minute',clock_timestamp()-interval '3 days'),1);
select public.cleanup_loyalty_lookup_audit();
select public.test_assert((select count(*) from public.loyalty_lookup_audit)=2,'очистка удаляет старую запись и сохраняет свежие');
select public.test_assert((select count(*) from public.loyalty_lookup_limits where minute_start < clock_timestamp()-interval '2 days')=0,'очищены старые счётчики');
-- Заполнение лимита делается в текущую минуту, чтобы тест не зависел от времени.
insert into public.loyalty_lookup_limits(staff_id,minute_start,attempts)
 values('00000000-0000-0000-0000-0000000000d1',date_trunc('minute',clock_timestamp()),30)
 on conflict(staff_id,minute_start) do update set attempts=30;
set local role authenticated;
select public.test_expect_sqlstate($q$select * from public.lookup_loyalty_card(
 '00000000-0000-0000-0000-0000000000b1','darmoncust:v1:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa')$q$,'P0001','лимит поиска применяется');
reset role;
rollback;
