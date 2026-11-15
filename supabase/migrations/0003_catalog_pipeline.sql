-- =============================================================================
--  Дорухона / Dorukhona — Миграция 0003
--  Автоматическое еженедельное обновление каталога лекарств
--  + двуязычные медицинские термины (_tg / _ru)
--
--  Схема работы:
--    1) GitHub Actions (cron, раз в неделю) запускает tools/catalog/pipeline.py
--    2) скрипт забирает данные из открытых источников (реестры/справочники)
--    3) нормализует в двуязычный канонический вид и заливает в medicines/analog_groups
--    4) собирает снапшот каталога (catalog.db.gz) + дельту от прошлой версии
--    5) кладёт файлы в Cloudflare R2 и регистрирует версию в catalog_versions
--    6) Android при первом входе качает снапшот, далее — только дельты
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Источники данных
-- -----------------------------------------------------------------------------
create table if not exists public.catalog_sources (
  id            uuid primary key default gen_random_uuid(),
  code          text not null unique,       -- 'tj_moh', 'who_atc', 'rxnorm', 'openfda'
  name          text not null,              -- 'Феҳристи давлатии дорувории ҶТ'
  url           text,
  license       text,                       -- правовой статус и условия использования
  kind          text not null default 'api' check (kind in ('api','csv','xlsx','manual','mirror')),
  -- приоритет при слиянии: меньшее число = выше приоритет
  priority      int not null default 100,
  is_active     boolean not null default true,
  last_run_at   timestamptz,
  last_status   text,
  notes         text,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);

comment on table public.catalog_sources is
  'Открытые источники каталога. priority определяет, чьи данные побеждают при слиянии.';

-- -----------------------------------------------------------------------------
-- 2. Версии каталога (то, что скачивает телефон)
-- -----------------------------------------------------------------------------
create table if not exists public.catalog_versions (
  id                uuid primary key default gen_random_uuid(),
  version           text not null unique,          -- '2026.46' (год.неделя)
  built_at          timestamptz not null default now(),
  medicines_count   int not null default 0,
  analog_groups_count int not null default 0,
  -- снапшот: полная база каталога, сжатая
  snapshot_key      text,                          -- R2-ключ 'catalog/v2026.46/catalog.db.gz'
  snapshot_bytes    bigint,
  checksum_sha256   text,
  -- дельта от предыдущей версии
  delta_from_version text,
  delta_key         text,                          -- 'catalog/v2026.46/delta-2026.45.jsonl.gz'
  delta_bytes       bigint,
  delta_checksum    text,
  is_published      boolean not null default false,
  notes             text,
  created_at        timestamptz not null default now()
);
create index if not exists idx_catalog_versions_published
  on public.catalog_versions(is_published, built_at desc);

-- -----------------------------------------------------------------------------
-- 3. Журнал запусков импорта (для отладки и «когда обновился каталог»)
-- -----------------------------------------------------------------------------
create table if not exists public.catalog_import_runs (
  id            uuid primary key default gen_random_uuid(),
  source_id     uuid references public.catalog_sources(id) on delete set null,
  version_id    uuid references public.catalog_versions(id) on delete set null,
  started_at    timestamptz not null default now(),
  finished_at   timestamptz,
  status        text not null default 'running'
                check (status in ('running','success','partial','failed')),
  items_seen    int not null default 0,
  items_new     int not null default 0,
  items_updated int not null default 0,
  items_skipped int not null default 0,
  items_failed  int not null default 0,
  error         text,
  log           jsonb
);
create index if not exists idx_import_runs_time on public.catalog_import_runs(started_at desc);

-- -----------------------------------------------------------------------------
-- 4. Двуязычный словарь медицинских терминов
--    Используется и скриптом импорта, и приложением (перевод форм выпуска,
--    единиц измерения, инструкций). Машинный перевод в аптеке недопустим —
--    только проверенные человеком термины.
-- -----------------------------------------------------------------------------
create table if not exists public.translation_terms (
  id            uuid primary key default gen_random_uuid(),
  domain        text not null default 'general',   -- 'dosage_form' | 'unit' | 'ingredient' | 'ui'
  term_ru       text,
  term_tg       text not null,
  term_en       text,
  is_verified   boolean not null default false,    -- проверено фармацевтом
  verified_by   uuid references public.staff_profiles(id) on delete set null,
  source        text,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp()
);
create unique index if not exists uq_translation_ru on public.translation_terms(domain, lower(term_ru))
  where term_ru is not null;
