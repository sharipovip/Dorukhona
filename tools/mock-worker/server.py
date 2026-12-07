#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Дорухона — локальный мок шлюза (вместо Cloudflare Worker).

Зачем: пока Worker не задеплоен (домена нет, API_BASE_URL пустой),
приложение всё равно должно работать и синхронизироваться.
Этот сервер повторяет контракт Worker'а, чтобы Android-код не менялся
при переходе на настоящий шлюз.

Эндпоинты:
  GET  /health                          — проверка живости
  GET  /v1/catalog/manifest             — что качать телефону (версия, дельта, снапшот)
  GET  /v1/catalog/file/<name>          — файл снапшота/дельты из tools/catalog/build
  POST /v1/sync/push                    — приём операций с устройства (идемпотентно)
  GET  /v1/sync/pull?since=<iso>        — дельта изменений для устройства
  GET  /v1/reference/pharmacies         — минимальный справочник для входа

Запуск:
  python3 tools/mock-worker/server.py --port 8787
  curl http://localhost:8787/health
  curl http://localhost:8787/v1/catalog/manifest

Из Android-эмулятора хост ноутбука = 10.0.2.2:
  API_BASE_URL=http://10.0.2.2:8787
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import os
import threading
import uuid
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

ROOT = Path(__file__).resolve().parents[2]


def catalog_id(prefix: str, key: str) -> str:
    """Точно как в SQL (fn_catalog_id) и в pipeline.py: md5(prefix || key) -> uuid."""
    return str(uuid.UUID(hashlib.md5((prefix + key).encode("utf-8")).hexdigest()))


def external_key(registry_number: str) -> str:
    return hashlib.sha1(registry_number.strip().lower().encode("utf-8")).hexdigest()[:20]
CATALOG_DIR = Path(os.environ.get("CATALOG_DIR", ROOT / "tools" / "catalog" / "artifacts"))
STATE_FILE = Path(__file__).resolve().parent / ".state.json"

# Идемпотентность: реестр уже обработанных client_uuid (как processed_operations в БД)
_lock = threading.Lock()
_processed: dict[str, str] = {}
_ops_log: list[dict] = []


def _load_state() -> None:
    if STATE_FILE.exists():
        try:
            data = json.loads(STATE_FILE.read_text(encoding="utf-8"))
            _processed.update(data.get("processed", {}))
            _ops_log.extend(data.get("ops", []))
            print(f"[mock] восстановлено из .state.json: {len(_processed)} операций")
        except (json.JSONDecodeError, OSError):
            pass


def _save_state() -> None:
    STATE_FILE.write_text(
        json.dumps({"processed": _processed, "ops": _ops_log[-500:]}, ensure_ascii=False),
        encoding="utf-8",
    )


def _catalog_manifest() -> dict:
    manifest_path = CATALOG_DIR / "manifest.json"
    if not manifest_path.exists():
        return {"error": "каталог не собран", "hint": "cd tools/catalog && python3 pipeline.py build"}
    m = json.loads(manifest_path.read_text(encoding="utf-8"))
    return {
        "version": m["version"],
        "built_at": m["built_at"],
        "medicines_count": m["medicines_count"],
        "snapshot": {
            "key": m["files"]["catalog"]["name"],
            "bytes": m["files"]["catalog"]["bytes"],
            "sha256": m["files"]["catalog"]["sha256"],
            "url": f"/v1/catalog/file/{m['files']['catalog']['name']}",
        },
        "sqlite": {
            "key": m["files"]["sqlite"]["name"],
            "bytes": m["files"]["sqlite"]["bytes"],
            "sha256": m["files"]["sqlite"]["sha256"],
            "url": f"/v1/catalog/file/{m['files']['sqlite']['name']}",
        },
        "delta": {
            "from_version": (m.get("delta") or {}).get("from_version"),
            "key": (m.get("delta") or {}).get("name"),
            "ops": (m.get("delta") or {}).get("ops", 0),
            "bytes": (m.get("delta") or {}).get("bytes", 0),
            "sha256": (m.get("delta") or {}).get("sha256"),
            "url": f"/v1/catalog/file/{(m.get('delta') or {}).get('name')}" if m.get("delta") else None,
        },
    }


