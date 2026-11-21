#!/usr/bin/env python3
"""
Починка национального реестра (data/incoming/tj_moh.csv).

Источник дефектов — извлечение из PDF: «ц» превратилась в «тс», слова
разорваны переносом, у части строк перепутаны колонки (форма попала в
дозировку). Скрипт правит это механически и идемпотентно: повторный запуск
ничего не меняет.

Запуск:
    python3 tools/catalog/fix_registry.py            # починить файл
    python3 tools/catalog/fix_registry.py --check    # только отчёт, без записи
"""
from __future__ import annotations

import csv
import re
import sys
from pathlib import Path

SRC = Path(__file__).parent / "data" / "incoming" / "tj_moh.csv"
REPORT = Path(__file__).parent / "data" / "incoming" / "tj_moh_FIXES.md"

# --- 1. Названия: (name_tg, name_ru, name_en) по ключу name_en -------------
# Ключ — латинское МНН из той же строки: оно в выгрузке не портится.
NAME_FIX: dict[str, tuple[str, str, str]] = {
    "Acetazolamide": ("Асетазоламид", "Ацетазоламид", "Acetazolamide"),
    "Acetylsalicylic Acid": ("Кислотаи асетилсалисилӣ", "Ацетилсалициловая кислота", "Acetylsalicylic acid"),
    "Acidum aminophenylbutyricum": ("Кислотаи аминофенилбутирӣ", "Аминофенилмасляная кислота", "Aminophenylbutyric acid"),
    "AmphotericinB": ("Амфотерисин В", "Амфотерицин В", "Amphotericin B"),
    "Antitetanus immunoglobulin human": ("Иммуноглобулини зидди кузоз", "Иммуноглобулин противостолбнячный", "Antitetanus immunoglobulin"),
    "Clarithromycin": ("Кларитромисин", "Кларитромицин", "Clarithromycin"),
    "Clindamycin": ("Клиндамисин", "Клиндамицин", "Clindamycin"),
    "Coagulation Factor IX": ("Фактори IX лахташавии хун", "Фактор свёртывания крови IX", "Coagulation factor IX"),
    "Coagulation Factor VIII": ("Фактори VIII лахташавии хун", "Фактор свёртывания крови VIII", "Coagulation factor VIII"),
    "Diaethylaminopropyony- laethoxycarbonylamino- phenothiazinum": (
        "Диэтиламинопропионилэтоксикарбониламинофенотиазин",
        "Диэтиламинопропионилэтоксикарбониламинофенотиазин",
        "Diethylaminopropionylethoxycarbonylaminophenothiazine",
    ),
    "Efavirenz+Emtricitabine+Tenofovir": ("Эфавиренз+Эмтриситабин+Тенофовир", "Эфавиренз+Эмтрицитабин+Тенофовир", "Efavirenz+Emtricitabine+Tenofovir"),
    "Etylmethylhydroxypiridinol": ("Этилметилгидроксипиридинол", "Этилметилгидроксипиридинол", "Ethylmethylhydroxypyridinol"),
    "Flucytosine": ("Флуситозин", "Флуцитозин", "Flucytosine"),
    "Gentamicin": ("Гентамисин", "Гентамицин", "Gentamicin"),
    "Oxytocin": ("Окситосин", "Окситоцин", "Oxytocin"),
    "Paracetamol": ("Парасетамол", "Парацетамол", "Paracetamol"),
    "Salicylic acid": ("Кислотаи салисилӣ", "Салициловая кислота", "Salicylic acid"),
    "Tobramycin sulfate": ("Тобрамисини сулфат", "Тобрамицина сульфат", "Tobramycin sulfate"),
    "NRT": ("Никотин (табобати ҷойивазкунанда)", "Никотин (заместительная терапия)", "Nicotine (NRT)"),
    "Tetanus vaccine": ("Ваксинаи зидди кузоз", "Вакцина противостолбнячная", "Tetanus vaccine"),
    "Dextran 40": ("Декстран 40", "Декстран 40", "Dextran 40"),
    "Dextran 70": ("Декстран 70", "Декстран 70", "Dextran 70"),
    "Insulin injection": ("Инсулин (кӯтоҳтаъсир)", "Инсулин короткого действия", "Insulin, short-acting"),
    "Insulin intermediate-acting": ("Инсулин (миёнатаъсир)", "Инсулин средней продолжительности действия", "Insulin, intermediate-acting"),
    "Insulin long-acting": ("Инсулин (дарозтаъсир)", "Инсулин длительного действия", "Insulin, long-acting"),
    "Levonorgestrel- releasingimplant": ("Импланти левоноргестрел", "Левоноргестрел (имплант)", "Levonorgestrel implant"),
    "Oral rehydration salts": ("Омехтаи намакҳо барои регидрататсия", "Соли для пероральной регидратации", "Oral rehydration salts"),
}