create index if not exists idx_translation_tg on public.translation_terms(domain, lower(term_tg));
create index if not exists idx_translation_sync on public.translation_terms(server_updated_at, id);

-- -----------------------------------------------------------------------------
-- 5. Поля реестра в medicines
-- -----------------------------------------------------------------------------
alter table public.medicines
  add column if not exists registry_number   text,        -- регистрационный номер в реестре
  add column if not exists registry_source_id uuid references public.catalog_sources(id) on delete set null,
  add column if not exists registry_country  char(2),     -- 'TJ', 'RU', ...
  add column if not exists is_verified       boolean not null default false,
  add column if not exists last_seen_in_registry_at timestamptz,
  -- стабильный ключ слияния из источников (registry_number + manufacturer + dosage)
  add column if not exists external_key      text;

-- именно CONSTRAINT (а не частичный индекс): его понимают и ON CONFLICT в SQL,
-- и PostgREST-параметр on_conflict=external_key при публикации из пайплайна
alter table public.medicines drop constraint if exists uq_med_external_key;
alter table public.medicines
  add constraint uq_med_external_key unique (external_key);
create index if not exists idx_med_registry_number
  on public.medicines(registry_number) where registry_number is not null;
-- какие позиции давно не встречались в реестре → кандидаты на снятие с продажи
create index if not exists idx_med_stale
  on public.medicines(last_seen_in_registry_at)
  where deleted_at is null and is_verified;

-- какая версия каталога загружена на устройстве (для дельт)
alter table public.devices
  add column if not exists catalog_version text,
  add column if not exists last_delta_at timestamptz;

-- -----------------------------------------------------------------------------
-- 6. Служебные данные источников: только чтение для приложения
-- -----------------------------------------------------------------------------
alter table public.catalog_sources     enable row level security;
alter table public.catalog_versions    enable row level security;
alter table public.catalog_import_runs enable row level security;
alter table public.translation_terms   enable row level security;

drop policy if exists catalog_sources_select on public.catalog_sources;
create policy catalog_sources_select on public.catalog_sources
  for select to authenticated using (is_active);

drop policy if exists catalog_versions_select on public.catalog_versions;
create policy catalog_versions_select on public.catalog_versions
  for select to authenticated using (is_published);

drop policy if exists translation_terms_select on public.translation_terms;
create policy translation_terms_select on public.translation_terms
  for select to authenticated using (true);

-- catalog_import_runs: политик нет → только service_role

grant select on public.catalog_sources, public.catalog_versions, public.translation_terms
  to authenticated;
revoke all on public.catalog_import_runs from authenticated, anon;

-- -----------------------------------------------------------------------------
-- 7. Манифест каталога: один вызов → «что качать телефону»
--    Приложение знает свою версию и получает ровно одну дельту (или снапшот).
-- -----------------------------------------------------------------------------
create or replace function public.fn_catalog_manifest()
returns jsonb
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  with latest as (
    select * from public.catalog_versions
    where is_published order by built_at desc limit 1
  ),
  prev as (
    select v.* from public.catalog_versions v, latest l
    where v.version = l.delta_from_version
  )
  select jsonb_build_object(
    'version',         (select version from latest),
    'built_at',        (select built_at from latest),
    'medicines_count', (select medicines_count from latest),
    'snapshot', jsonb_build_object(
      'key',      (select snapshot_key from latest),
      'bytes',    (select snapshot_bytes from latest),
      'sha256',   (select checksum_sha256 from latest)
    ),
    'delta', jsonb_build_object(
      'from_version', (select delta_from_version from latest),
      'key',          (select delta_key from latest),
      'bytes',        (select delta_bytes from latest),
      'sha256',       (select delta_checksum from latest)
    ),
    'previous_version', (select version from prev)
  )
