/**
 * Дорухона — Cloudflare Worker Edge Gateway (100 000+ пользователей)
 *
 * Маршруты (полностью совместимы с SyncApi.kt в Android):
 *   GET  /health                     — проверка состояния шлюза
 *   GET  /v1/catalog/manifest        — манифест каталога (кэш на CDN 5 минут)
 *   GET  /v1/catalog/file/:name      — сжатый снапшот/дельта каталога (кэш на CDN 7 дней)
 *   POST /v1/sync/push               — идемпотентная пакетная запись операций (чеки, приход, списание, ревизия)
 *   GET  /v1/sync/pull?since=...     — дельта-синхронизация остатков по серверному курсору
 */

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Authorization, apikey, x-api-key",
};

/**
 * Заголовки для Supabase REST.
 *
 * Важно: новые секретные ключи вида sb_secret_… НЕ являются JWT.
 * Их нужно передавать ТОЛЬКО в заголовке `apikey`. Если отправить такой ключ
 * ещё и в `Authorization: Bearer`, Supabase ответит "Invalid JWT" и запрос
 * упадёт с 401. Старый service_role (начинается с eyJ) — наоборот,
 * требует оба заголовка.
 */
function supabaseHeaders(key, extra = {}) {
  const isNewStyle = key.startsWith("sb_");
  const headers = { apikey: key, ...extra };
  if (!isNewStyle) headers.Authorization = `Bearer ${key}`;
  return headers;
}


function jsonResponse(data, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...CORS_HEADERS,
      ...extraHeaders,
    },
  });
}

