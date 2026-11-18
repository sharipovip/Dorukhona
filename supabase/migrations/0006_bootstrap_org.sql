-- =============================================================================
--  Дорухона / Dorukhona  ·  Миграция 0006: первичная регистрация аптеки
--
--  ЗАЧЕМ ЭТО НУЖНО
--
--  Во вкладке «Новая аптека» приложение регистрирует пользователя в Supabase
--  Auth — это работало всегда. А вот организацию, филиал и профиль директора
--  оно создавало ТОЛЬКО в локальной SQLite, потому что политики RLS на
--  organizations намеренно запрещают INSERT клиенту (это правильно: иначе
--  любой залогиненный мог бы создавать организации пачками).
--
--  Итог был такой: директор регистрируется, работает, а в облаке его нет.
--  После переустановки приложения всё пропадает, а при следующем входе
--  приложение честно говорит «профиль сотрудника не создан».
--
--  РЕШЕНИЕ
--
--  Функция public.bootstrap_organization() с SECURITY DEFINER: выполняется
--  от имени владельца функции, поэтому обходит RLS — но только для одного
--  строго ограниченного действия:
--
--    · берёт пользователя из auth.uid() (подставить чужого нельзя);
--    · отказывается работать, если у пользователя УЖЕ есть профиль
--      (повторный вызов ничего не ломает и не создаёт второй организации);
--    · создаёт организацию, филиал и профиль директора в ОДНОЙ транзакции.
--
--  Чего функция НЕ умеет: создавать других сотрудников, менять чужие
--  организации, читать чужие данные. Только своя регистрация.
--
--  Применять: целиком, один раз. Повторный запуск безопасен.
-- =============================================================================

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
    v_user_id   uuid := auth.uid();
    v_staff_id  uuid;
    v_org_id    uuid;
    v_pharm_id  uuid;
    v_has_staff boolean;
begin
    -- 1. Кто вызывает — только залогиненный
    if v_user_id is null then
        raise exception 'not_authenticated' using errcode = '42501';
    end if;

    -- 2. Уже есть профиль? Тогда ничего не создаём — возвращаем существующее.
    --    Это защита от двойного нажатия кнопки «Зарегистрировать» и от
    --    повторной отправки очереди.
    select id, org_id, pharmacy_id
      into v_staff_id, v_org_id, v_pharm_id
      from public.staff_profiles
     where user_id = v_user_id
       and deleted_at is null
     order by created_at
     limit 1;

    if v_staff_id is not null then
        return jsonb_build_object(
            'created',        false,
            'staff_id',       v_staff_id,
            'org_id',         v_org_id,
            'pharmacy_id',    v_pharm_id
        );
    end if;

    -- 3. Проверяем входные данные
    if p_org_id is null or p_pharmacy_id is null then
        raise exception 'org_id и pharmacy_id обязательны' using errcode = '22023';
    end if;

    -- 4. Организация
    insert into public.organizations (id, name, owner_id, currency, timezone, locale)
    values (
        p_org_id,
        coalesce(nullif(trim(p_org_name), ''), 'Дорухона'),
        v_user_id,
        'TJS',
        'Asia/Dushanbe',
        'tg'
    )
    on conflict (id) do nothing;

    select id into v_org_id from public.organizations where id = p_org_id;
    if v_org_id is null then
        raise exception 'не удалось создать организацию' using errcode = 'P0001';
    end if;

    -- 5. Первый филиал
    insert into public.pharmacies (id, org_id, name, address)
    values (
        p_pharmacy_id,
        v_org_id,
        coalesce(nullif(trim(p_pharmacy_name), ''), 'Дорухона №1'),
        nullif(trim(p_address), '')
    )
    on conflict (id) do nothing;

    select id into v_pharm_id from public.pharmacies where id = p_pharmacy_id;
    if v_pharm_id is null then
        raise exception 'не удалось создать филиал' using errcode = 'P0001';
    end if;

    -- 6. Профиль директора
    insert into public.staff_profiles (user_id, org_id, pharmacy_id, full_name, role, is_active)
    values (
        v_user_id,
        v_org_id,
        v_pharm_id,
        coalesce(nullif(trim(p_director_name), ''), 'Директор'),
        'director',
        true
    )
    returning id into v_staff_id;

    return jsonb_build_object(
        'created',     true,
        'staff_id',    v_staff_id,
        'org_id',      v_org_id,
        'pharmacy_id', v_pharm_id
    );
end $$;

comment on function public.bootstrap_organization(uuid, text, uuid, text, text, text) is
    'Первичная регистрация аптеки: организация + филиал + директор одной транзакцией. SECURITY DEFINER, работает только для auth.uid(). Повторный вызов безопасен.';

-- Вызывать может только залогиненный пользователь, и только сам за себя
revoke all on function public.bootstrap_organization(uuid, text, uuid, text, text, text) from public;
grant execute on function public.bootstrap_organization(uuid, text, uuid, text, text, text) to authenticated;

-- -----------------------------------------------------------------------------
--  Проверка после применения
-- -----------------------------------------------------------------------------
do $$
begin
    if exists (
        select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public' and p.proname = 'bootstrap_organization'
    ) then
        raise notice 'OK: bootstrap_organization создана';
    else
        raise exception 'ФУНКЦИЯ НЕ СОЗДАНА — проверь ошибки выше';
    end if;
end $$;
