"""
Проверки нормализатора заголовков.

Главный риск, который они закрывают: файл реестра от Минздрава приходит
с русскими колонками, пайплайн их не узнаёт и молча собирает пустой каталог.
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from pipeline import clean_header, load_rxnorm_atc  # noqa: E402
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