$$;

grant execute on function public.fn_catalog_manifest() to authenticated, service_role;

-- -----------------------------------------------------------------------------
-- 8. Регламентные источники (заполняется при первом деплое)
-- -----------------------------------------------------------------------------
insert into public.catalog_sources (code, name, url, license, kind, priority, notes)
values
  ('tj_moh',  'Феҳристи давлатии дорувории Ҷумҳурии Тоҷикистон',
   'https://moh.tj', 'Официальный государственный реестр', 'manual', 10,
   'Основной источник. Загружается файлом (xlsx/csv) из Минздрава РТ; API отсутствует.'),
  ('who_atc', 'WHO ATC/DDD Index',
   'https://atcddd.fhi.no/atc_ddd_index/', 'Открытые данные ВОЗ (с указанием источника)', 'csv', 20,
   'Коды АТХ и группировка аналогов по фармакологическим группам.'),
  ('rxnorm',  'NLM RxNorm / RxNav',
   'https://lhncbc.nlm.nih.gov/RxNav/', 'Public Domain (US NLM)', 'api', 30,
   'МНН (действующее вещество), связи «вещество → препараты».'),
  ('openfda', 'openFDA Drug Label',
   'https://open.fda.gov/apis/drug/', 'Public Domain (US FDA)', 'api', 40,
   'Описания, показания, дозировки. Только как черновик для перевода — требует проверки фармацевтом.')
on conflict (code) do nothing;

-- -----------------------------------------------------------------------------
-- 9. Стартовый двуязычный словарь (расширяется через PR в репозиторий)
-- -----------------------------------------------------------------------------
insert into public.translation_terms (domain, term_ru, term_tg, is_verified, source) values
  ('dosage_form', 'таблетки',        'ҳабҳо',              true, 'manual'),
  ('dosage_form', 'капсулы',         'капсулаҳо',          true, 'manual'),
  ('dosage_form', 'сироп',           'шарбат',             true, 'manual'),
  ('dosage_form', 'капли',           'қатраҳо',            true, 'manual'),
  ('dosage_form', 'мазь',            'малҳам',             true, 'manual'),
  ('dosage_form', 'раствор',         'маҳлул',             true, 'manual'),
  ('dosage_form', 'порошок',         'хока',               true, 'manual'),
  ('dosage_form', 'суспензия',       'таълиқ',             true, 'manual'),
  ('dosage_form', 'свечи',           'шамъҳо',             true, 'manual'),
  ('dosage_form', 'спрей',           'пошишак',            true, 'manual'),
  ('unit',        'шт',              'дона',               true, 'manual'),
  ('unit',        'упаковка',        'баста',              true, 'manual'),
  ('unit',        'флакон',          'шиша',               true, 'manual'),
  ('unit',        'ампула',          'ампула',             true, 'manual'),
  ('unit',        'мг',              'мг',                 true, 'manual'),
  ('unit',        'мл',              'мл',                 true, 'manual'),
  ('ui',          'Касса',           'Хазина',             true, 'manual'),
  ('ui',          'Склад',           'Анбор',              true, 'manual'),
  ('ui',          'Товары',          'Доруҳо',             true, 'manual'),
  ('ui',          'Остаток',         'Боқимонда',          true, 'manual'),
  ('ui',          'Продажа',         'Фурӯш',              true, 'manual'),
  ('ui',          'Аналоги',         'Аналогҳо',           true, 'manual'),
  ('ui',          'Дефицит',         'Камӣ',               true, 'manual'),
  ('ui',          'Сотрудники',      'Кормандон',          true, 'manual'),
  ('ui',          'Отчёты',          'Ҳисоботҳо',          true, 'manual'),
  ('ui',          'Директор',        'Директор',           true, 'manual'),
  ('ui',          'Заведующий',      'Мудир',              true, 'manual'),
  ('ui',          'Фармацевт',       'Дорухонасоз',        true, 'manual'),
  ('ui',          'Смена',           'Баст',               true, 'manual'),
  ('ui',          'Срок годности',    'Мӯҳлати истифода',    true, 'manual')
on conflict do nothing;
