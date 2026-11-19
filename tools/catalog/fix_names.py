#!/usr/bin/env python3
"""
Названия препаратов: восстановить «ц» там, где при извлечении PDF/переводе
получилось «с» или «тс».

Правило из практики аптек Таджикистана: **названия препаратов не переводят**.
На упаковке написано «Парацетамол», а не «Парасетамол», и покупатель ищет
именно так. Переводится интерфейс («Дору», «Фурӯш», «Анбор»), а МНН
остаётся в русской/международной орфографии.

Скрипт идемпотентный: повторный запуск ничего не меняет.

    python3 tools/catalog/fix_names.py            # починить файлы
    python3 tools/catalog/fix_names.py --check    # только показать
"""
from __future__ import annotations

import csv
import sys
from pathlib import Path

INCOMING = Path(__file__).parent / "data" / "incoming"
FILES = ("tj_moh.csv", "who_eml.csv", "curated_common.csv")

# Явные замены: там, где таджикская форма и русская отличаются не одной буквой.
EXPLICIT: tuple[tuple[str, str], ...] = (
    ("асетилсалисил", "ацетилсалицил"),
    ("Асетилсалисил", "Ацетилсалицил"),
    ("салисилӣ", "салицилӣ"),
    ("салисили", "салицили"),
    ("Тобрамисини", "Тобрамицини"),
    ("Тобрамисин", "Тобрамицин"),
    ("Парасетамол", "Парацетамол"),
    ("Асетазоламид", "Ацетазоламид"),
    ("Амфотерисин", "Амфотерицин"),
    ("Кларитромисин", "Кларитромицин"),
    ("Клиндамисин", "Клиндамицин"),
    ("Эмтриситабин", "Эмтрицитабин"),
    ("Флуситозин", "Флуцитозин"),
    ("Гентамисин", "Гентамицин"),
    ("Окситосин", "Окситоцин"),
    ("Эритромисин", "Эритромицин"),
    ("Сефиксим", "Цефиксим"),
    ("Симетидин", "Циметидин"),
    ("Ситизин", "Цитизин"),
    ("Сиклизин", "Циклизин"),
    ("Сетиризин", "Цетиризин"),
    ("Асикловир", "Ацикловир"),
    ("Сианокобаламин", "Цианокобаламин"),
    ("Суксимер", "Сукцимер"),
    ("Тетрасиклин", "Тетрациклин"),
    ("Ацетилсистеин", "Ацетилцистеин"),
    ("Блеомисин", "Блеомицин"),
    ("Митомисин", "Митомицин"),
    ("Дактиномисин", "Дактиномицин"),
    ("Ситарабин", "Цитарабин"),
    ("Рифамписин", "Рифампицин"),
    ("Гемситобин", "Гемцитабин"),
    ("Тенофоир", "Тенофовир"),
    ("Ацетилсалицил", "Ацетилсалицил"),
)


def tg_from_ru(name_tg: str, name_ru: str) -> str | None:
    """Если tg — это ru с «ц→с», возвращает правильное написание (ru)."""
    if not name_tg or not name_ru or name_tg == name_ru:
        return None
    if name_ru.replace("ц", "с").replace("Ц", "С") == name_tg:
        return name_ru
    return None


def main() -> int:
    check = "--check" in sys.argv
    total = 0
    for file_name in FILES:
        path = INCOMING / file_name
        if not path.exists():
            continue
        rows = list(csv.DictReader(path.open(encoding="utf-8-sig", newline="")))
        fields = list(rows[0].keys())
        changed = 0

        for row in rows:
            for col in ("name_tg", "name_ru", "active_ingredient_tg", "active_ingredient_ru"):
                value = row.get(col) or ""
                new = value
                if col == "name_tg":
                    new = tg_from_ru(value, row.get("name_ru") or "") or value
                for bad, good in EXPLICIT:
                    new = new.replace(bad, good)
                if new != value:
                    print(f"  {file_name}: «{value}» → «{new}»")
                    row[col] = new
                    changed += 1

        if not check and changed:
            with path.open("w", encoding="utf-8-sig", newline="") as fh:
                writer = csv.DictWriter(fh, fieldnames=fields)
                writer.writeheader()
                writer.writerows(rows)
        total += changed
        print(f"{file_name}: заменено {changed}")

    print(f"итого замен: {total}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
