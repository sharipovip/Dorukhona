#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Дорухона / Dorukhona — конвейер каталога лекарств.

Что делает:
  1. Читает открытые источники (реестр МЗ РТ, WHO ATC, RxNorm, openFDA) —
     каждый источник отдаёт плоские записи в едином формате.
  2. Сливает их по приоритету (tj_moh > who_atc > rxnorm > openfda),
     дедуплицируя по стабильному external_key.
  3. Приводит к ДВУЯЗЫЧНОМУ виду: name_tg / name_ru (+ en), МНН на двух языках,
     форма выпуска на двух языках. Таджикский — обязательный.
  4. Собирает артефакты для телефона:
       catalog-<version>.jsonl.gz     — полный снапшот каталога
       delta-<from>-to-<to>.jsonl.gz  — только изменения (недельная дельта)
       analog_groups-<version>.jsonl.gz
       catalog-<version>.db.gz        — готовая SQLite (быстрый первый запуск)
       manifest.json                  — версия, размеры, sha256, счётчики
  5. Публикует: UPSERT в Supabase (PostgREST) + выгрузка артефактов в Cloudflare R2.

Только стандартная библиотека — запускается и в GitHub Actions, и в Cloudflare
Worker (через python-worker) без установки зависимостей.

Примеры:
  python pipeline.py build  --source-dir data/incoming --out build
  python pipeline.py delta  --out build --previous state/prev
  python pipeline.py verify --out build
  python pipeline.py publish --out build --supabase-url $URL --service-key $KEY --dry-run
