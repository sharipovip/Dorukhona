/**
 * Дорухона — Cloudflare Worker (продакшн-шлюз к Supabase).
 *
 * Зачем он есть:
 *  - телефоны НИКОГДА не ходят в Supabase напрямую (service_role лежит только здесь);
 *  - манифест каталога кэшируется на edge (5 минут) — 100 000 телефонов не будят базу;
 *  - файлы каталога (снапшот/дельта) раздаются из приватного бакета `snapshots`
 *    через подписанный доступ только по актуальным ключам — бакет наружу закрыт;
 *  - /v1/sync/push идемпотентен по processed_operations.client_uuid
 *    (повтор при ретрае не задваивает чеки).
 *
 * Контракт идентичен tools/mock-worker/server.py — приложение его не различает.
 *
 * Переменные и секреты (wrangler.toml + wrangler secret put ...):
 *   SUPABASE_URL               — например https://xxxx.supabase.co   (var)
 *   SUPABASE_SERVICE_ROLE_KEY  — sb_secret_... / service_role JWT     (secret)
 */

const MANIFEST_CACHE_SECONDS = 300;      // 5 минут на edge
const DELTA_FILE_CACHE_SECONDS = 86400;  // файлы адресуются версией — кэшируем сутки
const PULL_LIMIT = 500;

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const FILE_RE = /^[A-Za-z0-9._-]{1,160}$/;

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const path = url.pathname;

    try {
      if (path === "/health" && request.method === "GET") {
        return json({ status: "ok", service: "dorukhona-worker", time: new Date().toISOString() });
      }
      if (path === "/v1/catalog/manifest" && request.method === "GET") {
        return handleManifest(request, env, ctx);
      }
      if (path.startsWith("/v1/catalog/file/") && request.method === "GET") {
        return handleCatalogFile(path.substring("/v1/catalog/file/".length), url.origin, env);
      }
      if (path === "/v1/sync/push" && request.method === "POST") {
        return handlePush(request, env);
      }
      if (path === "/v1/sync/pull" && request.method === "GET") {
        return handlePull(url, env);
      }
      if (path === "/v1/reference/pharmacies" && request.method === "GET") {
        return handlePharmacies(env);
      }
      return json({ error: "not found", path }, 404);
    } catch (err) {
      // Шлюз не должен отдавать stack trace наружу — только суть ошибки.
      return json({ error: "internal error", message: String(err && err.message || err).slice(0, 300) }, 500);
    }
  },
};

// ------------------------------------------------------------------ helpers
function json(payload, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", ...extraHeaders },
  });
}

function supaHeaders(env, extra = {}) {
  return {
    apikey: env.SUPABASE_SERVICE_ROLE_KEY,
    Authorization: `Bearer ${env.SUPABASE_SERVICE_ROLE_KEY}`,
    ...extra,
  };
}

async function supaFetch(env, path, init = {}) {
  const res = await fetch(`${env.SUPABASE_URL}${path}`, {
    ...init,
    headers: supaHeaders(env, init.headers),
  });
  return res;
}

