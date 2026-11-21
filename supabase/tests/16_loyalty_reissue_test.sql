-- Миграции и тесты запускаются на временной базе; все изменения откатываются.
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
select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}',true);
select public.test_assert(public.register_loyalty_customer(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-0000000000b1',
 'A','B','992900000001',1990,'unspecified','network',
 'darmoncust:v1:11111111111111111111111111111111',true)='created','создана карточка');
select public.test_assert((select version from public.loyalty_card_status('00000000-0000-0000-0000-000000000201'))=1,'версия карточки 1');
select public.test_expect_sqlstate($q$select public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000202',1,
 'darmoncust:v1:22222222222222222222222222222222',false)$q$,'22023','без отметки о проверке нельзя перевыпустить');
select public.test_assert(public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000202',1,
 'darmoncust:v1:22222222222222222222222222222222',true)->>'status'='created','карточка перевыпущена');
select public.test_assert((select count(*) from public.lookup_loyalty_card(
 '00000000-0000-0000-0000-0000000000b1','darmoncust:v1:11111111111111111111111111111111'))=0,'старый QR недействителен');
select public.test_assert((select count(*) from public.lookup_loyalty_card(
 '00000000-0000-0000-0000-0000000000b1','darmoncust:v1:22222222222222222222222222222222'))=1,'новый QR действует');
select public.test_assert(public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000202',1,
 'darmoncust:v1:22222222222222222222222222222222',true)->>'status'='duplicate','повтор идемпотентен');
select public.test_expect_sqlstate($q$select public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000203',1,
 'darmoncust:v1:33333333333333333333333333333333',true)$q$,'40001','устаревшая версия отклонена');
select public.test_expect_sqlstate($q$select public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000202',1,
 'darmoncust:v1:33333333333333333333333333333333',true)$q$,'23505','повтор с новым QR отклонён');
select public.test_assert(public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000203',2,
 'darmoncust:v1:33333333333333333333333333333333',true)->>'status'='created','второй перевыпуск');
select public.test_assert(public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000202',1,
 'darmoncust:v1:22222222222222222222222222222222',true)->>'status'='superseded','старый ответ нельзя показать как действительную карту');
select public.test_expect_sqlstate($q$select public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000205',3,
 'darmoncust:v1:11111111111111111111111111111111',true)$q$,'23505','старый QR нельзя использовать повторно');
select public.test_expect_sqlstate($q$select public.register_loyalty_customer(
 '00000000-0000-0000-0000-000000000206','00000000-0000-0000-0000-0000000000b1',
 'C','D','992900000002',1990,'unspecified','network',
 'darmoncust:v1:22222222222222222222222222222222',true)$q$,'23505','старый QR нельзя отдать другому клиенту');
select public.test_assert((select count(*) from public.loyalty_customers where id='00000000-0000-0000-0000-000000000206')=0,'неудачная регистрация откатывается');
select public.test_expect_sqlstate($q$select * from public.loyalty_card_reissues$q$,'42501','журнал закрыт для клиента');
select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated"}',true);
select public.test_expect_sqlstate($q$select public.reissue_loyalty_card(
 '00000000-0000-0000-0000-000000000201','00000000-0000-0000-0000-000000000204',3,
 'darmoncust:v1:44444444444444444444444444444444',true)$q$,'42501','кассир не перевыпускает');
reset role;
rollback;