export default {
  async fetch(request, env, ctx) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    const url = new URL(request.url);
    const path = url.pathname;

    if (path === "/health") {
      return jsonResponse({
        status: "ok",
        service: "dorukhona-cloudflare-gateway",
        edge_cache: true,
        time: new Date().toISOString(),
      });
    }

    // Проверка API-ключа клиента
    const clientKey = request.headers.get("apikey") || request.headers.get("x-api-key") || "";
    if (env.SUPABASE_ANON_KEY && clientKey !== env.SUPABASE_ANON_KEY) {
      return jsonResponse({ error: "unauthorized" }, 401);
    }

    const supabaseUrl = (env.SUPABASE_URL || "").replace(/\/+$/, "");
    const serviceKey = env.SUPABASE_SERVICE_ROLE_KEY || "";
    if (!supabaseUrl || !serviceKey) {
      return jsonResponse({ error: "gateway_not_configured" }, 503);
    }

    // 1. Манифест каталога (кэшируется в Cloudflare Edge Cache)
    if (request.method === "GET" && path === "/v1/catalog/manifest") {
      const cache = caches.default;
      const cacheKey = new Request(url.toString(), { method: "GET" });
      let cached = await cache.match(cacheKey);
      if (cached) return cached;

      const resp = await fetch(`${supabaseUrl}/rest/v1/rpc/fn_catalog_manifest`, {
        method: "POST",
        headers: supabaseHeaders(serviceKey, { "Content-Type": "application/json" }),
        body: "{}",
      });

      if (!resp.ok) {
        return jsonResponse({ error: "manifest_unavailable", status: resp.status }, 502);
      }
      const manifest = await resp.json();
      const ttl = parseInt(env.CACHE_TTL_MANIFEST_SEC || "300", 10);
      const out = jsonResponse(manifest, 200, {
        "Cache-Control": `public, max-age=${ttl}, s-maxage=${ttl}`,
      });
      ctx.waitUntil(cache.put(cacheKey, out.clone()));
      return out;
    }

    // 2. Сжатые файлы снапшота / недельной дельты (кэш 7 дней на CDN)
    if (request.method === "GET" && path.startsWith("/v1/catalog/file/")) {
      const fileName = path.slice("/v1/catalog/file/".length);
      if (!fileName || fileName.includes("/") || fileName.includes("..")) {
        return jsonResponse({ error: "invalid_file" }, 400);
      }

      const cache = caches.default;
      const cacheKey = new Request(url.toString(), { method: "GET" });
      let cached = await cache.match(cacheKey);
      if (cached) return cached;

      const bucket = env.CATALOG_BUCKET || "snapshots";
      const storageResp = await fetch(
        `${supabaseUrl}/storage/v1/object/${bucket}/latest/${encodeURIComponent(fileName)}`,
        {
          headers: supabaseHeaders(serviceKey, { "Content-Type": "application/json" }),
        }
      );

      if (!storageResp.ok) {
        return jsonResponse({ error: "file_not_found", name: fileName }, 404);
      }

      const ttl = parseInt(env.CACHE_TTL_SNAPSHOT_SEC || "604800", 10);
      const out = new Response(storageResp.body, {
        status: 200,
        headers: {
          "Content-Type": fileName.endsWith(".gz") ? "application/gzip" : "application/json",
          "Cache-Control": `public, max-age=${ttl}, s-maxage=${ttl}, immutable`,
          ...CORS_HEADERS,
        },
      });
      ctx.waitUntil(cache.put(cacheKey, out.clone()));
      return out;
    }

    // 3. Приём пачки офлайн-операций с касс и складов
    if (request.method === "POST" && path === "/v1/sync/push") {
      let body;
      try {
        body = await request.json();
      } catch {
        return jsonResponse({ error: "invalid_json" }, 400);
      }

      const deviceId = body.device_id || "unknown";
      const ops = Array.isArray(body.ops) ? body.ops : [];
      const applied = [];
      const duplicates = [];
      const rejected = [];

      for (const op of ops) {
        const clientUuid = op.client_uuid;
        if (!clientUuid || !op.type) {
          rejected.push({ client_uuid: clientUuid || "", reason: "missing_uuid_or_type" });
          continue;
        }

        // Проверка идемпотентности через processed_operations
        const dupCheck = await fetch(
          `${supabaseUrl}/rest/v1/processed_operations?client_uuid=eq.${encodeURIComponent(clientUuid)}&select=client_uuid`,
          {
            headers: supabaseHeaders(serviceKey, { "Content-Type": "application/json" }),
          }
        );
        if (dupCheck.ok) {
          const existing = await dupCheck.json();
          if (Array.isArray(existing) && existing.length > 0) {
            duplicates.push({ client_uuid: clientUuid, note: "already_processed" });
            continue;
          }
        }

        try {
          await applyOperation(supabaseUrl, serviceKey, deviceId, op);
          await fetch(`${supabaseUrl}/rest/v1/processed_operations`, {
            method: "POST",
            headers: supabaseHeaders(serviceKey, {
              "Content-Type": "application/json",
              Prefer: "resolution=ignore-duplicates",
            }),
            body: JSON.stringify({
              client_uuid: clientUuid,
              op_type: op.type,
              device_id: deviceId,
            }),
          });
          applied.push({ client_uuid: clientUuid, server_id: clientUuid });
        } catch (err) {
          rejected.push({ client_uuid: clientUuid, reason: String(err.message || err) });
        }
      }

      return jsonResponse({
        server_time: new Date().toISOString(),
        applied,
        duplicates,
        rejected,
        summary: {
          sent: ops.length,
          applied: applied.length,
          duplicates: duplicates.length,
          rejected: rejected.length,
        },
      });
    }

    // 4. Дельта-выгрузка остатков для кассы
    if (request.method === "GET" && path === "/v1/sync/pull") {
      const since = url.searchParams.get("since");
      const pharmacyId = url.searchParams.get("pharmacy_id");
      // Если клиент прислал свой JWT — работаем от его имени (RLS ограничит выборку).
      // Если нет — идём служебным ключом, но без заголовка Bearer для sb_secret_.
      const clientAuth = request.headers.get("Authorization");
      const isNewStyleKey = serviceKey.startsWith("sb_");
      const authHeader = clientAuth || (isNewStyleKey ? null : `Bearer ${serviceKey}`);

      let query = `${supabaseUrl}/rest/v1/inventory?select=id,medicine_id,quantity,retail_price,purchase_price,min_threshold,server_updated_at&order=server_updated_at.asc&limit=500`;
      if (since) query += `&server_updated_at=gt.${encodeURIComponent(since)}`;
      if (pharmacyId) query += `&pharmacy_id=eq.${encodeURIComponent(pharmacyId)}`;

      const invResp = await fetch(query, {
        headers: {
          apikey: clientKey || serviceKey,
          ...(authHeader ? { Authorization: authHeader } : {}),
        },
      });
      const rows = invResp.ok ? await invResp.json() : [];

      return jsonResponse({
        since,
        server_time: new Date().toISOString(),
        cursor: { offset: rows.length, has_more: rows.length >= 500 },
        tables: { inventory: rows },
      });
    }

    return jsonResponse({ error: "not_found", path }, 404);
  },
};