/** rpc → JSON. Бросает понятную ошибку при 4xx/5xx. */
async function supaRpc(env, fn, body = {}) {
  const res = await supaFetch(env, `/rest/v1/rpc/${fn}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`rpc ${fn} → HTTP ${res.status}: ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : null;
}

/** PostgREST таблица: list/insert/upsert. */
async function supaTable(env, table, { method = "GET", query = "", body, prefer, headers = {} } = {}) {
  const res = await supaFetch(env, `/rest/v1/${table}${query ? `?${query}` : ""}`, {
    method,
    headers: {
      ...(body ? { "Content-Type": "application/json" } : {}),
      ...(prefer ? { Prefer: prefer } : {}),
      ...headers,
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`${method} ${table} → HTTP ${res.status}: ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : null;
}

// ------------------------------------------------- каталог (manifest + файлы)
function cacheKeyFor(request) {
  const url = new URL(request.url);
  return new Request(`https://catalog.cache.internal${url.pathname}`, { method: "GET" });
}

async function getManifest(env) {
  const raw = await supaRpc(env, "fn_catalog_manifest", {});
  if (!raw || !raw.version) return null;
  return raw; // {version, built_at, medicines_count, snapshot:{key,bytes,sha256}, delta:{...}, previous_version}
}

function manifestForApp(origin, raw) {
  const file = (f) =>
    f && f.key
      ? { key: f.key, bytes: Number(f.bytes || 0), sha256: f.sha256 || null, url: `${origin}/v1/catalog/file/${f.key}` }
      : null;
  return {
    version: raw.version,
    built_at: raw.built_at,
    medicines_count: raw.medicines_count ?? 0,
    snapshot: file(raw.snapshot),
    delta: raw.delta && raw.delta.key ? { from_version: raw.delta.from_version ?? null, ops: 0, ...file(raw.delta) } : null,
  };
}

async function handleManifest(request, env, ctx) {
  const cache = caches.default;
  const key = cacheKeyFor(request);
  const hit = await cache.match(key);
  if (hit) {
    const res = new Response(hit.body, hit);
    res.headers.set("x-cache", "HIT");
    return res;
  }
  const raw = await getManifest(env);
  if (!raw) return json({ error: "catalog not published yet" }, 503);
  const payload = manifestForApp(new URL(request.url).origin, raw);
  const res = json(payload, 200, { "Cache-Control": `public, max-age=${MANIFEST_CACHE_SECONDS}`, "x-cache": "MISS" });
  ctx.waitUntil(cache.put(key, res.clone()));
  return res;
}

async function handleCatalogFile(name, origin, env) {
  if (!FILE_RE.test(name)) return json({ error: "bad file name" }, 400);
  // Отдаём ТОЛЬКО актуальные опубликованные ключи — приватность бакета сохраняется.
  const raw = await getManifest(env);
  const allowed = new Set();
  if (raw?.snapshot?.key) allowed.add(raw.snapshot.key);
  if (raw?.delta?.key) allowed.add(raw.delta.key);
  if (!allowed.has(name)) return json({ error: "file not found" }, 404);

  const res = await supaFetch(env, `/storage/v1/object/snapshots/${encodeURIComponent(name)}`, {
    method: "GET",
  });
  if (!res.ok) return json({ error: "file not found", status: res.status }, 404);
  return new Response(res.body, {
    status: 200,
    headers: {
      "Content-Type": name.endsWith(".gz") ? "application/gzip" : "application/octet-stream",
      "Cache-Control": `public, max-age=${DELTA_FILE_CACHE_SECONDS}`,
    },
  });
}

// ------------------------------------------------------------- synchronisation
const isNum = (v) => v !== null && v !== undefined && v !== "" && Number.isFinite(Number(String(v).replace(",", ".")));
const num = (v) => Number(String(v).replace(",", "."));

function validateRowId(v) {
  return typeof v === "string" && UUID_RE.test(v) ? v : null;
}

async function handlePush(request, env) {
  const body = await request.json().catch(() => null);
  if (!body || !Array.isArray(body.ops)) return json({ error: "invalid body: expected {ops: []}" }, 400);

  const deviceId = typeof body.device_id === "string" ? body.device_id.slice(0, 64) : "unknown";
  const applied = [], duplicates = [], rejected = [];

  // один запрос вместо N: кто уже обработан
  const candidates = body.ops
    .map((op) => op && op.client_uuid)
    .filter((id) => typeof id === "string" && UUID_RE.test(id));
  let processedSet = new Set();
  if (candidates.length > 0) {
    const rows = await supaTable(
      env,
      "processed_operations",
      { query: `select=client_uuid&client_uuid=in.(${candidates.join(",")})` },
    );
    processedSet = new Set((rows || []).map((r) => r.client_uuid));
  }

  for (const op of body.ops) {
    const clientUuid = op && op.client_uuid;
    const opType = op && op.type;
    if (typeof clientUuid !== "string" || !UUID_RE.test(clientUuid)) {
      rejected.push({ client_uuid: String(clientUuid || "unknown"), reason: "нет валидного client_uuid" });
      continue;
    }
    if (processedSet.has(clientUuid)) {
      duplicates.push({ client_uuid: clientUuid, note: "уже применено" });
      continue;
    }

    try {
      const pharmacyId = await applyOperation(env, opType, clientUuid, op.payload || {}, deviceId);
      await supaTable(env, "processed_operations", {
        method: "POST",
        body: { client_uuid: clientUuid, op_type: opType || "unknown", pharmacy_id: pharmacyId, device_uuid: deviceId },
        prefer: "resolution=ignore-duplicates,return=minimal",
      });
      processedSet.add(clientUuid);
      applied.push({ client_uuid: clientUuid, server_id: clientUuid });
    } catch (err) {
      rejected.push({ client_uuid: clientUuid, reason: String(err && err.message || err).slice(0, 200) });
    }
  }

  return json({
    server_time: new Date().toISOString(),
    applied,
    duplicates,
    rejected,
    summary: { sent: body.ops.length, applied: applied.length, duplicates: duplicates.length, rejected: rejected.length },
  });
}

/** Применяет одну операцию. Возвращает pharmacy_id (для processed_operations). */
async function applyOperation(env, opType, clientUuid, payload, deviceId) {
  switch (opType) {
    case "sale":
      return applySale(env, clientUuid, payload, deviceId);
    case "stock_receipt":
      return applyMovement(env, clientUuid, payload, "receipt");
    case "write_off":
      return applyMovement(env, clientUuid, payload, "write_off");
    case "stocktake":
      return applyMovement(env, clientUuid, payload, "stocktake");
    case "sale_return":
      return applySaleReturn(env, clientUuid, payload, deviceId);
    case "staff_upsert":
      return applyStaffUpsert(env, payload);
    default:
      throw new Error(`неизвестный тип операции: ${opType}`);
  }
}

function payloadPharmacy(payload) {
  const p = payload && (payload.pharmacy_id || (payload.sale && payload.sale.pharmacy_id));
  return typeof p === "string" && UUID_RE.test(p) ? p : null;
}

function mapSaleHead(payloadSale, clientUuid, deviceId, saleId) {
  const total = num(payloadSale.total_amount);
  const discount = num(payloadSale.discount_amount ?? 0);
  const subtotal = isNum(payloadSale.subtotal) ? num(payloadSale.subtotal) : total + discount;
  if (![total, discount, subtotal].every(Number.isFinite)) throw new Error("нечисловые суммы в чеке");
  const row = {
    id: saleId,
    client_uuid: clientUuid,
    pharmacy_id: payloadSale.pharmacy_id,
    cashier_id: payloadSale.cashier_id,
    shift_id: payloadSale.shift_id ?? null,
    receipt_no: payloadSale.receipt_no ?? null,
    subtotal,
    total_discount: discount,
    total_amount: total,
    payment_method: String(payloadSale.payment_method || "cash").toLowerCase(),
    occurred_at: payloadSale.occurred_at,
    device_uuid: payloadSale.device_id ?? deviceId,
  };
  if (!row.pharmacy_id || !row.cashier_id || !row.occurred_at) throw new Error("в чеке нет pharmacy_id/cashier_id/occurred_at");
  if (!UUID_RE.test(row.pharmacy_id)) throw new Error("pharmacy_id не uuid");
  return row;
}

async function applySale(env, clientUuid, payload, deviceId) {
  const head = payload.sale;
  const items = Array.isArray(payload.items) ? payload.items : [];
  if (!head || items.length === 0) throw new Error("sale без позиций");
  for (const it of items) {
    if (!it || !isNum(it.quantity) || num(it.quantity) <= 0) throw new Error("qty <= 0");
    if (!isNum(it.price_at_sale)) throw new Error("нет цены в позиции");
  }

  const saleId = validateRowId(head.id) || crypto.randomUUID();
  const row = mapSaleHead(head, clientUuid, deviceId, saleId);

  await supaTable(env, "sales", { method: "POST", body: row, prefer: "resolution=merge-duplicates,return=minimal" });

  const itemRows = items.map((it) => ({
    id: validateRowId(it.id) || crypto.randomUUID(),
    sale_id: saleId,
    pharmacy_id: row.pharmacy_id,
    occurred_at: row.occurred_at,
    medicine_id: it.medicine_id,
    medicine_name: String(it.medicine_name || it.medicine_id || "").slice(0, 220),
    quantity: num(it.quantity),
    price_at_sale: num(it.price_at_sale),
    purchase_price: isNum(it.purchase_price) ? num(it.purchase_price) : 0,
    discount: isNum(it.discount) ? num(it.discount) : 0,
  }));
  await supaTable(env, "sale_items", { method: "POST", body: itemRows, prefer: "resolution=merge-duplicates,return=minimal" });

  // продажа уменьшает остаток: отрицательное движение той же партией
  const movementRows = itemRows.map((it) => ({
    client_uuid: clientUuid,
    pharmacy_id: it.pharmacy_id,
    medicine_id: it.medicine_id,
    movement_type: "sale",
    qty_delta: -it.quantity,
    unit_cost: it.purchase_price,
    retail_price: it.price_at_sale,
    ref_type: "sale",
    reason: "продажа",
    device_uuid: deviceId,
  }));
  await supaTable(env, "stock_movements", { method: "POST", body: movementRows, prefer: "return=minimal" });

  return row.pharmacy_id;
}

async function applyMovement(env, clientUuid, payload, movementType) {
  const pharmacyId = payloadPharmacy(payload);
  if (!pharmacyId || !payload.medicine_id) throw new Error("нет pharmacy_id / medicine_id");
  if (!isNum(payload.quantity_delta)) throw new Error("нет quantity_delta");

  const row = {
    client_uuid: clientUuid,
    pharmacy_id: pharmacyId,
    medicine_id: payload.medicine_id,
    movement_type: movementType,
    qty_delta: num(payload.quantity_delta),
    unit_cost: isNum(payload.purchase_price) ? num(payload.purchase_price) : null,
    retail_price: isNum(payload.retail_price) ? num(payload.retail_price) : null,
    ref_type: "sync",
    reason: payload.reason ? String(payload.reason).slice(0, 200) : null,
  };
  if (row.qty_delta === 0) throw new Error("quantity_delta = 0");
  await supaTable(env, "stock_movements", { method: "POST", body: row, prefer: "return=minimal" });
  return pharmacyId;
}

async function applySaleReturn(env, clientUuid, payload, deviceId) {
  const pharmacyId = payloadPharmacy(payload);
  if (!pharmacyId || !payload.return_id) throw new Error("нет pharmacy_id / return_id");
  const items = Array.isArray(payload.items) ? payload.items : [];
  if (items.length === 0) throw new Error("return без позиций");

  const returnRow = {
    id: payload.return_id,
    client_uuid: payload.return_id,
    sale_id: payload.sale_id ?? null,
    pharmacy_id: pharmacyId,
    cashier_id: payload.cashier_id ?? null,
    shift_id: payload.shift_id ?? null,
    total_amount: isNum(payload.total_amount) ? num(payload.total_amount) : 0,
    payment_method: String(payload.payment_method || "cash").toLowerCase(),
    reason: payload.reason ? String(payload.reason).slice(0, 300) : null,
    device_uuid: deviceId,
    occurred_at: payload.occurred_at || new Date().toISOString(),
  };
  if (!UUID_RE.test(returnRow.id)) throw new Error("return_id не uuid");
  await supaTable(env, "sale_returns", { method: "POST", body: returnRow, prefer: "resolution=merge-duplicates,return=minimal" });

  const itemRows = items.map((it) => ({
    return_id: returnRow.id,
    pharmacy_id: pharmacyId,
    medicine_id: it.medicine_id,
    quantity: isNum(it.quantity) ? num(it.quantity) : 0,
    price_at_sale: isNum(it.price_at_sale) ? num(it.price_at_sale) : 0,
  }));
  for (const r of itemRows) if (r.quantity <= 0) throw new Error("qty <= 0 в возврате");
  await supaTable(env, "sale_return_items", { method: "POST", body: itemRows, prefer: "return=minimal" });

  const movementRows = itemRows.map((it) => ({
    client_uuid: clientUuid,
    pharmacy_id: pharmacyId,
    medicine_id: it.medicine_id,
    movement_type: "return",
    qty_delta: it.quantity,
    ref_type: "return",
    ref_id: returnRow.id,
    reason: "возврат покупателя",
    device_uuid: deviceId,
  }));
  await supaTable(env, "stock_movements", { method: "POST", body: movementRows, prefer: "return=minimal" });

  return pharmacyId;
}

async function applyStaffUpsert(env, payload) {
  const pharmacyId = payloadPharmacy(payload);
  if (!payload.user_id || !payload.org_id || !payload.full_name) throw new Error("staff_upsert: нужны user_id, org_id, full_name");
  const row = {
    id: validateRowId(payload.id) || crypto.randomUUID(),
    user_id: payload.user_id,
    org_id: payload.org_id,
    pharmacy_id: pharmacyId ?? payload.pharmacy_id ?? null,
    full_name: String(payload.full_name).slice(0, 160),
    role: String(payload.role || "cashier").toLowerCase(),
  };
  await supaTable(env, "staff_profiles", {
    method: "POST",
    body: row,
    prefer: "resolution=merge-duplicates,return=minimal",
  });
  return pharmacyId;
}

async function handlePull(url, env) {
  const since = url.searchParams.get("since");
  const pharmacyId = url.searchParams.get("pharmacy_id");
  if (!pharmacyId || !UUID_RE.test(pharmacyId)) {
    return json({ error: "pharmacy_id query parameter is required (uuid)" }, 400);
  }
  const sinceFilter = since && !Number.isNaN(Date.parse(since)) ? since : "1970-01-01T00:00:00Z";
  const query =
    `select=id,medicine_id,quantity,retail_price,purchase_price,min_threshold,server_updated_at` +
    `&pharmacy_id=eq.${pharmacyId}` +
    `&server_updated_at=gt.${encodeURIComponent(sinceFilter)}` +
    `&order=server_updated_at.asc&limit=${PULL_LIMIT}`;
  const rows = (await supaTable(env, "inventory", { query })) || [];

  const inventory = rows.map((r) => ({
    id: r.id,
    medicine_id: r.medicine_id,
    quantity: r.quantity,
    retail_price: r.retail_price,
    purchase_price: r.purchase_price,
    min_threshold: r.min_threshold,
    server_updated_at: r.server_updated_at,
  }));

  return json({
    since: sinceFilter,
    server_time: new Date().toISOString(),
    cursor: { offset: inventory.length, has_more: inventory.length === PULL_LIMIT },
    tables: { inventory },
  });
}

/** Публичный минимум для экрана входа (не секреты). */
async function handlePharmacies(env) {
  const rows = await supaTable(env, "pharmacies", {
    query: "select=id,name&is_active=eq.true&order=name.asc&limit=200",
  });
  return json({ pharmacies: rows || [] }, 200, { "Cache-Control": "public, max-age=60" });
}
