#!/usr/bin/env python3
"""
Dorukhona - Weekly medicines database update script.
Collects medicines from open sources and writes scripts/medicines_db.json.
Run manually: python3 scripts/weekly_update.py
Run automatically: GitHub Actions every Monday (see .github/workflows/weekly-update.yml)

TODO (backend stage):
  - Connect real open registries (GR LS, RxNorm/OpenFDA, Tajikistan registry)
  - Deduplicate by barcode / active ingredient
  - Fill name_tg / name_ru fields
  - Upsert into Supabase via REST API
"""
import json, datetime, pathlib

OUT = pathlib.Path(__file__).parent / "medicines_db.json"

# Demo seed - in production this is replaced by real parsers
DEMO = [
    {"barcode": "4600000000011", "name_tg": "Парацетамол", "name_ru": "Парацетамол",
     "active_tg": "Парацетамол", "active_ru": "Парацетамол", "analog_group": "paracetamol"},
    {"barcode": "4600000000028", "name_tg": "Ибупрофен", "name_ru": "Ибупрофен",
     "active_tg": "Ибупрофен", "active_ru": "Ибупрофен", "analog_group": "ibuprofen"},
]

def main():
    data = {"updated_at": datetime.datetime.utcnow().isoformat() + "Z", "medicines": DEMO}
    OUT.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Updated {OUT} with {len(DEMO)} medicines at {data['updated_at']}")

if __name__ == "__main__":
    main()
