-- Дополнительные проверки валидации и немедленного отзыва роли; после 10 и 14.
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
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated","app_meta":{"org_role":"director"}}', true);
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','tiered',0,
 '[{"minimum_purchases":null,"basis_points":300}]',0)$q$,'22023','null в ступени запрещён');
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','tiered',0,
 '[{"minimum_purchases":1.5,"basis_points":300}]',0)$q$,'22023','дробный порог запрещён');
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',500,
 '[{"minimum_purchases":5,"basis_points":300}]',0)$q$,'22023','фиксированная скидка и ступени несовместимы');
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','tiered',300,'[]',0)$q$,'22023','ступени и фиксированный процент несовместимы');
select public.test_expect_sqlstate($q$select public.lookup_loyalty_card(
 '00000000-0000-0000-0000-0000000000b1','passport-123')$q$,'22023','невалидный QR запрещён');
reset role;
update public.staff_profiles set role='cashier' where id='00000000-0000-0000-0000-0000000000d1';
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated","app_meta":{"org_role":"director"}}', true);
select public.test_expect_sqlstate($q$select public.set_loyalty_policy(
 '00000000-0000-0000-0000-0000000000b1','branch','fixed',0,'[]',0)$q$,'42501','отозванная роль директора не действует по старому JWT');
reset role;
rollback;
