-- ============================================================================
-- УСТАРЕВШИЙ ФАЙЛ: регистрация директора
--
-- Не запускайте старый шестипараметровый bootstrap из предыдущей версии этого
-- файла: он не проверял legal metadata и не защищал от присоединения к чужой
-- организации. Актуальная безопасная версия находится в:
--
--   supabase/migrations/0019_secure_director_bootstrap_legal_consent.sql
--
-- Если SQL применяете вручную в Supabase SQL Editor, вставьте и выполните
-- содержимое указанной миграции целиком. Она создаёт
-- bootstrap_organization_v2, таблицу legal_consents и отключает клиентский
-- доступ к старому bootstrap_organization.
-- ============================================================================

revoke all on function public.bootstrap_organization(uuid, text, uuid, text, text, text)
  from public, anon, authenticated;

DO $$
begin
  if to_regclass('public.legal_consents') is null then
    raise notice 'Выполните актуальную миграцию 0019_secure_director_bootstrap_legal_consent.sql';
  else
    raise notice 'Старая функция закрыта; актуальная v2-миграция уже применена';
  end if;
end $$;
