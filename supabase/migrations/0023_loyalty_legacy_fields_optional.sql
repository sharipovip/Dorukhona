-- Dorukhona 0023: allow the privacy-minimal loyalty registration overload.
--
-- Migration 0016 adds the 8-argument registration RPC used by the Android POS.
-- The older 10-argument RPC created birth_year and gender as NOT NULL legacy
-- fields, so the new RPC failed at INSERT even though it intentionally does not
-- collect those fields. Existing values are preserved; only the two retired
-- fields become nullable for new privacy-minimal cards.

alter table public.loyalty_customers
  alter column birth_year drop not null,
  alter column gender drop not null;

comment on column public.loyalty_customers.birth_year is
  'Legacy optional field; privacy-minimal card registration does not collect it.';
comment on column public.loyalty_customers.gender is
  'Legacy optional field; privacy-minimal card registration does not collect it.';
