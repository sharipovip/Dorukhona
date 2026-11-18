# -*- coding: utf-8 -*-
"""
Импорт «Рӯйхати доруҳои асосӣ ва синонимҳои онҳо – 2024» (Минздрав РТ,
приказ №918 от 27.12.2024, под эгидой ВОЗ) из PDF в data/incoming/tj_moh.csv.

Источник PDF: https://cdn.who.int/media/docs/default-source/essential-medicines/national-essential-medicines-lists-(neml)/euro_neml/tajikistan_neml_--2024_new.pdf

Запуск:  python3 neml_import.py <путь к PDF> <путь к CSV>
"""
import csv
import re
import sys
from collections import Counter, OrderedDict
from pathlib import Path

import pdfplumber

# --- кодеки PDF отдают часть таджикских букв чужими кодпоинтами --------------
CHAR_FIX = {
    0x0403: 0x0492, 0x0453: 0x0493,   # Ѓ/ѓ -> Ғ/ғ
    0x0407: 0x04E2, 0x0457: 0x04E3,   # Ї/ї -> Ӣ/ӣ
    0x0409: 0x04B6, 0x0459: 0x04B7,   # Љ/љ -> Ҷ/ҷ
    0x040A: 0x04B2, 0x045A: 0x04B3,   # Њ/њ -> Ҳ/ҳ
    0x040C: 0x049A, 0x045C: 0x049B,   # Ќ/ќ -> Қ/қ
    0x040E: 0x04EE, 0x045E: 0x04EF,   # Ў/ў -> Ӯ/ӯ
    0x2010: 0x002D, 0x2011: 0x002D, 0x2012: 0x002D,
    0x2013: 0x002D, 0x2014: 0x002D, 0x2212: 0x002D,
    0x2018: 0x0027, 0x2019: 0x0027, 0x201A: 0x0027,
    0x2020: 0x002A,                   # † -> *
    0xF0B7: 0x003B,                   # маркер списка -> ';'
}


def fix_text(s: str) -> str:
    if not s:
        return ""
    return "".join(chr(CHAR_FIX.get(ord(c), ord(c))) for c in s)


def norm_space(s: str) -> str:
    return re.sub(r"\s+", " ", (s or "").replace("\u000b", " ")).strip()


# Имя: 1–6 слов из кириллицы (без цифр), соединённые пробелами/плюсами
NAME_RE = re.compile(
    r"([А-ЯЁҲҒҚӮЧҶ][А-Яа-яёҳғқӯчҷҶ\-]*(?:[+\s][А-Яа-яёҳғқӯчҷҶ\-]+){0,5})"
    r"\s*\(([A-Za-z][A-Za-z0-9\s\-+.,'’()/]{1,70}?)\)"
)
BLOCK_TG_PREFIXES = ("мавод", "тасниф", "интихоб", "антибиотик")
BLOCK_LATIN_SUBSTR = (
    "medicines", "antiallergic", "apparatus", "sphygmomanometer", "stethoscope",
    "thermometer", "syringe", "needle", "glove", "mask", "catheter", "wheelchair",
    "crutch", "chair", "scale", "kit", "suction", "lancet", "glucometer", "condom",
    "dressing", "bandage", "scissors", "forceps", "blanket", "oxygen concentrator",
    "diaphragm", "condom", "device", "plaster", "systems for blood", "stomach pump",
    "plasma", "erythrocit", "syringes", "spacer", "prosthesis", "clysters",
)
BLOCK_LATIN_EXACT = {"access", "watch", "reserve", "iv", "im", "sc", "po",
                     "local anaesthetics", "general anesthetics", "anaesthetics"}