def _pull_payload(since: str | None) -> dict:
    """Демо-дельта: три позиции остатков, «изменённые» за последние сутки."""
    now = datetime.now(timezone.utc)
    base = now - timedelta(hours=6 if not since else 1)
    rows = [
        {"id": "0b000000-0000-0000-0000-000000000001", "medicine_key": "TJ-0001-2024",
         "name_tg": "Парасетамол 500 мг №20", "name_ru": "Парацетамол 500 мг №20",
         "quantity": 100, "purchase_price": 10.0, "retail_price": 15.0, "min_threshold": 20,
         "nearest_expiry": (base + timedelta(days=180)).date().isoformat(),
         "server_updated_at": base.isoformat()},
        {"id": "0b000000-0000-0000-0000-000000000002", "medicine_key": "TJ-0010-2024",
         "name_tg": "Ибупрофен 400 мг №20", "name_ru": "Ибупрофен 400 мг №20",
         "quantity": 6, "purchase_price": 14.0, "retail_price": 22.0, "min_threshold": 10,
         "nearest_expiry": (base + timedelta(days=120)).date().isoformat(),
         "server_updated_at": (base + timedelta(minutes=5)).isoformat()},
        {"id": "0b000000-0000-0000-0000-000000000003", "medicine_key": "TJ-0020-2024",
         "name_tg": "Амоксициллин 500 мг №20", "name_ru": "Амоксициллин 500 мг №20",
         "quantity": 0, "purchase_price": 20.0, "retail_price": 32.0, "min_threshold": 5,
         "nearest_expiry": None,
         "server_updated_at": (base + timedelta(minutes=9)).isoformat()},
    ]
    for row in rows:
        # то же, что делает сервер: medicine_id = md5('med:' || sha1(lower(reg))[:20])
        row["medicine_id"] = catalog_id("med:", external_key(row["medicine_key"]))

    return {
        "since": since,
        "server_time": now.isoformat(),
        "cursor": {"offset": len(rows), "has_more": False},
        "tables": {
            "inventory": rows,
            "batches": [{
                "id": "0c000000-0000-0000-0000-000000000001",
                "medicine_id": rows[0]["medicine_id"],
                "batch_number": "MOCK-1",
                "expiry_date": (base + timedelta(days=180)).date().isoformat(),
                "quantity": 100,
                "purchase_price": 10.0,
                "retail_price": 15.0,
                "server_updated_at": base.isoformat(),
            }],
            "medicines": [],
        },
    }


