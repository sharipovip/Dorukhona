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
select public.test_expect_sqlstate($q$select public.create_pharmacy_expense_v3(
 '00000000-0000-0000-0000-000000000501','00000000-0000-0000-0000-0000000000b1',
 'Rent','',12345,'2026-01-01T00:00:00Z',null,null,'operating','2026-01',
 '00000000-0000-0000-0000-0000000000d3')$q$,'42501','несовпадающий автор отклонён');
select public.test_assert((select count(*) from public.pharmacy_expenses where id='00000000-0000-0000-0000-000000000501')=0,'при неверном авторе записи нет');
select public.test_assert(public.create_pharmacy_expense_v3(
 '00000000-0000-0000-0000-000000000501','00000000-0000-0000-0000-0000000000b1',
 'Rent','',12345,'2026-01-01T00:00:00Z',null,null,'operating','2026-01',
 '00000000-0000-0000-0000-0000000000d1')='created','автор токена совпадает');
select public.test_assert(public.create_pharmacy_expense_v3(
 '00000000-0000-0000-0000-000000000501','00000000-0000-0000-0000-0000000000b1',
 'Rent','',12345,'2026-01-01T00:00:00Z',null,null,'operating','2026-01',
 '00000000-0000-0000-0000-0000000000d1')='duplicate','повтор безопасен');
select public.test_assert((select count(*) from public.fetch_pharmacy_expenses_v3(
 '00000000-0000-0000-0000-0000000000b1','00000000-0000-0000-0000-0000000000d1',null,200))=1,'чтение с привязкой автора');
select public.test_assert((select count(*) from public.fetch_pharmacy_expenses_v3(
 '00000000-0000-0000-0000-0000000000b1','00000000-0000-0000-0000-0000000000d1','00000000-0000-0000-0000-000000000501',200))=0,'курсор исключает предыдущую строку');
select public.test_expect_sqlstate($q$select * from public.fetch_pharmacy_expenses_v3(
 '00000000-0000-0000-0000-0000000000b1','00000000-0000-0000-0000-0000000000d3',null,200)$q$,'42501','чтение другим автором отклонено');
select public.test_expect_sqlstate($q$select * from public.fetch_pharmacy_expenses_v3(
 '00000000-0000-0000-0000-0000000000b1','00000000-0000-0000-0000-0000000000d1',null,201)$q$,'22023','слишком большая страница отклонена');
reset role;
rollback;
