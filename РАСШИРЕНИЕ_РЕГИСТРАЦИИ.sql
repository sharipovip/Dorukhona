-- ============================================================================
--  ДОРУХОНА — РАСШИРЕНИЕ: регистрация аптеки прямо из приложения
--
--  КОГДА НУЖНО: если ВСЯ_БАЗА_ОДНИМ_ФАЙЛОМ.sql вы уже выполняли РАНЬШЕ
--  (до сегодняшнего дня), то функции bootstrap_organization у вас нет.
--  Без неё кнопка «Новая аптека» в приложении не сработает.
--
--  ГДЕ ЗАПУСКАТЬ: Supabase → SQL Editor → вставить целиком → Run.
--  Сколько займёт: 10 секунд.
--
--  Что делает: добавляет ОДНУ функцию. Ничего не удаляет, не меняет
--  таблицы, не трогает данные. Повторный запуск безопасен.
--
--  Если вы выполняете ВСЯ_БАЗА_ОДНИМ_ФАЙЛОМ.sql заново — этот файл
--  НЕ НУЖЕН, функция там уже есть в конце.
-- ============================================================================

create or replace function public.bootstrap_organization(
    p_org_id        uuid,
    p_org_name      text,
    p_pharmacy_id   uuid,
    p_pharmacy_name text,
    p_address       text default null,
    p_director_name text default null
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id  uuid := auth.uid();
    v_staff_id uuid;
    v_org_id   uuid;
    v_pharm_id uuid;
begin
    if v_user_id is null then
        raise exception 'not_authenticated' using errcode = '42501';
    end if;

    -- Уже есть профиль — второй раз не создаём
    select id, org_id, pharmacy_id
      into v_staff_id, v_org_id, v_pharm_id
      from public.staff_profiles
     where user_id = v_user_id
       and deleted_at is null
     order by created_at
     limit 1;

    if v_staff_id is not null then
        return jsonb_build_object(
            'created', false, 'staff_id', v_staff_id,
            'org_id', v_org_id, 'pharmacy_id', v_pharm_id);
    end if;

    if p_org_id is null or p_pharmacy_id is null then
        raise exception 'org_id и pharmacy_id обязательны' using errcode = '22023';
    end if;

    insert into public.organizations (id, name, owner_id, currency, timezone, locale)
    values (p_org_id,
            coalesce(nullif(trim(p_org_name), ''), 'Дорухона'),
            v_user_id, 'TJS', 'Asia/Dushanbe', 'tg')
    on conflict (id) do nothing;

    select id into v_org_id from public.organizations where id = p_org_id;
    if v_org_id is null then
        raise exception 'не удалось создать организацию' using errcode = 'P0001';
    end if;

    insert into public.pharmacies (id, org_id, name, address)
    values (p_pharmacy_id, v_org_id,
            coalesce(nullif(trim(p_pharmacy_name), ''), 'Дорухона №1'),
            nullif(trim(p_address), ''))
    on conflict (id) do nothing;

    select id into v_pharm_id from public.pharmacies where id = p_pharmacy_id;
    if v_pharm_id is null then
        raise exception 'не удалось создать филиал' using errcode = 'P0001';
    end if;

    insert into public.staff_profiles (user_id, org_id, pharmacy_id, full_name, role, is_active)
    values (v_user_id, v_org_id, v_pharm_id,
            coalesce(nullif(trim(p_director_name), ''), 'Директор'),
            'director', true)
    returning id into v_staff_id;

    return jsonb_build_object(
        'created', true, 'staff_id', v_staff_id,
        'org_id', v_org_id, 'pharmacy_id', v_pharm_id);
end $$;

revoke all on function public.bootstrap_organization(uuid, text, uuid, text, text, text) from public;
grant execute on function public.bootstrap_organization(uuid, text, uuid, text, text, text) to authenticated;

-- Проверка
do $$
begin
    if exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
               where n.nspname = 'public' and p.proname = 'bootstrap_organization') then
        raise notice 'ГОТОВО: регистрация аптеки из приложения включена';
    else
        raise exception 'ФУНКЦИЯ НЕ СОЗДАНА — смотри ошибки выше';
    end if;
end $$;