class Handler(BaseHTTPRequestHandler):
    server_version = "DorukhonaMock/1.0"
    api_key_required = "local-dev"

    # ---------------------------------------------------------------- helpers
    def _json(self, code: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False, indent=2).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "*")
        self.send_header("Access-Control-Allow-Methods", "GET,POST,OPTIONS")
        self.end_headers()
        self.wfile.write(body)

    def _bytes(self, code: int, body: bytes, ctype: str) -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self) -> bool:
        if not self.api_key_required:
            return True
        key = self.headers.get("apikey") or self.headers.get("x-api-key")
        # The real gateway uses a Supabase Bearer token. The local mock does not
        # validate JWTs, but accepting a non-empty bearer header keeps the HTTP
        # contract compatible without pretending to provide production auth.
        bearer = self.headers.get("Authorization", "")
        bearer_parts = bearer.split(None, 1)
        has_bearer = len(bearer_parts) == 2 and bearer_parts[0].lower() == "bearer" and bool(bearer_parts[1].strip())
        return key == self.api_key_required or has_bearer

    def log_message(self, fmt: str, *args) -> None:  # компактный лог
        print(f"[mock] {self.address_string()} {fmt % args}")

    # ---------------------------------------------------------------- routes
    def do_OPTIONS(self) -> None:  # noqa: N802
        self._json(204, {})

    def do_GET(self) -> None:  # noqa: N802
        url = urlparse(self.path)
        path = url.path

        if path == "/health":
            self._json(200, {
                "status": "ok",
                "service": "dorukhona-mock-worker",
                "time": datetime.now(timezone.utc).isoformat(),
                "catalog_built": (CATALOG_DIR / "manifest.json").exists(),
                "processed_ops": len(_processed),
            })
            return

        if path == "/v1/catalog/manifest":
            manifest = _catalog_manifest()
            self._json(200 if "error" not in manifest else 503, manifest)
            return

        if path.startswith("/v1/catalog/file/"):
            name = path.rsplit("/", 1)[-1]
            file_path = CATALOG_DIR / name
            if not file_path.exists() or "/" in name:
                self._json(404, {"error": "file not found", "name": name})
                return
            ctype = "application/gzip" if name.endswith(".gz") else "application/json"
            self._bytes(200, file_path.read_bytes(), ctype)
            return

        if not self._authorized():
            self._json(401, {"error": "unauthorized", "hint": "передай заголовок Authorization: Bearer ..."})
            return

        if path == "/v1/sync/pull":
            qs = parse_qs(url.query)
            cursor = qs.get("cursor", qs.get("since", [None]))[0]
            self._json(200, _pull_payload(cursor))
            return

        if path == "/v1/reference/pharmacies":
            self._json(200, {"pharmacies": [
                {"id": "00000000-0000-0000-0000-0000000000b1",
                 "name_tg": "Дорухона №1 (Хуҷанд)", "name_ru": "Аптека №1 (Худжанд)"},
                {"id": "00000000-0000-0000-0000-0000000000b2",
                 "name_tg": "Дорухона №2 (Бӯстон)", "name_ru": "Аптека №2 (Бустон)"},
            ]})
            return

        self._json(404, {"error": "not found", "path": path})

    def do_POST(self) -> None:  # noqa: N802
        path = urlparse(self.path).path
        if not self._authorized():
            self._json(401, {"error": "unauthorized"})
            return

        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            body = json.loads(raw or b"{}")
        except json.JSONDecodeError:
            self._json(400, {"error": "invalid json"})
            return

        if path == "/v1/sync/push":
            self._handle_push(body)
            return

        self._json(404, {"error": "not found", "path": path})

    def _handle_push(self, body: dict) -> None:
        device = body.get("device_id", "unknown")
        ops = body.get("ops") or []
        applied, duplicates, rejected = [], [], []

        with _lock:
            for op in ops:
                client_uuid = op.get("client_uuid") or str(uuid.uuid4())
                op_type = op.get("type", "unknown")

                if client_uuid in _processed:
                    duplicates.append({"client_uuid": client_uuid, "note": "уже применено ранее"})
                    continue

                # простая валидация контракта
                if op_type == "sale":
                    items = (op.get("payload") or {}).get("items") or []
                    if not items:
                        rejected.append({"client_uuid": client_uuid, "reason": "sale без позиций"})
                        continue
                    for it in items:
                        qty = it.get("quantity", it.get("qty", 0))
                        if float(qty) <= 0:
                            rejected.append({"client_uuid": client_uuid, "reason": "qty <= 0"})
                            break
                    else:
                        _processed[client_uuid] = op_type
                        _ops_log.append({"device": device, "op": op, "at": datetime.now(timezone.utc).isoformat()})
                        applied.append({"client_uuid": client_uuid, "server_id": str(uuid.uuid4())})
                    continue

                _processed[client_uuid] = op_type
                _ops_log.append({"device": device, "op": op, "at": datetime.now(timezone.utc).isoformat()})
                applied.append({"client_uuid": client_uuid, "server_id": str(uuid.uuid4())})

            _save_state()

        self._json(200, {
            "device_id": device,
            "server_time": datetime.now(timezone.utc).isoformat(),
            "applied": applied,
            "duplicates": duplicates,
            "rejected": rejected,
            "summary": {"sent": len(ops), "applied": len(applied),
                        "duplicates": len(duplicates), "rejected": len(rejected)},
        })


def main() -> None:
    parser = argparse.ArgumentParser(description="Локальный мок шлюза Дорухона")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--api-key", default="local-dev", help="значение заголовка apikey ('' = без проверки)")
    args = parser.parse_args()

    Handler.api_key_required = args.api_key
    _load_state()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"[mock] Дорухона mock worker слушает http://{args.host}:{args.port}")
    print(f"[mock] из Android-эмулятора: http://10.0.2.2:{args.port}")
    print(f"[mock] каталог: {CATALOG_DIR} (собери: python3 tools/catalog/pipeline.py build)")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[mock] остановлен")


if __name__ == "__main__":
    main()
