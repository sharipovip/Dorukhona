"""
Проверки нормализатора заголовков.

Главный риск, который они закрывают: файл реестра от Минздрава приходит
с русскими колонками, пайплайн их не узнаёт и молча собирает пустой каталог.
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from pipeline import clean_header  # noqa: E402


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