# --- 2. Строки, где форма уехала в дозировку (перепутаны колонки) ---------
# name_en -> (dosage_form_tg, dosage_form_ru, dosage)
FORM_FIX: dict[str, tuple[str, str, str]] = {
    "Acidum aminophenylbutyricum": ("ҳаб", "таблетки", "250 мг"),
    "Antitetanus immunoglobulin human": ("тазриқ", "инъекции", ""),
    "Beclometasone": ("ингалятсия", "ингаляция", "50 мкг/воя; 100 мкг"),
    "Benzyl Benzoate": ("лосьон", "лосьон", "25%"),
    "Calamine": ("лосьон", "лосьон", ""),
    "Coagulation Factor IX": ("хокаи тазриқӣ", "порошок для инъекций", "1000 ВБ"),
    "Coagulation Factor VIII": ("хокаи тазриқӣ", "порошок для инъекций", "1000 ВБ"),
    "Ferrous salt+Folic acid": ("ҳаб", "таблетки", "60 мг оҳан + 400 мкг туршии фолӣ"),
    "Ipratropium bromide": ("ингалятсия", "ингаляция", "0,02 мг/воя"),
    "Levonorgestrel- releasingimplant": ("имплант", "имплант", "2 меҳвардор"),
    "Oxygen": ("газ", "газ", "барои табобати оксигенӣ"),
    "Water for injection": ("маҳлул барои тазриқ", "раствор для инъекций", "2 мл; 5 мл; 10 мл"),
}

# --- 3. Косметика текста --------------------------------------------------
DOSAGE_TYPO = [
    (r"\bҲ\s+абҳо\b", "Ҳабҳо"),
    (r"\bҲ\s+аб\b", "Ҳаб"),
    (r"\bТ\s+азриқшуда\b", "Тазриқшуда"),
    (r"\bҲабҳо(\d)", r"Ҳабҳо \1"),
    (r"(\d);(\d)%", r"\1,\2%"),
    (r"(\d)-(мл|мг|г)\b", r"\1 \2"),
    (r"\s{2,}", " "),
]


def clean_dosage(text: str) -> str:
    out = text or ""
    for pat, rep in DOSAGE_TYPO:
        out = re.sub(pat, rep, out)
    return out.strip(" ;,")


def main() -> int:
    check = "--check" in sys.argv
    rows = list(csv.DictReader(SRC.open(encoding="utf-8-sig", newline="")))
    fields = list(rows[0].keys())
    fixes: list[str] = []

    for row in rows:
        en = (row.get("name_en") or "").strip()

        if en in NAME_FIX:
            tg, ru, en_new = NAME_FIX[en]
            if (row["name_tg"], row["name_ru"], row["name_en"]) != (tg, ru, en_new):
                fixes.append(f"название: «{row['name_tg']}» → «{tg}»")
                row["name_tg"], row["name_ru"], row["name_en"] = tg, ru, en_new
                if row.get("active_ingredient_tg"):
                    row["active_ingredient_tg"] = tg
                if row.get("active_ingredient_ru"):
                    row["active_ingredient_ru"] = ru

        if en in FORM_FIX:
            form_tg, form_ru, dosage = FORM_FIX[en]
            if not row["dosage_form_tg"].strip():
                fixes.append(f"форма: «{row['name_tg']}» → {form_tg}")
                row["dosage_form_tg"], row["dosage_form_ru"], row["dosage"] = form_tg, form_ru, dosage

        for col in ("dosage", "dosage_form_tg", "dosage_form_ru"):
            old = row.get(col, "")
            new = clean_dosage(old)
            if new != old:
                fixes.append(f"текст {col}: «{old[:48]}» → «{new[:48]}»")
                row[col] = new

    # 4. Дубли: одинаковое имя — разные препараты. Различаем по name_en.
    seen: dict[str, list[dict]] = {}
    for row in rows:
        seen.setdefault(row["name_tg"], []).append(row)
    for name, group in seen.items():
        if len(group) < 2:
            continue
        for row in group:
            en = row["name_en"]
            if en not in NAME_FIX:  # не получили уникальное имя выше
                fixes.append(f"дубль без различения: «{name}» / {en}")

    if not check:
        with SRC.open("w", encoding="utf-8-sig", newline="") as fh:
            writer = csv.DictWriter(fh, fieldnames=fields)
            writer.writeheader()
            writer.writerows(rows)

        REPORT.write_text(
            "# Починка реестра tj_moh.csv\n\n"
            "Скрипт: `tools/catalog/fix_registry.py`. Дефекты получены при извлечении\n"
            "PDF в CSV: «ц» → «тс», переносы внутри слова, перепутанные колонки.\n\n"
            f"Применено правок: **{len(fixes)}**.\n\n"
            + "\n".join(f"- {f}" for f in fixes) + "\n",
            encoding="utf-8",
        )

    print(f"правок: {len(fixes)}")
    for f in fixes[:400]:
        print("  -", f)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
