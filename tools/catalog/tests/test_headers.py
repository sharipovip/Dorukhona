"""
Проверки нормализатора заголовков.

Главный риск, который они закрывают: файл реестра от Минздрава приходит
с русскими колонками, пайплайн их не узнаёт и молча собирает пустой каталог.
"""
import sqlite3
import sys
from dataclasses import asdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from pipeline import (  # noqa: E402
    MEDICINE_EXPORT_COLUMNS,
    AnalogGroup,
    MedicineRecord,
    build_sqlite,
    clean_header,
    load_rxnorm_atc,
)
import tempfile


def test_russian_names():
    assert clean_header("Наименование") == "name_ru"
    assert clean_header("МНН") == "active_ingredient_ru"
    assert clean_header("Штрихкод") == "barcode"
    assert clean_header("Дозировка") == "dosage"
    assert clean_header("Производитель") == "manufacturer"
    assert clean_header("Форма выпуска") == "dosage_form_ru"
    assert clean_header("Код АТХ") == "atc_code"
    assert clean_header("Регистрационный номер") == "registry_number"


def test_case_and_spaces():
    assert clean_header("  наименование  ") == "name_ru"
    assert clean_header("Форма   выпуска") == "dosage_form_ru"


def test_tajik_letters():
    assert clean_header("Номи тоҷикӣ") == "name_tg"
    assert clean_header("Моддаи фаъол") == "active_ingredient_tg"


def test_own_format_unchanged():
    # наш собственный формат не должен ломаться
    for col in ["name_tg", "name_ru", "active_ingredient_tg", "active_ingredient_ru",
                "dosage", "dosage_form_ru", "dosage_form_tg", "manufacturer",
                "country", "barcode", "registry_number", "atc_code", "unit",
                "is_prescription"]:
        assert clean_header(col) == col, f"сломался собственный столбец {col}"


def test_unknown_passes_through():
    assert clean_header("какая_то_колонка") == "какая_то_колонка"
    assert clean_header("") == ""


def test_rxnorm_atc_entries_are_reference_only():
    import csv
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "rxnorm_atc.csv"
        with path.open("w", encoding="utf-8", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=["name_ru", "name_en", "atc_code"])
            writer.writeheader()
            writer.writerow({"name_ru": "Тестовый препарат", "name_en": "test medicine", "atc_code": "A01AB01"})
            writer.writerow({"name_ru": "Некорректный код", "name_en": "bad", "atc_code": "NOT-ATC"})
        rows = load_rxnorm_atc(path)
        assert len(rows) == 1
        row = rows[0]
        assert row.source == "rxnorm_atc"
        assert row.name_tg == row.name_ru
        assert row.is_prescription and not row.is_otc
        assert not row.is_verified
        assert not row.dosage and not row.dosage_form_ru
        assert row.analog_group_key == "atc:A01AB01"


def test_derived_fields_are_written_to_sqlite_and_publisher_contract():
    """JSON/Room filters must not lose fields at the SQLite/REST boundary."""
    required = {"category_key", "is_otc", "dose_mg"}
    assert required.issubset(MEDICINE_EXPORT_COLUMNS)

    medicine = MedicineRecord(
        source="curated",
        name_tg="Парацетамол 500 мг",
        name_ru="Парацетамол 500 мг",
        active_ingredient_tg="Парацетамол",
        active_ingredient_ru="Парацетамол",
        dosage="500 мг",
        dosage_form_tg="таблетки",
        dosage_form_ru="таблетки",
        analog_group_key="atc:N02BE01",
        is_prescription=False,
        is_verified=True,
    ).finalize()
    group = AnalogGroup(
        key="atc:N02BE01",
        name_tg="Парацетамол",
        name_ru="Парацетамол",
        atc_code="N02BE01",
    ).finalize()

    with tempfile.TemporaryDirectory() as tmp:
        db = Path(tmp) / "catalog.db"
        build_sqlite(db, [medicine.to_row()], [asdict(group)], [], "test")
        with sqlite3.connect(db) as con:
            columns = {row[1] for row in con.execute("PRAGMA table_info(medicines)")}
            assert required.issubset(columns)
            row = con.execute(
                "SELECT category_key, is_otc, dose_mg FROM medicines WHERE id = ?",
                (medicine.id,),
            ).fetchone()
        assert row == ("pain", 1, 500.0)


if __name__ == "__main__":
    tests = [v for k, v in sorted(globals().items()) if k.startswith("test_")]
    failed = 0
    for t in tests:
        try:
            t()
            print(f"  ✅ {t.__name__}")
        except AssertionError as e:
            failed += 1
            print(f"  ❌ {t.__name__}: {e}")
    print(f"\n{len(tests) - failed}/{len(tests)} прошло")
    sys.exit(1 if failed else 0)
