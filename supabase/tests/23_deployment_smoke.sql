-- Read-only smoke check after applying migrations to an EMPTY TEST Supabase project.
-- Does not create, alter, or delete anything; does not prove RLS policies are correct.
do $$
declare
  v_table text;
  v_required_tables text[] := array[
    'organizations', 'pharmacies', 'staff_profiles',
    'pharmacy_expenses', 'pharmacy_expense_categories', 'pharmacy_electricity_settings',
    'loyalty_customers', 'loyalty_card_tokens',
    'loyalty_policies', 'loyalty_lookup_limits', 'loyalty_lookup_audit',
    'loyalty_monthly_totals', 'loyalty_accrual_dedup'
  ];
  v_required_functions text[] := array[
    'custom_access_token_hook', 'create_pharmacy_expense_v3',
    'fetch_pharmacy_expenses_v3', 'upsert_pharmacy_expense_category_v1',
    'fetch_pharmacy_expense_categories_v1', 'upsert_pharmacy_electricity_settings_v1',
    'fetch_pharmacy_electricity_settings_v1', 'lookup_loyalty_card',
    'register_loyalty_customer', 'get_loyalty_checkout_quote_v1',
    'record_loyalty_monthly_accrual_v1', 'get_loyalty_monthly_summary_v1',
    'cleanup_loyalty_lookup_audit'
  ];
  v_function text;
begin
  foreach v_table in array v_required_tables loop
    if to_regclass(format('public.%I', v_table)) is null then
      raise exception 'Missing required table public.%', v_table;
    end if;
    if not exists (
      select 1 from pg_class c
      join pg_namespace n on n.oid=c.relnamespace
      where n.nspname='public' and c.relname=v_table and c.relrowsecurity
    ) then
      raise exception 'RLS is not enabled for public.%', v_table;
    end if;
  end loop;

  foreach v_function in array v_required_functions loop
    if not exists (
      select 1 from pg_proc p
      join pg_namespace n on n.oid=p.pronamespace
      where n.nspname='public' and p.proname=v_function
    ) then
      raise exception 'Missing required function public.%', v_function;
    end if;
  end loop;
end $$;

-- Inventory only; inspect grants/policies and test them with real role tokens separately.
select 'table' as object_type, c.relname as object_name,
       c.relrowsecurity as rls_enabled
from pg_class c join pg_namespace n on n.oid=c.relnamespace
where n.nspname='public'
  and c.relname = any(array[
    'organizations','pharmacies','staff_profiles','pharmacy_expenses',
    'pharmacy_expense_categories','pharmacy_electricity_settings','loyalty_customers','loyalty_card_tokens','loyalty_policies',
    'loyalty_lookup_limits','loyalty_lookup_audit','loyalty_monthly_totals','loyalty_accrual_dedup'
  ])
order by c.relname;

select schemaname, tablename, policyname, roles, cmd
from pg_policies
where schemaname='public'
  and tablename = any(array[
    'pharmacy_expenses','pharmacy_expense_categories','pharmacy_electricity_settings',
    'loyalty_customers','loyalty_card_tokens',
    'loyalty_policies','loyalty_lookup_limits','loyalty_lookup_audit','loyalty_monthly_totals','loyalty_accrual_dedup'
  ])
order by tablename, policyname;

select extname, extversion
from pg_extension
where extname in ('pgcrypto','pg_trgm','pg_cron')
order by extname;