"""

from __future__ import annotations

import argparse
import csv
import gzip
import hashlib
import io
import json
import os
import re
import sqlite3
import sys
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass, field, asdict
from datetime import datetime, timezone
from pathlib import Path

from categories import category_for, category_for_name, max_dose_mg
from typing import Any, Iterable

# ============================================================================
# Константы
# ============================================================================
NS = uuid.UUID("6d617274-6f6e-5f64-6f72-75786f6e6100")  # namespace для uuid5
SOURCE_PRIORITY = {"tj_moh": 10, "who_eml": 25, "who_atc": 20, "rxnorm": 30, "rxnorm_atc": 30, "curated": 30, "openfda": 40}
REQUIRED_LANGS = ("tg",)

# Keep all three catalog projections in lockstep:
# MedicineRecord -> JSONL/SQLite -> the public medicines UPSERT.  These fields
# are derived by finalize() and are not optional presentation-only metadata;
# the Android category/OTC screens and the publisher both consume them.
MEDICINE_EXPORT_COLUMNS = (
    "id", "external_key", "name_tg", "name_ru", "name_en", "search_name",
    "active_ingredient_tg", "active_ingredient_ru", "dosage", "dosage_form_tg",
    "dosage_form_ru", "description_tg", "description_ru", "manufacturer",
    "country", "barcode", "registry_number", "unit", "is_prescription",
    "is_verified", "category_key", "is_otc", "dose_mg",
)


# ============================================================================
# Утилиты
# ============================================================================
def norm(text: str | None) -> str:
    """Нормализация для поиска: нижний регистр, ё→е, схлопывание пробелов."""
    if not text:
        return ""
    s = text.lower()
    s = s.translate(str.maketrans({"ё": "е", "ӣ": "и", "ӯ": "у", "қ": "к", "ҳ": "х", "ҷ": "ч", "ғ": "г",
                                   "ы": "и", "ь": "", "ъ": ""}))
    # таджикское «тс»/«си» против русского «ц»: гентамитсин=гентамицин, паратсетамол=парацетамол
    s = s.replace("тс", "ц").replace("си", "ци")
    s = re.sub(r"[^\w\s\-\.]", " ", s, flags=re.UNICODE)
    return re.sub(r"\s+", " ", s).strip()


# --- Нормализация «грязных» полей реестра ---------------------------------
# В выгрузке Минздрава поле dosage часто содержит несколько форм выпуска,
# разделённых точкой с запятой, пустые куски (;;) и мусор вида «(ABC)».
# Пример реальной записи:
#   "Хока барои тайёр кардани маҳлул...; 100 мг; 167 мг; 250 мг ... Ҳабҳо; 25 мг; 50 мг"
# Такие строки попадали в приложение как есть — владелец видел «старые ;» в
# карточке препарата. Здесь приводим их к читаемому виду ещё на этапе сборки
# каталога; та же логика продублирована в приложении (core/DrugText.kt), чтобы
# починить уже установленные базы без переустановки.

_JUNK_SEGMENT = re.compile(r"^[\(\)\[\]\{\}\-–—\.,;:/\s]*$")
_PAREN_ONLY = re.compile(r"^\([A-Za-zА-Яа-я0-9\s\.]{1,8}\)$")


def _clean_segment(seg: str) -> str:
    s = (seg or "").strip()
    s = re.sub(r"^[\s;,\.\-–—]+", "", s)
    s = re.sub(r"[\s;,\.\-–—]+$", "", s)
    s = re.sub(r"\s+", " ", s)
    return s


def split_dosage(raw: str | None) -> list[str]:
    """Разбить поле на осмысленные куски, убрать пустые, мусор и дубли."""
    if not raw:
        return []
    parts = re.split(r"[;]+", raw)
    out: list[str] = []
    seen: set[str] = set()
    for part in parts:
        seg = _clean_segment(part)
        if not seg or _JUNK_SEGMENT.match(seg) or _PAREN_ONLY.match(seg):
            continue
        key = seg.lower()
        if key in seen:
            continue
        seen.add(key)
        out.append(seg)
    return out


def normalize_form(raw: str | None) -> str:
    """Основная лекарственная форма: первый валидный кусок без ';'."""
    parts = split_dosage(raw)
    return parts[0] if parts else ""


def normalize_dosage(raw: str | None, max_parts: int = 3) -> str:
    """Читаемая дозировка: до max_parts уникальных кусков через ' · '."""
    parts = split_dosage(raw)[:max_parts]
    return " · ".join(parts)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def make_id(key: str) -> str:
    """
    Стабильный id каталога: md5(prefix || key) в формате UUID.
    ТОЧНО такой же алгоритм в SQL: public.fn_catalog_id(prefix, key).
    Если разойдётся — medicine_id в остатках с сервера не совпадёт с id
    препарата в снапшоте, и на кассе не покажется название.
    """
    return str(uuid.UUID(hashlib.md5(key.encode("utf-8")).hexdigest()))


def year_week() -> str:
    now = datetime.now(timezone.utc)
    iso = now.isocalendar()
    return f"{iso.year}.{iso.week:02d}"


def read_csv_rows(path: Path) -> list[dict[str, str]]:
    with path.open("r", encoding="utf-8-sig", newline="") as fh:
        sample = fh.read(4096)
        fh.seek(0)
        dialect = csv.Sniffer().sniff(sample, delimiters=",;\t")
        reader = csv.DictReader(fh, dialect=dialect)
        return [{clean_header(k): (v or "").strip() for k, v in row.items() if k} for row in reader]


# Русские и таджикские заголовки, которые встречаются в реальных выгрузках
# Минздрава РТ, ГРЛС и аптечных Excel-файлов. Ключ — как называется колонка
# в файле, значение — как её ждёт пайплайн.
HEADER_ALIASES: dict[str, str] = {
    # --- название
    "наименование": "name_ru",
    "наименование_лс": "name_ru",
    "торговое_наименование": "name_ru",
    "название": "name_ru",
    "препарат": "name_ru",
    "номи_дорусоз": "name_tg",
    "номи_тоҷикӣ": "name_tg",
    "номи_точики": "name_tg",
    "name": "name_ru",
    # --- действующее вещество
    "мнн": "active_ingredient_ru",
    "мнн_рус": "active_ingredient_ru",
    "действующее_вещество": "active_ingredient_ru",
    "международное_непатентованное_наименование": "active_ingredient_ru",
    "активное_вещество": "active_ingredient_ru",
    "моддаи_фаъол": "active_ingredient_tg",
    # --- дозировка / форма
    "дозировка": "dosage",
    "доза": "dosage",
    "концентрация": "dosage",
    "форма_выпуска": "dosage_form_ru",
    "лекарственная_форма": "dosage_form_ru",
    "формаи_барориш": "dosage_form_tg",
    # --- производитель / страна
    "производитель": "manufacturer",
    "изготовитель": "manufacturer",
    "страна": "country",
    "страна_происхождения": "country",
    # --- идентификаторы
    "штрихкод": "barcode",
    "штрих_код": "barcode",
    "barcode_ean13": "barcode",
    "регистрационный_номер": "registry_number",
    "номер_регистрационного_удостоверения": "registry_number",
    "ру": "registry_number",
    "рu": "registry_number",
    "код_атх": "atc_code",
    "атх": "atc_code",
    "atc": "atc_code",
    # --- прочее
    "единица_измерения": "unit",
    "ед_изм": "unit",
    "единица": "unit",
    "рецептурный": "is_prescription",
    "по_рецепту": "is_prescription",
    "ө_рецепт": "is_prescription",
}


def clean_header(h: str) -> str:
    """
    Приводит заголовок колонки к имени поля пайплайна.

    Реальные выгрузки приходят с русскими и таджикскими заголовками:
    «Наименование», «МНН», «Штрихкод». Без перевода колонок пайплайн
    молча читает 0 строк — и каталог получается пустым без единой ошибки.
    """
    key = re.sub(r"\s+", "_", (h or "").strip().lower())
    key = key.replace("ё", "е").replace("ҳ", "х").replace("ӣ", "и").replace("ӯ", "у").replace("ҷ", "ч")
    key = re.sub(r"[^0-9a-zа-я_]", "", key)
    return HEADER_ALIASES.get(key, key)


def describe_headers(path: Path) -> list[str]:
    """Заголовки файла как они есть — нужны для понятной ошибки."""
    try:
        with path.open("r", encoding="utf-8-sig", newline="") as fh:
            sample = fh.read(4096)
            fh.seek(0)
            dialect = csv.Sniffer().sniff(sample, delimiters=",;\t")
            return [clean_header(h) for h in (csv.DictReader(fh, dialect=dialect).fieldnames or [])]
    except Exception:
        return []


# ============================================================================
# Модель записи
# ============================================================================
@dataclass
class MedicineRecord:
    id: str = ""
    external_key: str = ""
    source: str = ""
    priority: int = 100

    name_tg: str = ""
    name_ru: str = ""
    name_en: str = ""
    active_ingredient_tg: str = ""
    active_ingredient_ru: str = ""
    dosage: str = ""
    dosage_form_tg: str = ""
    dosage_form_ru: str = ""
    description_tg: str = ""
    description_ru: str = ""
    manufacturer: str = ""
    country: str = ""
    barcode: str = ""
    registry_number: str = ""
    analog_group_key: str = ""      # atc:xxx | ing:yyy
    unit: str = "шт"
    is_prescription: bool = False
    is_verified: bool = False
    search_name: str = ""
    # Покупатель без рецепта ищет «от головы», а не МНН: простая категория
    # (см. tools/catalog/categories.py) и признак «продаётся без рецепта».
    category_key: str = ""
    is_otc: bool = False
    # Наибольшая доза в мг — для сортировки «сначала самое сильное».
    dose_mg: float = 0.0

    def finalize(self) -> "MedicineRecord":
        if not self.external_key:
            base = self.registry_number or self.barcode or f"{self.name_tg}|{self.dosage}|{self.manufacturer}"
            self.external_key = hashlib.sha1(base.strip().lower().encode("utf-8")).hexdigest()[:20]
        self.id = make_id("med:" + self.external_key)
        # категория и доза считаются ВСЕГДА, а не только у источника,
        # который их прислал: иначе после слияния поле останется пустым
        atc = ""
        if self.analog_group_key.startswith("atc:"):
            atc = self.analog_group_key[4:]
        if not self.category_key:
            # 1) по коду АТХ (точнее), 2) по действующему веществу — у 94 %
            # строк реестра кода АТХ нет, но название есть всегда
            self.category_key = category_for(atc)
            if self.category_key == "other":
                self.category_key = category_for_name(
                    self.name_tg, self.name_ru, self.name_en,
                    self.active_ingredient_tg, self.active_ingredient_ru,
                )
        self.is_otc = not self.is_prescription
        if not self.dose_mg:
            self.dose_mg = max_dose_mg(self.dosage)
        # НАЗВАНИЯ ПРЕПАРАТОВ НЕ ПЕРЕВОДЯТСЯ (требование владельца аптеки):
        # на упаковке написано «Парацетамол», «Таблетки» — так и должно быть
        # в программе. Таджикский — язык интерфейса, а не язык МНН.
        if self.name_ru:
            self.name_tg = self.name_ru
        if self.dosage_form_ru:
            self.dosage_form_tg = self.dosage_form_ru
        self.search_name = norm(" ".join(filter(None, [
            self.name_tg, self.name_ru, self.name_en,
            self.active_ingredient_tg, self.active_ingredient_ru,
            self.dosage, self.dosage_form_tg, self.dosage_form_ru, self.manufacturer,
        ])))
        return self

    def to_row(self) -> dict[str, Any]:
        return asdict(self)


@dataclass
class AnalogGroup:
    id: str = ""
    key: str = ""
    name_tg: str = ""
    name_ru: str = ""
    name_en: str = ""
    atc_code: str = ""
    description_tg: str = ""
    description_ru: str = ""

    def finalize(self) -> "AnalogGroup":
        self.id = make_id("group:" + self.key)
        return self


# ============================================================================
# Адаптеры источников
# ============================================================================
def load_tj_moh(path: Path) -> list[MedicineRecord]:
    """
    Реестр Минздрава РТ. API у ведомства нет, поэтому источник — выгрузка
    XLSX→CSV, которую раз в неделю кладут в data/incoming/tj_moh.csv
    (или которую скачивает отдельный шаг workflow).
    Ожидаемые колонки (любой регистр, ru/tg допустимы):
      name_tg, name_ru, active_ingredient_tg, active_ingredient_ru, dosage,
      dosage_form_ru, dosage_form_tg, manufacturer, country, barcode,
      registry_number, atc_code, analog_group_tg, analog_group_ru, is_prescription
    """
    rows = read_csv_rows(path)
    out: list[MedicineRecord] = []
    for r in rows:
        if not (r.get("name_tg") or r.get("name_ru")):
            continue
        atc = (r.get("atc_code") or "").strip().upper()
        ing = norm(r.get("active_ingredient_ru") or r.get("active_ingredient_tg") or "")
        group_key = f"atc:{atc}" if atc else (f"ing:{ing}" if ing else "")
        rec = MedicineRecord(
            source="tj_moh",
            priority=SOURCE_PRIORITY["tj_moh"],
            name_tg=r.get("name_tg", "") or r.get("name_ru", ""),
            name_ru=r.get("name_ru", ""),
            name_en=r.get("name_en", ""),
            active_ingredient_tg=r.get("active_ingredient_tg", ""),
            active_ingredient_ru=r.get("active_ingredient_ru", ""),
            dosage=normalize_dosage(r.get("dosage", "")),
            dosage_form_tg=normalize_form(r.get("dosage_form_tg", "")),
            dosage_form_ru=normalize_form(r.get("dosage_form_ru", "")),
            manufacturer=r.get("manufacturer", ""),
            country=(r.get("country", "") or "")[:2].upper(),
            barcode=r.get("barcode", ""),
            registry_number=r.get("registry_number", ""),
            analog_group_key=group_key,
            unit=r.get("unit", "") or "шт",
            is_prescription=(r.get("is_prescription", "").lower() in ("1", "true", "да", "ҳа", "yes")),
            is_verified=True,
        )
        out.append(rec.finalize())
    return out


def load_who_eml(path: Path) -> list[MedicineRecord]:
    """
    Дополнение из «WHO Model List of Essential Medicines» (докладывает то,
    чего нет в национальном перечне РТ).

    Файл готовит tools/catalog/who_eml_import.py из официального eEML
    (list.essentialmeds.org). Здесь только чтение уже подготовленного CSV —
    конвейер сборки остаётся офлайновым и воспроизводимым.

    Особенность: таджикские названия в этом источнике — транслитерация
    русского названия, поэтому is_verified=False: такие строки попадают
    в отчёт «на проверку провизору» и не считаются проверенными.
    """
    rows = read_csv_rows(path)
    out: list[MedicineRecord] = []
    for r in rows:
        if not (r.get("name_tg") or r.get("name_ru")):
            continue
        atc = (r.get("atc_code") or "").strip().upper()
        ing = norm(r.get("active_ingredient_ru") or r.get("active_ingredient_tg") or "")
        group_key = f"atc:{atc}" if atc else (f"ing:{ing}" if ing else "")
        rec = MedicineRecord(
            source="who_eml",
            priority=SOURCE_PRIORITY["who_eml"],
            name_tg=r.get("name_tg", "") or r.get("name_ru", ""),
            name_ru=r.get("name_ru", ""),
            name_en=r.get("name_en", ""),
            active_ingredient_tg=r.get("active_ingredient_tg", ""),
            active_ingredient_ru=r.get("active_ingredient_ru", ""),
            dosage=normalize_dosage(r.get("dosage", "")),
            dosage_form_tg=normalize_form(r.get("dosage_form_tg", "")),
            dosage_form_ru=normalize_form(r.get("dosage_form_ru", "")),
            manufacturer=r.get("manufacturer", ""),
            country=(r.get("country", "") or "")[:2].upper(),
            barcode=r.get("barcode", ""),
            registry_number=r.get("registry_number", ""),
            analog_group_key=group_key,
            unit=r.get("unit", "") or "шт",
            is_prescription=(r.get("is_prescription", "").lower() in ("1", "true", "да", "ҳа", "yes")),
            is_verified=False,   # названия ждут проверки провизором
        )
        out.append(rec.finalize())
    return out


def load_curated(path: Path) -> list[MedicineRecord]:
    """
    Дополнение «частые препараты аптек ТЧ» (data/incoming/curated_common.csv).

    Зачем: в национальном перечне и в WHO eEML нет части ходовых препаратов
    (диклофенак, метамизол, индапамид и т. п.), поэтому кассир не мог их
    пробить. Список собран вручную, формы и дозировки — стандартные.

    is_verified=False: строки попадают в отчёт «на проверку провизору».
    """
    rows = read_csv_rows(path)
    out: list[MedicineRecord] = []
    for r in rows:
        if not (r.get("name_tg") or r.get("name_ru")):
            continue
        atc = (r.get("atc_code") or "").strip().upper()
        ing = norm(r.get("active_ingredient_ru") or r.get("active_ingredient_tg") or "")
        group_key = f"atc:{atc}" if atc else (f"ing:{ing}" if ing else "")
        rec = MedicineRecord(
            source="curated",
            priority=SOURCE_PRIORITY["curated"],
            name_tg=r.get("name_tg", "") or r.get("name_ru", ""),
            name_ru=r.get("name_ru", ""),
            name_en=r.get("name_en", ""),
            active_ingredient_tg=r.get("active_ingredient_tg", ""),
            active_ingredient_ru=r.get("active_ingredient_ru", ""),
            dosage=normalize_dosage(r.get("dosage", "")),
            dosage_form_tg=normalize_form(r.get("dosage_form_tg", "")),
            dosage_form_ru=normalize_form(r.get("dosage_form_ru", "")),
            manufacturer=r.get("manufacturer", ""),
            country=(r.get("country", "") or "")[:2].upper(),
            barcode=r.get("barcode", ""),
            registry_number=r.get("registry_number", ""),
            analog_group_key=group_key,
            unit=r.get("unit", "") or "шт",
            is_prescription=(r.get("is_prescription", "").lower() in ("1", "true", "да", "ҳа", "yes")),
            is_verified=False,
        )
        out.append(rec.finalize())
    return out

def load_rxnorm_atc(path: Path) -> list[MedicineRecord]:
    """RxNorm IN + русская метка Wikidata/ATC: справочные МНН без упаковок.

    Форму и дозу не выдумываем. Такие строки только рецептурные по умолчанию,
    непроверенные и требуют сверки провизором с регистрацией/упаковкой в РТ.
    """
    out: list[MedicineRecord] = []
    for r in read_csv_rows(path):
        name_ru = (r.get("name_ru") or "").strip()
        atc = (r.get("atc_code") or "").strip().upper()
        if not name_ru or not re.fullmatch(r"[ABCDGHJLMNPRSV][0-9]{2}[A-Z]{2}[0-9]{2}", atc):
            continue
        rec = MedicineRecord(
            source="rxnorm_atc",
            priority=SOURCE_PRIORITY["rxnorm_atc"],
            name_tg=name_ru,
            name_ru=name_ru,
            name_en=(r.get("name_en") or "").strip(),
            active_ingredient_tg=name_ru,
            active_ingredient_ru=name_ru,
            description_ru="Справочная запись МНН по RxNorm/АТХ. Не подтверждает регистрацию или наличие в Таджикистане; форму и дозировку сверьте с упаковкой.",
            description_tg="Маълумоти МНН аз RxNorm/АТХ. Бақайдгирӣ ё мавҷудият дар Тоҷикистонро тасдиқ намекунад; шакл ва миқдорро бо бастабандӣ санҷед.",
            analog_group_key=f"atc:{atc}",
            unit="шт",
            is_prescription=True,
            is_verified=False,
        )
        out.append(rec.finalize())
    return out


def load_who_atc(path: Path) -> tuple[list[AnalogGroup], dict[str, dict[str, str]]]:
    """WHO ATC/DDD index: коды АТХ → фармакологические группы (МНН)."""
    rows = read_csv_rows(path)
    groups: list[AnalogGroup] = []
    by_atc: dict[str, dict[str, str]] = {}
    for r in rows:
        atc = (r.get("atc_code") or "").strip().upper()
        if not atc:
            continue
        g = AnalogGroup(
            key=f"atc:{atc}",
            name_en=r.get("name_en", ""),
            name_ru=r.get("name_ru", ""),
            name_tg=r.get("name_tg", "") or r.get("name_ru", "") or r.get("name_en", ""),
            atc_code=atc,
        ).finalize()
        groups.append(g)
        by_atc[atc] = {"name_tg": g.name_tg, "name_ru": g.name_ru}
    return groups, by_atc


def load_rxnorm(limit: int = 0, offline: bool = True) -> list[MedicineRecord]:
    """
    NLM RxNorm (public domain). Сетевой вызов — только если offline=False.
    Используется как дополнение: МНН и связи «вещество → препараты».
    """
    if offline:
        return []
    url = ("https://rxnav.nlm.nih.gov/REST/drugs.json"
           "?name=paracetamol")  # пример; в проде — обход по списку МНН
    try:
        with urllib.request.urlopen(url, timeout=30) as resp:  # noqa: S310
            payload = json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
        print(f"[warn] rxnorm недоступен: {exc}", file=sys.stderr)
        return []
    out: list[MedicineRecord] = []
    for grp in payload.get("drugGroup", {}).get("conceptGroup", []) or []:
        for c in grp.get("conceptProperties", []) or []:
            name = c.get("name", "")
            if not name:
                continue
            rec = MedicineRecord(
                source="rxnorm",
                priority=SOURCE_PRIORITY["rxnorm"],
                name_tg=name,          # будет перезаписано проверенным tg-названием
                name_en=name,
                analog_group_key="ing:" + norm(name),
            )
            out.append(rec.finalize())
            if limit and len(out) >= limit:
                return out
    return out


# ============================================================================
# Слияние и локализация
# ============================================================================
def merge_records(records: Iterable[MedicineRecord]) -> dict[str, MedicineRecord]:
    """
    Слияние по external_key с приоритетом источника.
    Правило: таджикские названия НЕ перезаписываются машинным переводом;
    пустые tg-поля заполняются из проверенного словаря, иначе — из ru (fallback
    с флагом is_verified=false, чтобы такие позиции попали в отчёт на проверку).
    """
    merged: dict[str, MedicineRecord] = {}
    for rec in sorted(records, key=lambda r: r.priority):
        cur = merged.get(rec.external_key)
        if cur is None:
            merged[rec.external_key] = rec
            continue
        for f_name, value in rec.to_row().items():
            if f_name in ("id", "external_key", "source", "priority"):
                continue
            if not getattr(cur, f_name) and value:
                setattr(cur, f_name, value)
        cur.priority = min(cur.priority, rec.priority)
    return merged


def apply_dictionary(records: dict[str, MedicineRecord], terms: list[dict[str, str]]) -> tuple[int, int]:
    """Заполняет tg-варианты форм выпуска и единиц из проверенного словаря."""
    ru_to_tg = {(t["domain"], norm(t.get("term_ru", ""))): t["term_tg"]
                for t in terms if t.get("term_ru")}
    filled = 0
    unverified = 0
    for rec in records.values():
        if not rec.dosage_form_tg and rec.dosage_form_ru:
            tg = ru_to_tg.get(("dosage_form", norm(rec.dosage_form_ru)))
            if tg:
                rec.dosage_form_tg = tg
                filled += 1
        if not rec.active_ingredient_tg and rec.active_ingredient_ru:
            tg = ru_to_tg.get(("ingredient", norm(rec.active_ingredient_ru)))
            if tg:
                rec.active_ingredient_tg = tg
                filled += 1
        if not rec.active_ingredient_tg:
            # нет проверенного перевода: берём ru как временный и помечаем
            rec.active_ingredient_tg = rec.active_ingredient_ru
            rec.is_verified = False
            unverified += 1
    return filled, unverified


def collect_groups(records: dict[str, MedicineRecord], who_groups: list[AnalogGroup]) -> list[AnalogGroup]:
    groups: dict[str, AnalogGroup] = {g.key: g for g in who_groups}
    for rec in records.values():
        key = rec.analog_group_key
        if not key:
            continue
        if key not in groups:
            name = rec.active_ingredient_tg or rec.active_ingredient_ru or rec.name_tg
            groups[key] = AnalogGroup(
                key=key,
                name_tg=name,
                name_ru=rec.active_ingredient_ru,
                name_en=rec.name_en,
                atc_code=key[4:] if key.startswith("atc:") else "",
            ).finalize()
    return list(groups.values())


# ============================================================================
# Артефакты
# ============================================================================
def write_jsonl_gz(path: Path, rows: Iterable[dict[str, Any]]) -> tuple[int, int]:
    raw = io.BytesIO()
    count = 0
    with gzip.GzipFile(fileobj=raw, mode="wb", mtime=0) as gz:
        for row in rows:
            gz.write(json.dumps(row, ensure_ascii=False, sort_keys=True).encode("utf-8") + b"\n")
            count += 1
    data = raw.getvalue()
    path.write_bytes(data)
    return count, len(data)


def read_jsonl_gz(path: Path) -> list[dict[str, Any]]:
    if not path.exists():
        return []
    with gzip.open(path, "rt", encoding="utf-8") as fh:
        return [json.loads(line) for line in fh if line.strip()]


def build_sqlite(path: Path, medicines: list[dict[str, Any]], groups: list[dict[str, Any]],
                 terms: list[dict[str, Any]], version: str) -> None:
    """
    Готовая SQLite для быстрого первого запуска приложения
    (кладётся в assets или скачивается при первом входе).
    Схема повторяет Room-таблицы каталога — читается напрямую.
    """
    if path.exists():
        path.unlink()
    con = sqlite3.connect(path)
    try:
        con.executescript("""
        PRAGMA journal_mode=OFF;
        CREATE TABLE catalog_meta (key TEXT PRIMARY KEY, value TEXT);
        CREATE TABLE analog_groups (
            id TEXT PRIMARY KEY, name_tg TEXT NOT NULL, name_ru TEXT,
            name_en TEXT, atc_code TEXT
        );
        CREATE TABLE medicines (
            id TEXT PRIMARY KEY, external_key TEXT UNIQUE, name_tg TEXT NOT NULL,
            name_ru TEXT, name_en TEXT, search_name TEXT, active_ingredient_tg TEXT,
            active_ingredient_ru TEXT, dosage TEXT, dosage_form_tg TEXT, dosage_form_ru TEXT,
            description_tg TEXT, description_ru TEXT, manufacturer TEXT, country TEXT,
            barcode TEXT, registry_number TEXT, analog_group_id TEXT, unit TEXT,
            is_prescription INTEGER DEFAULT 0, is_verified INTEGER DEFAULT 0,
            category_key TEXT NOT NULL DEFAULT 'other',
            is_otc INTEGER NOT NULL DEFAULT 0,
            dose_mg REAL NOT NULL DEFAULT 0,
            image_url TEXT
        );
        CREATE TABLE translation_terms (
            id TEXT PRIMARY KEY, domain TEXT, term_ru TEXT, term_tg TEXT
        );
        CREATE INDEX idx_med_search ON medicines(search_name);
        CREATE INDEX idx_med_barcode ON medicines(barcode);
        CREATE INDEX idx_med_analog ON medicines(analog_group_id);
        """)
        con.executemany(
            "INSERT INTO catalog_meta(key, value) VALUES(?,?)",
            [("version", version), ("built_at", datetime.now(timezone.utc).isoformat())],
        )
        con.executemany(
            "INSERT INTO analog_groups(id,name_tg,name_ru,name_en,atc_code) VALUES(?,?,?,?,?)",
            [(g["id"], g["name_tg"], g["name_ru"], g["name_en"], g["atc_code"]) for g in groups],
        )
        group_key_to_id = {g["key"]: g["id"] for g in groups}
        con.executemany(
            """INSERT INTO medicines(id,external_key,name_tg,name_ru,name_en,search_name,
                active_ingredient_tg,active_ingredient_ru,dosage,dosage_form_tg,dosage_form_ru,
                description_tg,description_ru,manufacturer,country,barcode,registry_number,
                analog_group_id,unit,is_prescription,is_verified,category_key,is_otc,dose_mg,image_url)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            [(m["id"], m["external_key"], m["name_tg"], m["name_ru"], m["name_en"], m["search_name"],
              m["active_ingredient_tg"], m["active_ingredient_ru"], m["dosage"], m["dosage_form_tg"],
              m["dosage_form_ru"], m["description_tg"], m["description_ru"], m["manufacturer"],
              m["country"], m["barcode"], m["registry_number"],
              group_key_to_id.get(m["analog_group_key"]), m["unit"],
              int(m["is_prescription"]), int(m["is_verified"]), m["category_key"],
              int(m["is_otc"]), m["dose_mg"], None) for m in medicines],
        )
        con.executemany(
            "INSERT INTO translation_terms(id,domain,term_ru,term_tg) VALUES(?,?,?,?)",
            [(t["id"], t["domain"], t.get("term_ru"), t["term_tg"]) for t in terms],
        )
        con.commit()
    finally:
        con.close()