async function applyOperation(supabaseUrl, serviceKey, deviceId, op) {
  const headers = supabaseHeaders(serviceKey, {
    "Content-Type": "application/json",
    Prefer: "return=representation",
  });
  const p = op.payload || {};

  if (op.type === "sale") {
    const head = p.sale || {};
    const items = Array.isArray(p.items) ? p.items : [];
    if (items.length === 0) throw new Error("empty_sale_items");

    const saleResp = await fetch(`${supabaseUrl}/rest/v1/sales`, {
      method: "POST",
      headers,
      body: JSON.stringify({
        client_uuid: head.client_uuid || op.client_uuid,
        pharmacy_id: head.pharmacy_id,
        cashier_id: head.cashier_id,
        shift_id: head.shift_id || null,
        receipt_no: head.receipt_no || null,
        total_amount: head.total_amount,
        discount_amount: head.discount_amount || "0",
        payment_method: head.payment_method || "cash",
        occurred_at: head.occurred_at || op.occurred_at,
        sync_status: "synced",
      }),
    });
    if (!saleResp.ok) {
      const txt = await saleResp.text();
      throw new Error(`sale_insert_failed: ${txt.slice(0, 140)}`);
    }
    const created = await saleResp.json();
    const saleId = Array.isArray(created) && created[0] ? created[0].id : undefined;

    if (saleId) {
      await fetch(`${supabaseUrl}/rest/v1/sale_items`, {
        method: "POST",
        headers,
        body: JSON.stringify(
          items.map((it) => ({
            sale_id: saleId,
            medicine_id: it.medicine_id,
            quantity: it.quantity,
            price_at_sale: it.price_at_sale,
            purchase_price: it.purchase_price || "0",
            discount: it.discount || "0",
          }))
        ),
      });

      await fetch(`${supabaseUrl}/rest/v1/stock_movements`, {
        method: "POST",
        headers,
        body: JSON.stringify(
          items.map((it) => ({
            pharmacy_id: head.pharmacy_id,
            medicine_id: it.medicine_id,
            movement_type: "sale",
            quantity_delta: `-${it.quantity}`,
            reference_id: saleId,
            occurred_at: head.occurred_at || op.occurred_at,
          }))
        ),
      });
    }
    return;
  }

  if (op.type === "sale_return") {
    // Возврат покупателя: шапка → позиции → обратные движения склада.
    // Без последнего шага остаток в облаке не вырастет, хотя локально вырос.
    const returnId = p.return_id || op.client_uuid;
    const items = Array.isArray(p.items) ? p.items : [];
    if (!returnId) throw new Error("sale_return_without_id");

    const headResp = await fetch(`${supabaseUrl}/rest/v1/sale_returns`, {
      method: "POST",
      headers,
      body: JSON.stringify({
        id: returnId,
        client_uuid: returnId,
        sale_id: p.sale_id || null,
        pharmacy_id: p.pharmacy_id,
        cashier_id: p.cashier_id,
        shift_id: p.shift_id || null,
        total_amount: p.total_amount || "0",
        payment_method: p.payment_method || "cash",
        reason: p.reason || null,
        occurred_at: p.occurred_at || op.occurred_at,
      }),
    });
    if (!headResp.ok) {
      const txt = await headResp.text();
      throw new Error(`return_insert_failed: ${txt.slice(0, 140)}`);
    }

    if (items.length > 0) {
      await fetch(`${supabaseUrl}/rest/v1/sale_return_items`, {
        method: "POST",
        headers,
        body: JSON.stringify(
          items.map((it) => ({
            return_id: returnId,
            pharmacy_id: p.pharmacy_id,
            medicine_id: it.medicine_id,
            quantity: it.quantity,
            price_at_sale: it.price_at_sale || "0",
          }))
        ),
      });

      await fetch(`${supabaseUrl}/rest/v1/stock_movements`, {
        method: "POST",
        headers,
        body: JSON.stringify(
          items.map((it) => ({
            pharmacy_id: p.pharmacy_id,
            medicine_id: it.medicine_id,
            movement_type: "return",
            quantity_delta: it.quantity,
            reference_id: returnId,
            occurred_at: p.occurred_at || op.occurred_at,
          }))
        ),
      });
    }
    return;
  }

  if (op.type === "stock_receipt" || op.type === "write_off" || op.type === "stocktake") {
    const movType = op.type === "stock_receipt" ? "receipt" : op.type;
    await fetch(`${supabaseUrl}/rest/v1/stock_movements`, {
      method: "POST",
      headers,
      body: JSON.stringify({
        pharmacy_id: p.pharmacy_id,
        medicine_id: p.medicine_id,
        movement_type: movType,
        quantity_delta: p.quantity_delta,
        reason: p.reason || null,
        occurred_at: op.occurred_at,
      }),
    });
  }
}