# Привязка очевидных опечаток/вариантов написания к каноническому МНН (ВОЗ)
INN_ALIASES = {
    "acetazolamid": "acetazolamide",
    "phentanyl": "fentanyl",
    "cefazoline": "cefazolin",
    "adrenalin": "epinephrine",
    "lignocaine": "lidocaine",
    "acyclovir": "aciclovir",
    "atorvastatinum": "atorvastatin",
    "bedaquilinum": "bedaquiline",
    "citicolinum": "citicoline",
    "tacrolimusum": "tacrolimus",
    "linagliptinum": "linagliptin",
    "spironolactonum": "spironolactone",
    "moxfloxacin": "moxifloxacin",
    "moxifloxsacin": "moxifloxacin",
    "nifedihine": "nifedipine",
    "prednisalone": "prednisolone",
    "famotidibe": "famotidine",
    "ribverin": "ribavirin",
    "nevirapin": "nevirapine",
    "dinaproston": "dinoprostone",
    "dinoproston": "dinoprostone",
    "mercaptourine": "mercaptopurine",
    "methilprednizalon": "methylprednisolone",
    "hydrocotisone": "hydrocortisone",
    "paklitaxel": "paclitaxel",
    "tobramycinsulfat": "tobramycin sulfate",
    "myfortic": "mycophenolic acid",
    "progesteron": "progesterone",
    "medroxyprogesteron": "medroxyprogesterone",
    "sodium oxibutirate": "sodium oxybate",
    "dexmedetomidi ne": "dexmedetomidine",
    "sulfamethoxazole+trimetoprim": "sulfamethoxazole+trimethoprim",
    "trimetoprim": "trimethoprim",
}
# русские МНН для канонизированных позиций (чтобы искалось и по-русски)
RUS_INN = {
    "acetazolamide": "Ацетазоламид",
    "fentanyl": "Фентанил",
    "cefazolin": "Цефазолин",
    "aciclovir": "Ацикловир",
    "atorvastatin": "Аторвастатин",
    "bedaquiline": "Бедаквилин",
    "citicoline": "Цитиколин",
    "tacrolimus": "Такролимус",
    "linagliptin": "Линаглиптин",
    "spironolactone": "Спиронолактон",
    "moxifloxacin": "Моксифлоксацин",
    "nifedipine": "Нифедипин",
    "famotidine": "Фамотидин",
    "ribavirin": "Рибавирин",
    "nevirapine": "Невирапин",
    "dinoprostone": "Динопростон",
    "mercaptopurine": "Меркаптопурин",
    "methylprednisolone": "Метилпреднизолон",
    "hydrocortisone": "Гидрокортизон",
    "paclitaxel": "Паклитаксел",
    "tobramycin sulfate": "Тобрамицин сульфат",
    "mycophenolic acid": "Микофеноловая кислота",
    "progesterone": "Прогестерон",
    "medroxyprogesterone": "Медроксипрогестерон",
    "sodium oxybate": "Натрия оксибутират",
    "prednisolone": "Преднизолон",
    "epinephrine": "Эпинефрин",
    "lidocaine": "Лидокаин",
    "amoxicillin": "Амоксициллин",
}


def clean_name(s: str) -> str:
    s = norm_space(s).strip(" *-\u00ad")
    s = re.sub(r"\s*\+\s*", "+", s)
    return s


def clean_latin(s: str) -> str:
    s = norm_space(s).strip(" *")
    s = re.sub(r"\s*\+\s*", "+", s)
    return s


HOMOGLYPHS = str.maketrans({
    "А": "A", "В": "B", "Е": "E", "К": "K", "М": "M", "Н": "H", "О": "O",
    "Р": "P", "С": "C", "Т": "T", "Х": "X", "У": "Y",
    "а": "a", "е": "e", "о": "o", "р": "p", "с": "c", "у": "y", "х": "x",
    "н": "h", "м": "m", "т": "t", "к": "k", "в": "b", "і": "i",
})


def latin_key(latin: str) -> str:
    key = norm_space(latin).translate(HOMOGLYPHS).lower()
    key = re.sub(r"\s+", " ", key).replace(",", " ").strip()
    squeezed = key.replace(" ", "")
    return INN_ALIASES.get(key, INN_ALIASES.get(squeezed, squeezed))


