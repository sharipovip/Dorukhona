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
select public.test_assert(public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000401','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'principal_repayment','2026-01')='created','создана выплата основного долга');
select public.test_assert((select cash_flow_kind='principal_repayment' and period_month='2026-01'
 from public.pharmacy_expenses where id='00000000-0000-0000-0000-000000000401'),'период и тип сохранены');
select public.test_assert(public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000401','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'principal_repayment','2026-01')='duplicate','повтор идемпотентен');
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000401','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'operating','2026-01')$q$,'23505','изменённый тип — конфликт');
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000401','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'principal_repayment','2026-02')$q$,'23505','изменённый месяц — конфликт');
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000402','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'principal_repayment','0000-01')$q$,'22023','нулевой год отклонён');
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000402','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'principal_repayment','2026-13')$q$,'22023','несуществующий месяц отклонён');
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000402','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'fake',null)$q$,'22023','неизвестный тип отклонён');
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense(
 '00000000-0000-0000-0000-000000000401','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null)$q$,'23505','старый клиент не подтверждает запись с другой классификацией');
select public.test_assert(public.create_pharmacy_expense(
 '00000000-0000-0000-0000-000000000403','00000000-0000-0000-0000-0000000000b1',
 'Об','',100,'2026-01-01T00:00:00Z',null,null)='created','старый клиент создаёт неклассифицированную запись');
select public.test_assert(public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000403','00000000-0000-0000-0000-0000000000b1',
 'Об','',100,'2026-01-01T00:00:00Z',null,null,'unclassified',null)='duplicate','новый клиент повторяет старую запись');
select set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-0000000000c3","role":"authenticated"}',true);
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense_v2(
 '00000000-0000-0000-0000-000000000402','00000000-0000-0000-0000-0000000000b1',
 'Кредит','',10000,'2026-01-01T00:00:00Z',null,null,'operating',null)$q$,'42501','кассир не создаёт запись');
select public.test_assert((select count(*) from public.pharmacy_expenses where id='00000000-0000-0000-0000-000000000401')=0,'кассир не читает записи');
reset role;
rollback;