def gzip_file(src: Path, dst: Path) -> int:
    data = src.read_bytes()
    out = gzip.compress(data, compresslevel=9, mtime=0)
    dst.write_bytes(out)
    return len(out)


# ============================================================================
# Команды
# ============================================================================
def cmd_build(args: argparse.Namespace) -> int:
    src_dir = Path(args.source_dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    version = args.version or year_week()

    records: list[MedicineRecord] = []
    who_groups: list[AnalogGroup] = []

    tj = src_dir / "tj_moh.csv"
    if tj.exists():
        got = load_tj_moh(tj)
        print(f"[tj_moh]   загружено записей: {len(got)}")
        if not got:
            # Файл есть, но из него не прочиталось ни строки.
            # Раньше это проходило молча и получался пустой каталог.
            headers = describe_headers(tj)
            print(
                "[FAIL] файл реестра есть, но ни одна строка не подошла.\n"
                f"       прочитанные колонки: {', '.join(headers) or '(не удалось прочитать)'}\n"
                "       нужны колонки хотя бы с названием: name_tg / name_ru,\n"
                "       или русские: Наименование, Препарат, Торговое наименование.",
                file=sys.stderr,
            )
            return 3
        records += got
    else:
        print(f"[warn] нет файла реестра: {tj}", file=sys.stderr)

    eml = src_dir / "who_eml.csv"
    if eml.exists():
        got = load_who_eml(eml)
        print(f"[who_eml]  загружено записей: {len(got)}")
        records += got
    else:
        print("[warn] нет файла дополнения WHO eEML (who_eml.csv) — каталог будет "
              "только из национального перечня", file=sys.stderr)

    cur = src_dir / "curated_common.csv"
    if cur.exists():
        got = load_curated(cur)
        print(f"[curated]  загружено записей: {len(got)}")
        records += got

    rxnorm_atc = src_dir / "rxnorm_atc.csv"
    if rxnorm_atc.exists():
        got = load_rxnorm_atc(rxnorm_atc)
        print(f"[rxnorm/АТХ] справочных МНН: {len(got)}")
        records += got

    atc = src_dir / "who_atc.csv"
    if atc.exists():
        who_groups, _ = load_who_atc(atc)
        print(f"[who_atc]  групп АТХ: {len(who_groups)}")

    if not args.offline:
        got = load_rxnorm(limit=args.rxnorm_limit, offline=False)
        print(f"[rxnorm]   загружено записей: {len(got)}")
        records += got

    # словарь терминов: из репозитория + при необходимости локальный CSV
    terms: list[dict[str, str]] = []
    terms_csv = src_dir / "translation_terms.csv"
    if terms_csv.exists():
        for i, r in enumerate(read_csv_rows(terms_csv), start=1):
            terms.append({
                "id": str(uuid.uuid5(NS, f"term:{r.get('domain')}:{r.get('term_tg')}:{i}")),
                "domain": r.get("domain", "general"),
                "term_ru": r.get("term_ru", ""),
                "term_tg": r.get("term_tg", ""),
            })
        print(f"[словарь]  терминов: {len(terms)}")

    if not records:
        print(
            "[FAIL] не загружено ни одного препарата — собирать нечего.\n"
            "       Положите файл реестра в tools/catalog/data/incoming/tj_moh.csv",
            file=sys.stderr,
        )
        return 3

    merged = merge_records(records)
    filled, unverified = apply_dictionary(merged, terms)
    groups = collect_groups(merged, who_groups)

    medicines = [r.to_row() for r in merged.values()]
    # готовый id группы аналогов — приложение не должно вычислять хеши
    for m in medicines:
        key = m.get("analog_group_key") or ""
        m["analog_group_id"] = make_id("group:" + key) if key else None
    medicines.sort(key=lambda m: m["name_tg"])
    group_rows = [asdict(g) for g in groups]
    group_rows.sort(key=lambda g: g["name_tg"])

    # --- артефакты ---
    med_path = out_dir / f"catalog-{version}.jsonl.gz"
    grp_path = out_dir / f"analog_groups-{version}.jsonl.gz"
    trm_path = out_dir / f"translation_terms-{version}.jsonl.gz"
    med_count, med_bytes = write_jsonl_gz(med_path, medicines)
    grp_count, grp_bytes = write_jsonl_gz(grp_path, group_rows)

    db_tmp = out_dir / f"catalog-{version}.db"
    build_sqlite(db_tmp, medicines, group_rows, terms, version)
    db_gz = out_dir / f"catalog-{version}.db.gz"
    db_bytes = gzip_file(db_tmp, db_gz)
    db_tmp.unlink()

    manifest = {
        "version": version,
        "built_at": datetime.now(timezone.utc).isoformat(),
        "medicines_count": med_count,
        "analog_groups_count": grp_count,
        "translation_terms_count": len(terms),
        "verified_count": sum(1 for m in medicines if m["is_verified"]),
        "unverified_count": sum(1 for m in medicines if not m["is_verified"]),
        "missing_tajik_translation_count": unverified,
        "dictionary_filled": filled,
        "files": {
            "catalog": {"name": med_path.name, "bytes": med_bytes, "sha256": sha256_file(med_path)},
            "analog_groups": {"name": grp_path.name, "bytes": grp_bytes, "sha256": sha256_file(grp_path)},
            "sqlite": {"name": db_gz.name, "bytes": db_bytes, "sha256": sha256_file(db_gz)},
        },
    }
    if terms:
        trm_count, trm_bytes = write_jsonl_gz(trm_path, terms)
        manifest["translation_terms_count"] = trm_count
        manifest["files"]["translation_terms"] = {
            "name": trm_path.name, "bytes": trm_bytes, "sha256": sha256_file(trm_path)}

    (out_dir / f"manifest-{version}.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    (out_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    print(f"[build] версия {version}: препаратов {med_count}, групп {grp_count}")
    total_unverified = sum(1 for m in medicines if not m["is_verified"])
    print(f"[build] записей требуют проверки провизором: {total_unverified}; без перевода на таджикский: {unverified}")
    print(f"[build] снапшот: {med_path.name} ({med_bytes} Б), SQLite: {db_gz.name} ({db_bytes} Б)")
    return 0


def cmd_delta(args: argparse.Namespace) -> int:
    out_dir = Path(args.out)
    prev_dir = Path(args.previous)
    manifest = json.loads((out_dir / "manifest.json").read_text(encoding="utf-8"))
    version = manifest["version"]
    prev_manifest_path = prev_dir / "manifest.json"

    new_rows = {r["id"]: r for r in read_jsonl_gz(out_dir / manifest["files"]["catalog"]["name"])}
    prev_rows: dict[str, dict[str, Any]] = {}
    from_version = ""
    if prev_manifest_path.exists():
        pm = json.loads(prev_manifest_path.read_text(encoding="utf-8"))
        from_version = pm["version"]
        prev_rows = {r["id"]: r for r in read_jsonl_gz(prev_dir / pm["files"]["catalog"]["name"])}

    ops: list[dict[str, Any]] = []
    for rid, row in new_rows.items():
        old = prev_rows.get(rid)
        if old is None:
            ops.append({"op": "upsert", "reason": "new", "id": rid, "data": row})
        elif old != row:
            ops.append({"op": "upsert", "reason": "changed", "id": rid, "data": row})
    for rid, row in prev_rows.items():
        if rid not in new_rows:
            ops.append({"op": "delete", "reason": "removed", "id": rid, "data": {"id": rid}})

    delta_name = f"delta-{from_version or 'none'}-to-{version}.jsonl.gz"
    delta_path = out_dir / delta_name
    count, size = write_jsonl_gz(delta_path, ops)

    delta_sha = sha256_file(delta_path)
    manifest["delta"] = {
        "from_version": from_version,
        "name": delta_name,
        "bytes": size,
        "sha256": delta_sha,
        "ops": count,
        "new": sum(1 for o in ops if o.get("reason") == "new"),
        "changed": sum(1 for o in ops if o.get("reason") == "changed"),
        "deleted": sum(1 for o in ops if o.get("reason") == "removed"),
    }
    # Файл дельты обязан попасть в files: publish выгружает в Storage именно
    # files, а verify проверяет их sha256. Раньше дельта писалась на диск, но
    # не загружалась, а delta_key в catalog_versions при этом указывал на
    # несуществующий объект — приложение получало 404 на недельную дельту.
    manifest["files"]["delta"] = {
        "name": delta_name,
        "bytes": size,
        "sha256": delta_sha,
    }
    manifest["delta_from_version"] = from_version
    (out_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[delta] {from_version or 'нет'} → {version}: {count} операций ({size} Б)")
    return 0


def cmd_verify(args: argparse.Namespace) -> int:
    """Проверка целостности артефактов перед публикацией."""
    out_dir = Path(args.out)
    manifest = json.loads((out_dir / "manifest.json").read_text(encoding="utf-8"))
    ok = True
    for key, meta in manifest["files"].items():
        path = out_dir / meta["name"]
        if not path.exists():
            print(f"[FAIL] нет файла {meta['name']}", file=sys.stderr)
            ok = False
            continue
        actual = sha256_file(path)
        if actual != meta["sha256"]:
            print(f"[FAIL] {meta['name']}: sha256 не совпал", file=sys.stderr)
            ok = False
        else:
            print(f"[ok]   {meta['name']} ({meta['bytes']} Б)")
    # контракт двуязычности: у каждого препарата есть tg-название
    rows = read_jsonl_gz(out_dir / manifest["files"]["catalog"]["name"])
    bad = [r["id"] for r in rows if not r.get("name_tg")]
    if bad:
        print(f"[FAIL] {len(bad)} записей без name_tg — таджикское название обязательно", file=sys.stderr)
        ok = False

    # JSONL, generated SQLite and REST publish must expose the same derived
    # fields.  Catch a dropped column before an artifact reaches a device or
    # PostgREST (where the failure would otherwise be much less descriptive).
    missing_derived = [
        r.get("id", "<unknown>") for r in rows
        if any(field not in r for field in ("category_key", "is_otc", "dose_mg"))
    ]
    invalid_derived = [
        r.get("id", "<unknown>") for r in rows
        if not isinstance(r.get("category_key"), str)
        or not r.get("category_key")
        or not isinstance(r.get("is_otc"), bool)
        or not isinstance(r.get("dose_mg"), (int, float))
        or r.get("dose_mg") < 0
    ]
    if missing_derived:
        print(f"[FAIL] {len(missing_derived)} записей без category_key/is_otc/dose_mg", file=sys.stderr)
        ok = False
    if invalid_derived:
        print(f"[FAIL] {len(invalid_derived)} записей с некорректными derived catalog fields", file=sys.stderr)
        ok = False
    if manifest.get("medicines_count", 0) == 0:
        print("[FAIL] каталог пуст", file=sys.stderr)
        ok = False
    print("=== VERIFY OK ===" if ok else "=== VERIFY FAILED ===")
    return 0 if ok else 1


def normalize_supabase_url(url: str | None) -> str | None:
    """
    Приводит адрес проекта к виду https://project.supabase.co.

    Из панели Supabase часто копируют адрес вместе с /rest/v1/ — если оставить
    хвост, запросы уйдут на /rest/v1/rest/v1/... и вернут 404.
    """
    if not url:
        return url
    clean = url.strip().rstrip("/")
    for tail in ("/rest/v1", "/rest", "/storage/v1"):
        if clean.endswith(tail):
            clean = clean[: -len(tail)].rstrip("/")
    return clean


def service_headers(service_key: str, extra: dict[str, str] | None = None) -> dict[str, str]:
    """
    Заголовки для Supabase.

    Новые секретные ключи sb_secret_... НЕ являются JWT: их принимают только
    в заголовке `apikey`. Если отправить такой ключ ещё и как
    `Authorization: Bearer`, Supabase вернёт 401 "Invalid JWT".
    Старый service_role (начинается с eyJ) работает наоборот — ему нужны оба.
    """
    headers = {"apikey": service_key}
    if not service_key.startswith("sb_"):
        headers["Authorization"] = f"Bearer {service_key}"
    if extra:
        headers.update(extra)
    return headers


def postgrest_upsert(base_url: str, table: str, rows: list[dict[str, Any]],
                     service_key: str, conflict: str) -> None:
    if not rows:
        return
    url = f"{base_url.rstrip('/')}/rest/v1/{table}?on_conflict={conflict}"
    body = json.dumps(rows, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=body, method="POST", headers=service_headers(
        service_key,
        {
            "Content-Type": "application/json",
            "Prefer": "resolution=merge-duplicates,return=minimal",
        },
    ))
    with urllib.request.urlopen(req, timeout=120) as resp:  # noqa: S310
        print(f"[publish] {table}: {resp.status} ({len(rows)} строк)")


def storage_upload(base_url: str, bucket: str, path: str, data: bytes,
                   service_key: str, content_type: str = "application/gzip") -> None:
    """
    Загрузка файла в Supabase Storage (S3-совместимый не нужен, карта не нужна).
    Путь внутри бакета: catalog/v{version}/catalog-{version}.jsonl.gz
    Префикс «catalog/» обязателен: он же записывается в catalog_versions
    (snapshot_key / delta_key), и Worker ищет объект именно по этому ключу.
    """
    url = f"{base_url.rstrip('/')}/storage/v1/object/{bucket}/{path}"
    req = urllib.request.Request(url, data=data, method="POST", headers=service_headers(
        service_key,
        {
            "Content-Type": content_type,
            "Cache-Control": "max-age=31536000",
            "x-upsert": "true",
        },
    ))
    try:
        with urllib.request.urlopen(req, timeout=180) as resp:  # noqa: S310
            print(f"[storage] {bucket}/{path}: {resp.status} ({len(data)} Б)")
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", "replace")[:300]
        raise SystemExit(f"[storage] ошибка {exc.code} при загрузке {path}: {detail}") from exc


def storage_list(base_url: str, bucket: str, prefix: str, service_key: str) -> list[str]:
    url = f"{base_url.rstrip('/')}/storage/v1/object/list/{bucket}"
    body = json.dumps({"prefix": prefix, "limit": 200, "sortBy": {"column": "name", "order": "asc"}}).encode()
    req = urllib.request.Request(url, data=body, method="POST", headers=service_headers(
        service_key,
        {"Content-Type": "application/json"},
    ))
    with urllib.request.urlopen(req, timeout=60) as resp:  # noqa: S310
        items = json.loads(resp.read().decode("utf-8"))
    return [f"{prefix}/{i['name']}" if prefix else i["name"] for i in items if i.get("id")]


def storage_download(base_url: str, bucket: str, path: str, service_key: str) -> bytes:
    url = f"{base_url.rstrip('/')}/storage/v1/object/authenticated/{bucket}/{path}"
    req = urllib.request.Request(url, headers=service_headers(service_key))
    with urllib.request.urlopen(req, timeout=120) as resp:  # noqa: S310
        return resp.read()


def cmd_fetch(args: argparse.Namespace) -> int:
    """Скачать предыдущую версию каталога из Supabase Storage (для расчёта дельты)."""
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    prefix = args.prefix

    if not args.supabase_url or not args.service_key:
        print("[fetch] нужны --supabase-url и --service-key", file=sys.stderr)
        return 2

    names = storage_list(args.supabase_url, args.bucket, prefix, args.service_key)
    if not names:
        print(f"[fetch] в {args.bucket}/{prefix} пусто — предыдущей версии нет")
        return 0

    for full in names:
        if full.endswith("/"):
            continue
        data = storage_download(args.supabase_url, args.bucket, full, args.service_key)
        target = out_dir / full.split("/")[-1]
        target.write_bytes(data)
        print(f"[fetch] {full} -> {target.name} ({len(data)} Б)")

    if not (out_dir / "manifest.json").exists():
        print("[fetch] manifest.json отсутствует — дельта будет полной", file=sys.stderr)
    return 0


def cmd_publish(args: argparse.Namespace) -> int:
    out_dir = Path(args.out)
    manifest = json.loads((out_dir / "manifest.json").read_text(encoding="utf-8"))
    version = manifest["version"]
    med_rows = read_jsonl_gz(out_dir / manifest["files"]["catalog"]["name"])
    grp_rows = read_jsonl_gz(out_dir / manifest["files"]["analog_groups"]["name"])

    # Must match the columns added by the catalog schema migration.  Keep this
    # explicit: sending helper-only fields such as analog_group_key makes a
    # PostgREST insert fail, while silently dropping these derived fields makes
    # the server and bundled SQLite disagree.
    med_payload = [{k: r.get(k) for k in MEDICINE_EXPORT_COLUMNS} for r in med_rows]
    grp_map = {g["id"]: g["id"] for g in grp_rows}
    key_to_group = {r["analog_group_key"]: grp_map.get(make_id("group:" + r["analog_group_key"]))
                    for r in med_rows if r.get("analog_group_key")}
    for row, src in zip(med_payload, med_rows):
        gid = key_to_group.get(src.get("analog_group_key"))
        if gid:
            row["analog_group_id"] = gid

    if args.dry_run:
        print(f"[publish][dry-run] version={version}, medicines={len(med_payload)}, "
              f"groups={len(grp_rows)}, snapshot={manifest['files']['catalog']['name']}")
        return 0

    if not args.supabase_url or not args.service_key:
        print("[publish] нужны --supabase-url и --service-key (или --dry-run)", file=sys.stderr)
        return 2

    postgrest_upsert(args.supabase_url, "analog_groups",
                     [{"id": g["id"], "name_tg": g["name_tg"], "name_ru": g["name_ru"],
                       "name_en": g["name_en"], "atc_code": g["atc_code"]} for g in grp_rows],
                     args.service_key, "id")
    postgrest_upsert(args.supabase_url, "medicines", med_payload, args.service_key, "external_key")

    # ---- файлы: Supabase Storage (по умолчанию) или R2 (опционально) ----
    #
    # ВАЖНО (1): файлы загружаются ДО записи catalog_versions. Если загрузка
    # упадёт, манифест не будет указывать на несуществующий объект.
    #
    # ВАЖНО (2): путь внутри бакета обязан совпадать с snapshot_key/delta_key
    # ниже ('catalog/v{version}/...'), иначе fn_catalog_manifest отдаёт ключ,
    # по которому Worker не находит файл, и приложение не может скачать
    # каталог (file_not_found после успешной публикации). Поэтому префикс
    # задаётся один раз здесь и используется и при загрузке, и в version_row.
    version_prefix = f"catalog/v{version}"
    latest_prefix = "catalog/latest"

    if args.storage == "supabase":
        bucket = args.bucket
        for meta in manifest["files"].values():
            file_path = out_dir / meta["name"]
            if not file_path.exists():
                continue
            content_type = ("application/gzip" if file_path.suffix == ".gz" else "application/json")
            storage_upload(args.supabase_url, bucket, f"{version_prefix}/{meta['name']}",
                           file_path.read_bytes(), args.service_key, content_type)
        # указатель «актуальная версия» — приложение читает его первым
        manifest_bytes = (out_dir / "manifest.json").read_bytes()
        storage_upload(args.supabase_url, bucket, f"{latest_prefix}/manifest.json",
                       manifest_bytes, args.service_key, "application/json")
        for meta in manifest["files"].values():
            file_path = out_dir / meta["name"]
            if file_path.exists():
                content_type = ("application/gzip" if file_path.suffix == ".gz" else "application/json")
                storage_upload(args.supabase_url, bucket, f"{latest_prefix}/{meta['name']}",
                               file_path.read_bytes(), args.service_key, content_type)
        print(f"[publish] файлы загружены в Supabase Storage: {bucket}/{version_prefix}/ и {bucket}/{latest_prefix}/")
    else:
        print("[publish] storage=none: файлы не выгружены (укажи --storage supabase)")

    version_row = {
        "version": version,
        "medicines_count": manifest["medicines_count"],
        "analog_groups_count": manifest["analog_groups_count"],
        "snapshot_key": f"{version_prefix}/{manifest['files']['catalog']['name']}",
        "snapshot_bytes": manifest["files"]["catalog"]["bytes"],
        "checksum_sha256": manifest["files"]["catalog"]["sha256"],
        "delta_from_version": manifest.get("delta_from_version") or None,
        "delta_key": (f"{version_prefix}/{manifest['delta']['name']}"
                      if manifest.get("delta") else None),
        "delta_bytes": (manifest.get("delta") or {}).get("bytes"),
        "delta_checksum": (manifest.get("delta") or {}).get("sha256"),
        "is_published": True,
    }
    postgrest_upsert(args.supabase_url, "catalog_versions", [version_row], args.service_key, "version")

    return 0


# ============================================================================
def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description="Дорухона: конвейер каталога лекарств")
    sub = p.add_subparsers(dest="cmd", required=True)

    b = sub.add_parser("build", help="собрать каталог из источников")
    b.add_argument("--source-dir", default="data/incoming")
    b.add_argument("--out", default="artifacts")
    b.add_argument("--version", default=None)
    b.add_argument("--offline", action="store_true", default=True)
    b.add_argument("--rxnorm-limit", type=int, default=0)
    b.set_defaults(func=cmd_build)

    d = sub.add_parser("delta", help="посчитать дельту от предыдущей версии")
    d.add_argument("--out", default="artifacts")
    d.add_argument("--previous", default="state/prev")
    d.set_defaults(func=cmd_delta)

    v = sub.add_parser("verify", help="проверить артефакты")
    v.add_argument("--out", default="artifacts")
    v.set_defaults(func=cmd_verify)

    p_pub = sub.add_parser("publish", help="залить в Supabase и указать путь в R2")
    p_pub.add_argument("--out", default="artifacts")
    p_pub.add_argument("--supabase-url", default=os.environ.get("SUPABASE_URL"),
                       type=normalize_supabase_url)
    p_pub.add_argument("--service-key", default=os.environ.get("SUPABASE_SERVICE_ROLE_KEY"))
    p_pub.add_argument("--dry-run", action="store_true")
    p_pub.add_argument("--storage", choices=["supabase", "none"], default="supabase",
                       help="куда выгружать файлы: Supabase Storage (по умолчанию) или никуда")
    p_pub.add_argument("--bucket", default=os.environ.get("SUPABASE_BUCKET", "snapshots"))
    p_pub.set_defaults(func=cmd_publish)

    f = sub.add_parser("fetch", help="скачать предыдущую версию каталога из Supabase Storage")
    f.add_argument("--out", default="state/prev")
    f.add_argument("--prefix", default="catalog/latest")
    f.add_argument("--bucket", default=os.environ.get("SUPABASE_BUCKET", "snapshots"))
    f.add_argument("--supabase-url", default=os.environ.get("SUPABASE_URL"),
                   type=normalize_supabase_url)
    f.add_argument("--service-key", default=os.environ.get("SUPABASE_SERVICE_ROLE_KEY"))
    f.set_defaults(func=cmd_fetch)

    args = p.parse_args(argv)
    t0 = time.time()
    rc = args.func(args)
    if rc == 0:
        print(f"[done] {args.cmd} за {time.time() - t0:.1f} с")
    else:
        print(f"[FAIL] {args.cmd} завершился с кодом {rc}", file=sys.stderr)
    return rc


if __name__ == "__main__":
    sys.exit(main())