def keep_entry(tg: str, latin: str) -> bool:
    low_tg, low_lat = tg.lower(), latin.lower()
    if len(tg) < 3 or not latin:
        return False
    if any(low_tg.startswith(p) for p in BLOCK_TG_PREFIXES):
        return False
    if any(sub in low_lat for sub in BLOCK_LATIN_SUBSTR):
        return False
    if low_lat in BLOCK_LATIN_EXACT:
        return False
    if not re.search(r"[a-z]{3,}", low_lat):
        return False
    if any(ch.isdigit() for ch in tg):
        return False
    return True


# --- формы выпуска: канон (тадж., рус.) --------------------------------------
FORM_RULES = [
    ("ҳаб", ("ҳаб", "хаб", "ҳабҳо", "хабҳо"), "таблетки"),
    ("ғилоф", ("ғилоф", "гилоф", "капсул"), "капсулы"),
    ("тазриқ", ("тазриқ", "тазрик"), "инъекции"),
    ("маҳлул", ("маҳлул", "махлул", "малул"), "раствор"),
    ("хока", ("хока",), "порошок"),
    ("суспензия", ("суспензия",), "суспензия"),
    ("қатра", ("қатра", "катра"), "капли"),
    ("малҳам", ("малҳам", "равған", "мазь"), "мазь"),
    ("гел", ("гел", "гель"), "гель"),
    ("крем", ("крем",), "крем"),
    ("суппозитор", ("суппозитор", "шамъ"), "суппозитории"),
    ("сироп", ("сироп", "ширбат", "шарбат"), "сироп"),
    ("ингаляци", ("ингаляц", "нафасдиҳ"), "ингаляции"),
    ("спрей", ("спрей",), "спрей"),
    ("лосьон", ("лосьон",), "лосьон"),
    ("шампун", ("шампун",), "шампунь"),
    ("пессар", ("пессар",), "пессарии"),
]


def detect_forms(text: str):
    low = text.lower()
    tg_forms, ru_forms = [], []
    for canon_tg, keywords, canon_ru in FORM_RULES:
        if any(kw in low for kw in keywords):
            tg_forms.append(canon_tg)
            ru_forms.append(canon_ru)
    return tg_forms, ru_forms


def clean_dose_text(s: str) -> str:
    s = norm_space(s)
    s = s.replace("* *", "*")
    parts = [norm_space(p).strip(" -–;") for p in s.split(";")]
    parts = [re.sub(r"^\([A-Za-z]{1,5}\)\s*", "", p) for p in parts]
    out = []
    for p in parts:
        if not p or p == "*":
            continue
        if p not in out:
            out.append(p)
    return "; ".join(out)


def add_entry(found: OrderedDict, tg: str, latin: str, dose: str):
    key = latin_key(latin)
    if not key:
        return
    rec = found.get(key)
    if rec is None:
        rec = found[key] = {"tg_variants": Counter(), "latin_variants": Counter(), "doses": []}
    rec["tg_variants"][tg] += 1
    rec["latin_variants"][latin] += 1
    dose = clean_dose_text(fix_text(dose))
    if dose and dose not in rec["doses"]:
        rec["doses"].append(dose)



