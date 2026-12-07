-- =============================================================================
-- Дорухона / Dorukhona  ·  Миграция 0029: приёмка товара из локального каталога
--
-- ПРОБЛЕМА
--
-- Приложение поставляет в APK справочник из 1201 препарата (тот же, что
-- публикует tools/catalog), а на сервере строки medicines появляются только
-- после публикации каталога (`Catalog weekly sync`). Пока каталог не
-- опубликован, на сервере лежат лишь 24 сеяных препарата.
--
-- apply_sync_operation_v1 на любую операцию склада требовала, чтобы medicine_id
-- уже существовал в public.medicines, иначе поднимала
-- `stock_medicine_access_denied` с кодом 42501 (insufficient_privilege).
-- PostgREST отдаёт такой код как HTTP 403, Worker считал это отказом сессии и
-- ронял ВСЮ пачку, а телефон показывал «Сессия отклонена сервером». Итог:
-- после приёмки любого товара из справочника синхронизация переставала идти.
--
-- ЧТО ДЕЛАЕТ ЭТА МИГРАЦИЯ
--
-- В ветке складских операций (stock_receipt / write_off / stocktake):
--   1. если препарата нет на сервере вообще — создаёт локальную (org-owned)
--      запись medicines из данных, присланных устройством;
--   2. если препарат принадлежит ДРУГОЙ организации — отказ (граница тенанта,
--      42501, менять нельзя);
--   3. если препарат есть, но неактивен/удалён — бизнес-ошибка 22023
--      (`stock_medicine_unavailable`), чтобы Worker отклонил только эту
--      операцию, а не всю пачку.
--
-- Правка вносится точечной заменой блока в уже применённой функции: так
-- невозможно случайно потерять остальные ветки (продажа, смена, возврат,
-- medicine_upsert). Если ожидаемый блок не найден — миграция падает целиком
-- и ничего не меняет.
--
-- Повторный запуск безопасен: после первого применения шаблон уже заменён,
-- поэтому миграция просто ничего не делает.
-- =============================================================================

do $mig$
declare
    v_def text;
    v_old text := $old$    if not exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and (m.org_id is null or m.org_id = v_staff.org_id)
        and m.is_active and m.deleted_at is null
    ) then
      raise exception 'stock_medicine_access_denied' using errcode = '42501';
    end if;$old$;
    v_new text := $new$    -- Препарата может не быть на сервере: каталог публикуется
    -- отдельным workflow, а приёмка должна работать сразу после установки APK.
    -- Создаём локальную запись из данных, которые прислало устройство.
    if not exists (select 1 from public.medicines m where m.id = v_medicine_id) then
      insert into public.medicines (
        id, org_id, name_tg, name_ru, external_key, search_name,
        category_key, is_otc, dose_mg, unit, is_prescription,
        is_verified, is_active
      ) values (
        v_medicine_id,
        v_staff.org_id,
        coalesce(
          nullif(left(btrim(coalesce(v_payload ->> 'medicine_name', '')), 220), ''),
          'Товар ' || left(v_medicine_id::text, 8)
        ),
        nullif(left(btrim(coalesce(v_payload ->> 'name_ru', '')), 220), ''),
        coalesce(
          nullif(left(btrim(coalesce(v_payload ->> 'external_key', '')), 120), ''),
          'custom-' || v_medicine_id::text
        ),
        lower(coalesce(
          nullif(left(btrim(coalesce(v_payload ->> 'medicine_name', '')), 220), ''),
          'Товар ' || left(v_medicine_id::text, 8)
        )),
        coalesce(nullif(left(btrim(coalesce(v_payload ->> 'category_key', '')), 64), ''), 'other'),
        coalesce(nullif(v_payload ->> 'is_otc', '')::boolean, true),
        coalesce(nullif(v_payload ->> 'dose_mg', '')::numeric, 0),
        coalesce(nullif(left(btrim(coalesce(v_payload ->> 'unit', '')), 16), ''), 'дона'),
        not coalesce(nullif(v_payload ->> 'is_otc', '')::boolean, true),
        false,
        true
      );
    end if;

    -- Чужой препарат — это граница организации, а не «нет в справочнике».
    if exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and m.org_id is not null
        and m.org_id <> v_staff.org_id
    ) then
      raise exception 'stock_medicine_foreign_org' using errcode = '42501';
    end if;

    -- Бизнес-отказ: Worker отклонит только эту операцию (HTTP 422), а не пачку.
    if not exists (
      select 1 from public.medicines m
      where m.id = v_medicine_id
        and m.is_active and m.deleted_at is null
    ) then
      raise exception 'stock_medicine_unavailable' using errcode = '22023';
    end if;$new$;
begin
    v_def := pg_get_functiondef('public.apply_sync_operation_v1(jsonb)'::regprocedure);

    if position(v_old in v_def) = 0 then
        if position('stock_medicine_unavailable' in v_def) > 0 then
            raise notice '0029 уже применена: блок создания препарата на месте';
            return;
        end if;
        raise exception '0029: ожидаемый блок stock-операции не найден в apply_sync_operation_v1';
    end if;

    execute replace(v_def, v_old, v_new);
end
$mig$;
