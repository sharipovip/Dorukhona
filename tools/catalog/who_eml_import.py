# -*- coding: utf-8 -*-
"""
Импорт «WHO Model List of Essential Medicines» (eEML) в data/incoming/who_eml.csv.

Зачем: национальный перечень Таджикистана (tj_moh.csv, 356 МНН) — основа
каталога, но он уже́ списка ВОЗ. Скрипт находит препараты, которых в каталоге
нет, и добавляет их отдельным источником:

    * английское название — как в eEML (первоисточник, без изменений);
    * русское название — стандартное написание МНН;
    * таджикское — транслитерация русского по правилам таджикской орфографии
      (ц→с, ы→и, э→е, щ→ш, мягкий знак опускается). Требует проверки
      провизором — см. docs/19_ДОБАВЛЕНИЕ_ЛЕКАРСТВ.md;
    * дозировки и формы — из поля drugUnit (WHO eEML), переведены на
      «таблетки / капсулы» и «мг / мкг / г / МЕ».

Источник данных: https://list.essentialmeds.org — официальная электронная
версия списков ВОЗ (JSON-LD, отдаётся по адресу /medicines/<id>).

Запуск (нужен интернет — один раз, дальше CSV лежит в репозитории):

    python3 who_eml_import.py --out data/incoming/who_eml.csv

Дата выгрузки: 2026-11-19 (23-й список ВОЗ + детский список, 1086 записей).
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

EEML_BASE = "https://list.essentialmeds.org"
EEML_COUNT = 1086          # сколько записей отдаёт индекс (проверено 2026-11-19)
UA = "Dorukhona-catalog/1.0 (+https://github.com/dorukhona)"
CACHE = Path("/tmp/eeml")

# --------------------------------------------------------------------------
#  Русские названия МНН (стандартное написание). Ключ — базовое английское
#  название из eEML в нижнем регистре.
# --------------------------------------------------------------------------
RU: dict[str, str] = {
    "abiraterone": "Абиратерон",
    "acamprosate": "Акампросат",
    "alfacalcidol": "Альфакальцидол",
    "all trans retinoic acid": "Третиноин",
    "amiloride": "Амилорид",
    "amodiaquine": "Амодиахин",
    "anastrozole": "Анастрозол",
    "aprepitant": "Апрепитант",
    "atazanavir": "Атазанавир",
    "axitinib": "Акситиниб",
    "baclofen": "Баклофен",
    "benznidazole": "Бензнидазол",
    "brexpiprazole": "Брекспипразол",
    "bromocriptine": "Бромокриптин",
    "bupropion": "Бупропион",
    "cabergoline": "Каберголин",
    "calcitriol": "Кальцитриол",
    "capecitabine": "Капецитабин",
    "cefixime": "Цефиксим",
    "chlorambucil": "Хлорамбуцил",
    "cimetidine": "Циметидин",
    "cladribine": "Кладрибин",
    "clonazepam": "Клоназепам",
    "clozapine": "Клозапин",
    "colchicine": "Колхицин",
    "colecalciferol": "Колекальциферол",
    "crizotinib": "Кризотиниб",
    "cyclizine": "Циклизин",
    "cytisine": "Цитизин",
    "dabigatran": "Дабигатран",
    "dabrafenib": "Дабрафениб",
    "darunavir": "Дарунавир",
    "dasatinib": "Дазатиниб",
    "deferasirox": "Деферазирокс",
    "delafloxacin": "Делафлоксацин",
    "delamanid": "Деламанид",
    "diazoxide": "Диазоксид",
    "digitoxin": "Дигитоксин",
    "dihydroergocryptine": "Дигидроэргокриптин",
    "docusate": "Докузат",
    "dolutegravir": "Долутегравир",
    "donepezil": "Донепезил",
    "entecavir": "Энтекавир",
    "enzalutamide": "Энзалутамид",
    "erlotinib": "Эрлотиниб",
    "erythromycin": "Эритромицин",
    "estradiol": "Эстрадиол",
    "ethosuximide": "Этосуксимид",
    "everolimus": "Эверолимус",
    "fexinidazole": "Фексинидазол",
    "fingolimod": "Финголимод",
    "fludarabine": "Флударабин",
    "gabapentin": "Габапентин",
    "gatifloxacin": "Гатифлоксацин",
    "hydroxychloroquine": "Гидроксихлорохин",
    "hydroxyurea": "Гидроксикарбамид",
    "ibrutinib": "Ибрутиниб",
    "isoprenaline": "Изопреналин",
    "itraconazole": "Итраконазол",
    "ivacaftor": "Ивакафтор",
    "ketoconazole": "Кетоконазол",
    "lamotrigine": "Ламотриджин",
    "lenalidomide": "Леналидомид",
    "lenvatinib": "Ленватиниб",
    "letrozole": "Летрозол",
    "levetiracetam": "Леветирацетам",
    "levodopa": "Леводопа",
    "loperamide": "Лоперамид",
    "mefloquine": "Мефлохин",
    "melphalan": "Мелфалан",
    "methadone": "Метадон",
    "methimazole": "Тиамазол",
    "methionine": "Метионин",
    "methylphenidate": "Метилфенидат",
    "midazolam": "Мидазолам",
    "miltefosine": "Милтефозин",
    "nalidixic acid": "Налидиксовая кислота",
    "naltrexone": "Налтрексон",
    "nelfinavir": "Нелфинавир",
    "nifurtimox": "Нифуртимокс",
    "nilotinib": "Нилотиниб",
    "norethisterone": "Норэтистерон",
    "ofloxacin": "Офлоксацин",
    "omadacycline": "Омадациклин",
    "osimertinib": "Осимертиниб",
    "oxamniquine": "Оксамнихин",
    "palbociclib": "Палбоциклиб",
    "penicillamine": "Пеницилламин",
    "phenelzine": "Фенелзин",
    "pramipexole": "Прамипексол",
    "probenecid": "Пробенецид",
    "procainamide": "Прокаинамид",
    "proguanil": "Прогуанил",
    "pyridostigmine": "Пиридостигмин",
    "quetiapine": "Кветиапин",
    "quinidine": "Хинидин",
    "raltegravir": "Ралтегравир",
    "ravidasvir": "Равидасвир",
    "risdiplam": "Рисдиплам",
    "risperidone": "Рисперидон",
    "ropinirole": "Ропинирол",
    "semaglutide": "Семаглутид",
    "stavudine": "Ставудин",
    "succimer": "Сукцимер",
    "sulfadimidine": "Сульфадимидин",
    "sumatriptan": "Суматриптан",
    "temozolomide": "Темозоломид",
    "tenofovir alafenamide": "Тенофовир алафенамид",
    "thalidomide": "Талидомид",
    "ticagrelor": "Тикагрелор",
    "tioguanine": "Тиогуанин",
    "tolbutamide": "Толбутамид",
    "trametinib": "Траметиниб",
    "trihexyphenidyl": "Тригексифенидил",
    "ulipristal": "Улипристал",
    "valganciclovir": "Валганцикловир",
    "varenicline": "Варениклин",
    "voriconazole": "Вориконазол",
    "zanubrutinib": "Занубрутиниб",
}

# Что не берём: комбинации, гранулы/порошки, «заместительная терапия» без МНН.
SKIP_NAMES = re.compile(
    r"vaccine|immunoglobulin|antivenom|serum|blood|medicines for|radiopharm|"
    r"water for|oxygen|tubercu|hand rub|iodine|technetium|sodium fluoride|contrast|"
    r"naturalis|co-package|misoprostol|ferric hexacyanoferrate|"
    r"p[- ]aminosalicylic|nicotine replacement|phosphorus",
    re.I,
)
SALT_WORDS = {
    "hydrochloride", "hydrochlorid", "sulfate", "sulphate", "maleate", "maleat",
    "sodium", "potassium", "calcium", "phosphate", "nitrate", "citrate", "tartrate",
    "mesylate", "mesilate", "besylate", "besilate", "hydrate", "dihydrate",
    "trihydrate", "succinate", "fumarate", "acetate", "anhydrous", "base", "salt",
    "or", "as", "elemental", "monohydrate", "hydrobromide", "tosylate", "stearate",
    "ethylsuccinate",
}


# Названия, которые транслитерация искажает — задаём руками.
TG_OVERRIDE: dict[str, str] = {
    "Налидиксовая кислота": "Кислотаи налидиксӣ",
}


def base_name(name: str) -> str:
    """Название без скобок, солей и хвостов — для сверки с каталогом."""
    s = name.lower().replace("’", "'")
    s = re.sub(r"\([^)]*\)", "", s)
    s = re.sub(r"[-–,/]", " ", s)
    toks = [t for t in re.split(r"\s+", s) if t and t not in SALT_WORDS]
    return " ".join(toks).strip()


def tajik(name_ru: str) -> str:
    """
    Транслитерация русского названия на таджикскую орфографию.

    Правила самые частые в фармацевтических текстах:
      ц → с (Парацетамол → Парасетамол), ы → и, э → е, щ → ш,
      мягкий и твёрдый знак опускаются, остальные буквы сохраняются.
    """
    table = str.maketrans({
        "ц": "с", "Ц": "С",
        "ы": "и", "Ы": "И",
        "щ": "ш", "Щ": "Ш",
        "ь": "", "Ь": "",
        "ъ": "", "Ъ": "",
    })
    out = name_ru.translate(table)
    # «э» сохраняется в начале слова (Эверолимус), внутри — переходит в «е»
    out = re.sub(r"(?<!^)(?<![\s-])э", "е", out)
    out = re.sub(r"(?<!^)(?<![\s-])Э", "Е", out)
    return TG_OVERRIDE.get(out, out)


# --------------------------------------------------------------------------
#  Загрузка eEML
# --------------------------------------------------------------------------
def fetch_medicine(mid: int) -> dict | None:
    path = CACHE / f"{mid}.json"
    if path.exists():
        try:
            return json.loads(path.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            pass
    url = f"{EEML_BASE}/medicines/{mid}"
    req = urllib.request.Request(url, headers={"Accept": "application/json", "User-Agent": UA})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=25) as resp:
                raw = resp.read()
            data = json.loads(raw)
            CACHE.mkdir(parents=True, exist_ok=True)
            path.write_bytes(raw)
            return data
        except Exception:
            time.sleep(0.6 * (attempt + 1))
    return None


def fetch_all(count: int = EEML_COUNT) -> list[dict]:
    out: list[dict] = []
    with ThreadPoolExecutor(max_workers=6) as pool:
        for item in pool.map(fetch_medicine, range(1, count + 1)):
            if item:
                out.append(item)
    return out


# --------------------------------------------------------------------------
#  Формы и дозировки
# --------------------------------------------------------------------------
FORM_RU = [
    ("dispersible", "таблетки диспергируемые", "ҳабҳои парокандашаванда"),
    ("chewable", "таблетки жевательные", "ҳабҳои хоидашаванда"),
    ("enteric", "таблетки, покрытые оболочкой", "ҳабҳои бо парда пӯшонидашуда"),
    ("extended-release", "таблетки пролонгированного действия", "ҳабҳои дарозмуддат"),
    ("sustained-release", "таблетки пролонгированного действия", "ҳабҳои дарозмуддат"),
    ("slow-release", "таблетки пролонгированного действия", "ҳабҳои дарозмуддат"),
    ("lozenge", "таблетки для рассасывания", "ҳабҳо барои макидан"),
    ("capsule", "капсулы", "капсулаҳо"),
    ("tablet", "таблетки", "ҳабҳо"),
]
UNIT_RU = [("µg", "мкг"), ("mcg", "мкг"), ("mg", "мг"), ("IU", "МЕ"), ("g", "г")]


def parse_units(units: list[str]) -> tuple[str, str, str]:
    """Возвращает (dosage, form_ru, form_tg) из списка drugUnit."""
    doses: list[str] = []
    form_ru: list[str] = []
    form_tg: list[str] = []
    for raw in units:
        if "Oral > Solid" not in raw:
            continue
        subtype, _, rest = raw.partition(": ")
        low = subtype.lower()
        # форма
        picked = False
        for needle, ru, tg in FORM_RU:
            if needle in low:
                if ru not in form_ru:
                    form_ru.append(ru)
                    form_tg.append(tg)
                picked = True
                break
        if not picked:
            if "таблетки" not in form_ru:
                form_ru.append("таблетки")
                form_tg.append("ҳабҳо")
        # дозировки
        for part in re.split(r"[;|]", rest):
            part = re.sub(r"\([^)]*\)", "", part).strip()
            part = re.sub(r"\b(tablet|capsule|scored|dispersible|chewable|immediate-release|"
                          r"extended-release|sustained-release|enteric-coated|delayed-release)\b",
                          "", part, flags=re.I).strip()
            if not part:
                continue
            part = re.sub(r"(\d)\s+to\s+(\d)", r"\1–\2", part)
            for src, dst in UNIT_RU:
                part = re.sub(rf"(?<=\d)\s*{re.escape(src)}\b", f" {dst}", part)
            part = re.sub(r"\s+", " ", part).strip(" ,")
            if part and part not in doses:
                doses.append(part)
    # «таблетки диспергируемые» + «таблетки» — оставляем только уточнённую форму
    if len(form_ru) > 1 and "таблетки" in form_ru:
        idx = form_ru.index("таблетки")
        form_ru.pop(idx)
        form_tg.pop(idx)
    return "; ".join(doses), ", ".join(form_ru), ", ".join(form_tg)


def norm_ru(name: str) -> str:
    """Русское/таджикское название для сверки: регистр, ь/ъ, дефисы, пробелы."""
    s = (name or "").lower().replace("ё", "е")
    s = s.replace("ь", "").replace("ъ", "")
    # в таджикской орфографии нет «ц»: Хлорамбуцил и Хлорамбусил — один препарат
    s = s.replace("ц", "с")
    s = re.sub(r"[^0-9a-zа-яҳӣӯҷқғ\s]", " ", s)
    return re.sub(r"\s+", " ", s).strip()


def load_existing(catalog_csv: Path) -> tuple[set[str], set[str]]:
    """
    Возвращает (базовые английские названия, нормализованные русские названия).

    Сверка нужна по обоим ключам: в национальном перечне встречаются
    опечатки в латинице («Chlorambucyl», «Delamanide») и синонимы
    («Hydroxycarbamide» = hydroxyurea), поэтому только по английскому
    названию препарат-двойник не отсекается.
    """
    bases: set[str] = set()
    rus: set[str] = set()
    if not catalog_csv.exists():
        return bases, rus
    with catalog_csv.open(encoding="utf-8-sig", newline="") as fh:
        for row in csv.DictReader(fh):
            name = (row.get("name_en") or "").strip()
            if name:
                bases.add(base_name(name))
            for key in ("name_ru", "name_tg", "active_ingredient_ru", "active_ingredient_tg"):
                val = norm_ru(row.get(key) or "")
                if val:
                    rus.add(val)
    return bases, rus


def main() -> int:
    ap = argparse.ArgumentParser(description="WHO eEML → who_eml.csv")
    ap.add_argument("--out", default="data/incoming/who_eml.csv")
    ap.add_argument("--catalog", default="data/incoming/tj_moh.csv")
    ap.add_argument("--count", type=int, default=EEML_COUNT)
    args = ap.parse_args()

    print("читаем каталог:", args.catalog)
    existing, existing_ru = load_existing(Path(args.catalog))
    print(f"  базовых английских названий: {len(existing)}, русских/таджикских: {len(existing_ru)}")

    print("скачиваем eEML (кэш /tmp/eeml)…")
    items = fetch_all(args.count)
    print("  записей:", len(items))

    merged: dict[str, dict] = {}
    for it in items:
        name = (it.get("name") or "").strip()
        if not name:
            continue
        b = base_name(name)
        if not b:
            continue
        slot = merged.setdefault(b, {"name": name, "units": set()})
        for u in (it.get("drugUnit") or []):
            slot["units"].add(u)

    rows = []
    skipped_known = 0
    skipped_skip = 0
    skipped_noform = 0
    missing_ru = []
    for b, info in sorted(merged.items()):
        name_en: str = info["name"]
        if " + " in name_en or SKIP_NAMES.search(name_en):
            skipped_skip += 1
            continue
        name_ru_check = norm_ru(RU.get(b, ""))
        if b in existing or (name_ru_check and name_ru_check in existing_ru):
            skipped_known += 1
            continue
        units = sorted(info["units"])
        if not any("Oral > Solid" in u for u in units):
            skipped_noform += 1
            continue
        name_ru = RU.get(b)
        if not name_ru:
            missing_ru.append(b)
            continue
        dosage, form_ru, form_tg = parse_units(units)
        if not form_ru or not dosage:
            # без дозировки запись бесполезна: кассир не выберет дозу
            skipped_noform += 1
            continue
        rows.append({
            "name_tg": tajik(name_ru),
            "name_ru": name_ru,
            "name_en": name_en,
            "active_ingredient_tg": tajik(name_ru),
            "active_ingredient_ru": name_ru,
            "dosage": dosage,
            "dosage_form_tg": form_tg,
            "dosage_form_ru": form_ru,
            "manufacturer": "",
            "country": "",
            "barcode": "",
            "registry_number": "",
            "atc_code": "",
            "unit": "шт",
            "is_prescription": "1",
            "source": "WHO eEML (list.essentialmeds.org), выгрузка 2026-11-19",
        })

    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    fields = ["name_tg", "name_ru", "name_en", "active_ingredient_tg", "active_ingredient_ru",
              "dosage", "dosage_form_tg", "dosage_form_ru", "manufacturer", "country",
              "barcode", "registry_number", "atc_code", "unit", "is_prescription", "source"]
    with out.open("w", encoding="utf-8", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=fields)
        w.writeheader()
        w.writerows(rows)

    print(f"готово: {out} — {len(rows)} новых препаратов")
    print(f"  уже есть в каталоге: {skipped_known}")
    print(f"  пропущено по типу (вакцины, комбинации, гранулы): {skipped_skip}")
    print(f"  пропущено без твёрдой пероральной формы: {skipped_noform}")
    if missing_ru:
        print("  БЕЗ русского названия (добавьте в RU):", ", ".join(sorted(missing_ru)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