def main() -> int:
    pdf_path, csv_path = Path(sys.argv[1]), Path(sys.argv[2])
    found: OrderedDict[str, dict] = OrderedDict()
    stats = {"pages": 0, "records": 0}

    with pdfplumber.open(pdf_path) as pdf:
        stats["pages"] = len(pdf.pages)
        for page in pdf.pages:
            # 1) таблицы (антибактериальные, противотуберкулёзные и т.п.)
            tables = page.extract_tables() or []
            for table in tables:
                for row in table:
                    if not row:
                        continue
                    cell0 = norm_space(fix_text(row[0] or "").replace("\n", " "))
                    if not cell0 or cell0[0].isdigit():
                        continue
                    # доза — первая непустая ячейка после названия
                    dose_cell = next((norm_space(fix_text(c)) for c in row[1:] if c and norm_space(c)), "")
                    parens = list(re.finditer(r"\(([^()]*)\)", cell0))
                    latin_paren = next((p for p in parens if re.match(r"^[A-Za-z]", p.group(1).strip())), None)
                    if not latin_paren:
                        continue
                    name_part = cell0[:latin_paren.start()]
                    name_part = re.sub(r"\([^()]*\)", " ", name_part)   # полные скобки
                    name_part = name_part.replace("(", " ").replace(")", " ")  # висячие скобки
                    name_part = " ".join(t for t in name_part.split() if not re.search(r"[A-Za-z0-9]", t))
                    tg = clean_name(name_part)
                    latin = clean_latin(latin_paren.group(1))
                    if keep_entry(tg, latin):
                        add_entry(found, tg, latin, dose_cell)
                        stats["records"] += 1
            # 2) обычный текст
            text = (page.extract_text() or "")
            joined = norm_space(text.replace("\n", " "))
            for raw in text.splitlines():
                line = norm_space(fix_text(raw))
                if not line or "(" not in line:
                    continue
                m = NAME_RE.match(line)
                if m:
                    tg, latin = clean_name(m.group(1)), clean_latin(m.group(2))
                    if keep_entry(tg, latin):
                        # хвост строки после скобки — доза первой строки; продолжение добавится сегментами при слиянии
                        add_entry(found, tg, latin, line[m.end():])
                        stats["records"] += 1

    rows_out = []
    for key, rec in found.items():
        tg_main = rec["tg_variants"].most_common(1)[0][0]
        tg_all = [t for t, _ in rec["tg_variants"].most_common()]
        aliased = key in set(INN_ALIASES.values()) and any(latin_key(l) == key and l.lower() != key for l, _ in rec["latin_variants"].most_common())
        latin_main = rec["latin_variants"].most_common(1)[0][0]
        if aliased:
            latin_main = key[:1].upper() + key[1:]
        else:
            latin_main = norm_space(latin_main)
            latin_main = latin_main[:1].upper() + latin_main[1:]
        rus_extra = RUS_INN.get(latin_key(latin_main))
        name_ru_variants = list(dict.fromkeys(tg_all + ([rus_extra] if rus_extra else [])))
        name_ru = name_ru_variants[0] if len(name_ru_variants) == 1 else " / ".join(name_ru_variants[:3])
        dose_all = clean_dose_text("; ".join(rec["doses"]))
        dose_all = dose_all.replace(",", ";")
        tg_forms, ru_forms = detect_forms(dose_all)
        rows_out.append({
            "name_tg": tg_main,
            "name_ru": name_ru,
            "name_en": latin_main,
            "active_ingredient_tg": tg_main,
            "active_ingredient_ru": tg_main,
            "dosage": dose_all,
            "dosage_form_tg": ", ".join(tg_forms),
            "dosage_form_ru": ", ".join(ru_forms),
            "manufacturer": "",
            "country": "",
            "barcode": "",
            "registry_number": "",
            "atc_code": "",
            "unit": "шт",
            "is_prescription": "",
        })
    rows_out.sort(key=lambda r: r["name_en"].lower())

    fieldnames = ["name_tg", "name_ru", "name_en", "active_ingredient_tg", "active_ingredient_ru",
                  "dosage", "dosage_form_tg", "dosage_form_ru", "manufacturer", "country",
                  "barcode", "registry_number", "atc_code", "unit", "is_prescription"]
    with csv_path.open("w", encoding="utf-8", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=fieldnames)
        w.writeheader()
        for r in rows_out:
            w.writerow({k: v.replace(",", ";") for k, v in r.items()})

    print(f"страниц: {stats['pages']}, записей: {stats['records']}, уникальных МНН: {len(rows_out)} → {csv_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
