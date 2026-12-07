/**
 * Dorukhona Cloudflare Worker — authenticated gateway to Supabase.
 *
 * Public routes are limited to health and the published catalog. User data and
 * all sync routes require a Supabase access token. The Worker validates the
 * token, resolves the active staff profile, and calls the database through the
 * authenticated user's JWT. The service-role key is used only for controlled
 * server-side catalog/identity lookups and is never trusted as user identity.
 *
 * Required bindings:
 *   SUPABASE_URL
 *   SUPABASE_SERVICE_ROLE_KEY (Cloudflare secret)
 */

const MANIFEST_CACHE_SECONDS = 300;
const DELTA_FILE_CACHE_SECONDS = 86400;
// Dashboard data is private and tenant-scoped. A short edge cache absorbs
// repeated refreshes from several director PCs without serving stale numbers
// for long or sharing data between organizations.
const DASHBOARD_CACHE_SECONDS = 15;
const PULL_LIMIT = 500;
const MAX_PUSH_OPS = 100;
const MAX_PUSH_BYTES = 2 * 1024 * 1024;

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
// Catalog file keys are storage paths, not bare names: the publisher writes
// them as "catalog/v2026.50/catalog-2026.50.jsonl.gz". Validate every segment
// instead of rejecting the whole key because it contains "/".
const FILE_SEGMENT_RE = /^[A-Za-z0-9._-]{1,160}$/;
const MAX_FILE_KEY_LENGTH = 400;

function isSafeFileKey(name) {
  if (typeof name !== "string" || name.length === 0 || name.length > MAX_FILE_KEY_LENGTH) {
    return false;
  }
  return name
    .split("/")
    .every((segment) => segment !== "." && segment !== ".." && FILE_SEGMENT_RE.test(segment));
}

function decodeFileParam(raw) {
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

class HttpError extends Error {
  constructor(status, code, message = code) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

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
        return handleCatalogFile(decodeFileParam(path.substring("/v1/catalog/file/".length)), env);
      }

      if (path === "/v1/director/dashboard" && request.method === "GET") {
        const auth = await authenticate(request, env);
        return handleDirectorDashboard(url, env, auth, ctx);
      }

      if (
        (path === "/v1/sync/push" && request.method === "POST") ||
        (path === "/v1/sync/pull" && request.method === "GET") ||
        (path === "/v1/reference/pharmacies" && request.method === "GET") ||
        (path === "/v1/admin/staff" && request.method === "POST")
      ) {
        const auth = await authenticate(request, env);
        if (path === "/v1/sync/push") return handlePush(request, env, auth);
        if (path === "/v1/sync/pull") return handlePull(url, env, auth);
        if (path === "/v1/admin/staff") return handleAdminStaff(request, env, auth);
        return handlePharmacies(env, auth);
      }

      return json({ error: "not_found" }, 404);
    } catch (err) {
      if (err instanceof HttpError) {
        return json({ error: err.code }, err.status);
      }
      console.error("Unhandled gateway error", err);
      return json({ error: "internal_error" }, 500);
    }
  },
};

// ------------------------------------------------------------------ HTTP helpers
function json(payload, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      ...extraHeaders,
    },
  });
}

function bearerToken(request) {
  const header = request.headers.get("Authorization") || "";
  const match = header.match(/^Bearer\s+([^\s]+)$/i);
  return match?.[1] || null;
}

function serviceHeaders(env, extra = {}) {
  return {
    apikey: env.SUPABASE_SERVICE_ROLE_KEY,
    Authorization: `Bearer ${env.SUPABASE_SERVICE_ROLE_KEY}`,
    ...extra,
  };
}

function userHeaders(env, accessToken, extra = {}) {
  return {
    // apikey identifies the Supabase project; Authorization determines the
    // PostgREST role and auth.uid(). The service key is never used as identity.
    apikey: env.SUPABASE_SERVICE_ROLE_KEY,
    Authorization: `Bearer ${accessToken}`,
    ...extra,
  };
}

async function supaFetch(env, path, init = {}) {
  return fetch(`${env.SUPABASE_URL}${path}`, {
    ...init,
    headers: serviceHeaders(env, init.headers),
  });
}

async function supaFetchAsUser(env, accessToken, path, init = {}) {
  return fetch(`${env.SUPABASE_URL}${path}`, {
    ...init,
    headers: userHeaders(env, accessToken, init.headers),
  });
}

async function responseBody(res) {
  const text = await res.text();
  let body = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  return { text, body };
}

function safeBackendMessage(body, fallback) {
  const raw = typeof body === "string" ? body : JSON.stringify(body || "");
  // Do not send SQL details, stack traces, or token material to mobile clients.
  if (/permission|not_authenticated|access_denied|role_denied|not_found/i.test(raw)) {
    return "operation_not_allowed";
  }
  if (/duplicate|conflict|unique/i.test(raw)) return "operation_conflict";
  if (/invalid|required|quantity|amount|uuid|cursor/i.test(raw)) return "invalid_operation";
  return fallback;
}

async function supaTable(env, table, { method = "GET", query = "", body, prefer, headers = {} } = {}) {
  const res = await supaFetch(env, `/rest/v1/${table}${query ? `?${query}` : ""}`, {
    method,
    headers: {
      ...(body ? { "Content-Type": "application/json" } : {}),
      ...(prefer ? { Prefer: prefer } : {}),
      ...headers,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const { text, body: parsed } = await responseBody(res);
  if (!res.ok) throw new HttpError(502, "supabase_unavailable", safeBackendMessage(parsed || text, "backend_error"));
  return parsed;
}

async function supaTableAsUser(env, accessToken, table, { query = "" } = {}) {
  const res = await supaFetchAsUser(env, accessToken, `/rest/v1/${table}${query ? `?${query}` : ""}`);
  const { text, body: parsed } = await responseBody(res);
  if (!res.ok) throw new HttpError(502, "supabase_unavailable", safeBackendMessage(parsed || text, "backend_error"));
  return parsed;
}

async function supaRpcAsUser(env, accessToken, fn, body = {}) {
  const res = await supaFetchAsUser(env, accessToken, `/rest/v1/rpc/${fn}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  const { text, body: parsed } = await responseBody(res);
  if (!res.ok) {
    // A temporary Supabase outage must not be converted into a per-operation
    // rejection. The client would otherwise move every sale to permanent
    // conflict and stop retrying it. Preserve auth failures, but surface 408,
    // 429 and 5xx as retryable gateway failures for the whole batch.
    const transient = res.status === 408 || res.status === 429 || res.status >= 500;
    const status = res.status === 401 || res.status === 403
      ? res.status
      : transient ? (res.status >= 500 ? 502 : res.status) : 422;
    const code = transient
      ? (res.status === 429 ? "rate_limited" : "supabase_unavailable")
      : safeBackendMessage(parsed || text, "operation_rejected");
    throw new HttpError(status, code);
  }
  return parsed;
}

// --------------------------------------------------------------- authentication
async function authenticate(request, env) {
  const accessToken = bearerToken(request);
  if (!accessToken || accessToken.length > 8192) {
    throw new HttpError(401, "missing_bearer_token");
  }

  const authRes = await fetch(`${env.SUPABASE_URL}/auth/v1/user`, {
    headers: serviceHeaders(env, { Authorization: `Bearer ${accessToken}` }),
  });
  const { body: user } = await responseBody(authRes);
  if (!authRes.ok || !user?.id || !UUID_RE.test(user.id)) {
    throw new HttpError(401, "invalid_bearer_token");
  }

  const staffRows = await supaTable(env, "staff_profiles", {
    query: [
      `select=id,org_id,pharmacy_id,role,is_active,deleted_at`,
      `user_id=eq.${encodeURIComponent(user.id)}`,
      "is_active=eq.true",
      "deleted_at=is.null",
      "limit=1",
    ].join("&"),
  });
  const staff = Array.isArray(staffRows) ? staffRows[0] : null;
  if (!staff?.id || !staff.org_id || !staff.role) {
    throw new HttpError(403, "active_staff_profile_required");
  }
  return { accessToken, user, staff };
}

// ------------------------------------------------- catalog (manifest + files)
function cacheKeyFor(request) {
  const url = new URL(request.url);
  return new Request(`https://catalog.cache.internal${url.pathname}`, { method: "GET" });
}

async function getManifest(env) {
  const raw = await supaTable(env, "rpc/fn_catalog_manifest", {
    method: "POST",
    body: {},
  });
  if (!raw || !raw.version) return null;
  return raw;
}

function manifestForApp(origin, raw) {
  const file = (f) =>
    f && f.key
      ? {
          key: f.key,
          bytes: Number(f.bytes || 0),
          sha256: f.sha256 || null,
          url: `${origin}/v1/catalog/file/${f.key}`,
        }
      : null;
  return {
    version: raw.version,
    built_at: raw.built_at,
    medicines_count: raw.medicines_count ?? 0,
    snapshot: file(raw.snapshot),
    delta: raw.delta?.key
      ? { from_version: raw.delta.from_version ?? null, ops: 0, ...file(raw.delta) }
      : null,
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
  if (!raw) return json({ error: "catalog_not_published" }, 503);
  const payload = manifestForApp(new URL(request.url).origin, raw);
  const res = json(payload, 200, {
    "Cache-Control": `public, max-age=${MANIFEST_CACHE_SECONDS}`,
    "x-cache": "MISS",
  });
  ctx.waitUntil(cache.put(key, res.clone()));
  return res;
}

async function handleCatalogFile(name, env) {
  if (!isSafeFileKey(name)) return json({ error: "bad_file_name" }, 400);
  const raw = await getManifest(env);
  const allowed = new Set();
  if (raw?.snapshot?.key) allowed.add(raw.snapshot.key);
  if (raw?.delta?.key) allowed.add(raw.delta.key);
  if (!allowed.has(name)) return json({ error: "file_not_found" }, 404);

  // Encode each segment separately: encodeURIComponent(name) would turn the
  // path separators into %2F and the storage lookup would miss the object.
  const encodedKey = name.split("/").map(encodeURIComponent).join("/");
  const res = await supaFetch(env, `/storage/v1/object/snapshots/${encodedKey}`);
  if (!res.ok) return json({ error: "file_not_found" }, 404);
  return new Response(res.body, {
    status: 200,
    headers: {
      "Content-Type": name.endsWith(".gz") ? "application/gzip" : "application/octet-stream",
      "Cache-Control": `public, max-age=${DELTA_FILE_CACHE_SECONDS}`,
    },
  });
}

// ------------------------------------------------------- director dashboard
function dashboardCacheKey(orgId, pharmacyId, since) {
  return new Request(
    `https://dashboard.cache.internal/v1/director/dashboard?org_id=${encodeURIComponent(orgId)}&pharmacy_id=${encodeURIComponent(pharmacyId)}&since=${encodeURIComponent(since)}`,
    { method: "GET" },
  );
}

async function handleDirectorDashboard(url, env, auth, ctx) {
  const pharmacyId = url.searchParams.get("pharmacy_id");
  if (!pharmacyId || !UUID_RE.test(pharmacyId)) {
    throw new HttpError(400, "pharmacy_id_required");
  }
  if (auth.staff.role !== "director") {
    throw new HttpError(403, "director_required");
  }
  if (auth.staff.org_id == null) {
    throw new HttpError(403, "organization_required");
  }

  const requestedSince = url.searchParams.get("since") || "";
  const parsedSince = Date.parse(requestedSince);
  const since = Number.isNaN(parsedSince)
    ? new Date(Date.now() - 30 * 24 * 60 * 60 * 1000).toISOString()
    : new Date(parsedSince).toISOString();
  const cache = caches.default;
  const key = dashboardCacheKey(auth.staff.org_id, pharmacyId, since);
  const hit = await cache.match(key);
  if (hit) {
    const cached = new Response(hit.body, hit);
    cached.headers.set("x-cache", "HIT");
    return cached;
  }

  // One gateway request replaces the PC's three independent Supabase reads.
  // Every query remains authenticated with the user's JWT, so RLS still
  // protects the tenant even though the Worker is the HTTP aggregator.
  const [sales, stock, staff] = await Promise.all([
    supaTableAsUser(env, auth.accessToken, "sales", {
      query: [
        "select=id,occurred_at,total_amount,payment_method,receipt_no,cashier_id",
        `pharmacy_id=eq.${encodeURIComponent(pharmacyId)}`,
        `occurred_at=gte.${encodeURIComponent(since)}`,
        "order=occurred_at.desc",
        "limit=1000",
      ].join("&"),
    }),
    supaTableAsUser(env, auth.accessToken, "inventory", {
      query: [
        "select=medicine_id,quantity,retail_price,min_threshold,medicines(name_tg,name_ru)",
        `pharmacy_id=eq.${encodeURIComponent(pharmacyId)}`,
        "order=quantity.asc",
        "limit=2000",
      ].join("&"),
    }),
    supaTableAsUser(env, auth.accessToken, "staff_profiles", {
      query: [
        "select=id,user_id,org_id,pharmacy_id,full_name,role,is_active",
        `org_id=eq.${encodeURIComponent(auth.staff.org_id)}`,
        "deleted_at=is.null",
        "order=full_name.asc",
        "limit=500",
      ].join("&"),
    }),
  ]);

  const payload = {
    sales: Array.isArray(sales) ? sales : [],
    stock: Array.isArray(stock) ? stock : [],
    staff: Array.isArray(staff) ? staff : [],
    server_time: new Date().toISOString(),
    source: "cloudflare",
  };
  const response = json(payload, 200, {
    "Cache-Control": `private, max-age=${DASHBOARD_CACHE_SECONDS}`,
    "x-cache": "MISS",
  });
  ctx.waitUntil(cache.put(key, response.clone()));
  return response;
}

// ------------------------------------------------------------- synchronization
function parseCursor(raw) {
  if (!raw) return { updatedAt: null, id: null };
  const separator = raw.lastIndexOf("|");
  if (separator > 0) {
    const updatedAt = raw.slice(0, separator);
    const id = raw.slice(separator + 1);
    if (!Number.isNaN(Date.parse(updatedAt)) && UUID_RE.test(id)) {
      return { updatedAt, id };
    }
  }
  return Number.isNaN(Date.parse(raw)) ? { updatedAt: null, id: null } : { updatedAt: raw, id: null };
}

async function handlePush(request, env, auth) {
  const contentLength = Number(request.headers.get("Content-Length") || 0);
  if (contentLength > MAX_PUSH_BYTES) throw new HttpError(413, "push_body_too_large");

  const body = await request.json().catch(() => null);
  if (!body || !Array.isArray(body.ops) || body.ops.length > MAX_PUSH_OPS) {
    throw new HttpError(400, "invalid_push_body");
  }

  const deviceId = typeof body.device_id === "string" ? body.device_id.slice(0, 128) : "unknown";
  const applied = [];
  const duplicates = [];
  const rejected = [];

  for (const op of body.ops) {
    const clientUuid = op?.client_uuid;
    if (typeof clientUuid !== "string" || !UUID_RE.test(clientUuid) || typeof op?.type !== "string") {
      rejected.push({ client_uuid: String(clientUuid || "unknown"), reason: "invalid_operation" });
      continue;
    }
    if (!op.payload || typeof op.payload !== "object" || Array.isArray(op.payload)) {
      rejected.push({ client_uuid: clientUuid, reason: "invalid_payload" });
      continue;
    }

    try {
      const result = await supaRpcAsUser(env, auth.accessToken, "apply_sync_operation_v1", {
        p_operation: {
          client_uuid: clientUuid,
          type: op.type,
          occurred_at: op.occurred_at || new Date().toISOString(),
          device_id: deviceId,
          payload: op.payload,
        },
      });
      if (result?.status === "duplicate") {
        duplicates.push({ client_uuid: clientUuid, note: "already_applied" });
      } else if (result?.status === "applied") {
        applied.push({ client_uuid: clientUuid, server_id: result?.server_id || clientUuid });
      } else {
        // A 200 response without an explicit server acknowledgement is not a
        // success. Retry the batch; the RPC's client_uuid makes already-applied
        // operations safe to replay.
        throw new HttpError(502, "unconfirmed_operation");
      }
    } catch (err) {
      if (!(err instanceof HttpError)) throw new HttpError(502, "supabase_unavailable");
      // Only an expired/invalid session aborts the whole batch. A 403 raised by
      // the RPC is a row-level denial (another organization's medicine, a
      // deactivated row): rejecting the entire batch would make one bad
      // operation look like "session rejected" and stop all other sales and
      // receipts from syncing.
      if (err.status === 401 || err.status === 408 ||
        err.status === 429 || err.status >= 500) throw err;
      rejected.push({ client_uuid: clientUuid, reason: err.code });
    }
  }

  return json({
    server_time: new Date().toISOString(),
    applied,
    duplicates,
    rejected,
    summary: {
      sent: body.ops.length,
      applied: applied.length,
      duplicates: duplicates.length,
      rejected: rejected.length,
    },
  });
}

async function handlePull(url, env, auth) {
  const pharmacyId = url.searchParams.get("pharmacy_id");
  if (!pharmacyId || !UUID_RE.test(pharmacyId)) {
    throw new HttpError(400, "pharmacy_id_required");
  }
  if (auth.staff.role !== "director" && auth.staff.pharmacy_id !== pharmacyId) {
    throw new HttpError(403, "pharmacy_access_denied");
  }

  const cursor = parseCursor(url.searchParams.get("cursor") || url.searchParams.get("since"));
  const raw = await supaRpcAsUser(env, auth.accessToken, "pull_inventory_delta_v1", {
    p_pharmacy_id: pharmacyId,
    p_after_updated_at: cursor.updatedAt,
    p_after_id: cursor.id,
    p_limit: PULL_LIMIT,
  });
  const inventory = Array.isArray(raw?.inventory) ? raw.inventory : [];
  const batches = Array.isArray(raw?.batches) ? raw.batches : [];
  const medicines = Array.isArray(raw?.medicines) ? raw.medicines : [];
  const next = raw?.next_cursor || null;
  return json({
    since: url.searchParams.get("cursor") || url.searchParams.get("since"),
    server_time: raw?.server_time || new Date().toISOString(),
    cursor: {
      offset: inventory.length,
      has_more: Boolean(raw?.has_more),
      next,
    },
    // Keep inventory, batches and organization medicines in one cursor page.
    // A client can therefore restart after the cursor without losing FEFO data.
    tables: { inventory, batches, medicines },
  });
}

async function handleAdminStaff(request, env, auth) {
  if (auth.staff.role !== "director") throw new HttpError(403, "director_required");
  const contentLength = Number(request.headers.get("Content-Length") || 0);
  if (contentLength > 64 * 1024) throw new HttpError(413, "staff_body_too_large");
  const body = await request.json().catch(() => null);
  const fullName = typeof body?.full_name === "string" ? body.full_name.trim() : "";
  const email = typeof body?.email === "string" ? body.email.trim().toLowerCase() : "";
  const password = typeof body?.password === "string" ? body.password : "";
  const role = typeof body?.role === "string" ? body.role.trim().toLowerCase() : "";
  const pharmacyId = typeof body?.pharmacy_id === "string" ? body.pharmacy_id : "";
  const phone = typeof body?.phone === "string" ? body.phone.trim().slice(0, 32) : "";

  if (!fullName || fullName.length > 160 || !email.includes("@") || email.length > 320 ||
      password.length < 8 || password.length > 256 ||
      !["manager", "pharmacist", "cashier"].includes(role) ||
      !UUID_RE.test(pharmacyId)) {
    throw new HttpError(400, "invalid_staff_request");
  }

  const pharmacyRows = await supaTable(env, "pharmacies", {
    query: [
      "select=id,org_id,is_active,deleted_at",
      `id=eq.${encodeURIComponent(pharmacyId)}`,
      `org_id=eq.${encodeURIComponent(auth.staff.org_id)}`,
      "is_active=eq.true",
      "deleted_at=is.null",
      "limit=1",
    ].join("&"),
  });
  if (!Array.isArray(pharmacyRows) || pharmacyRows.length !== 1) {
    throw new HttpError(403, "pharmacy_access_denied");
  }

  let createdUser = null;
  try {
    const createRes = await fetch(`${env.SUPABASE_URL}/auth/v1/admin/users`, {
      method: "POST",
      headers: serviceHeaders(env, { "Content-Type": "application/json" }),
      body: JSON.stringify({
        email,
        password,
        email_confirm: true,
        user_metadata: { full_name: fullName },
      }),
    });
    const created = await responseBody(createRes);
    if (!createRes.ok || !created.body?.id) {
      throw new HttpError(createRes.status === 422 ? 409 : 502,
        createRes.status === 422 ? "staff_auth_user_conflict" : "staff_auth_create_failed");
    }
    createdUser = created.body;

    const result = await supaRpcAsUser(env, auth.accessToken, "apply_sync_operation_v1", {
      p_operation: {
        client_uuid: crypto.randomUUID(),
        type: "staff_upsert",
        occurred_at: new Date().toISOString(),
        device_id: "worker-admin",
        payload: {
          user_id: createdUser.id,
          org_id: auth.staff.org_id,
          pharmacy_id: pharmacyId,
          full_name: fullName,
          phone,
          role,
        },
      },
    });
    return json({
      staff_id: result?.server_id || null,
      user_id: createdUser.id,
      org_id: auth.staff.org_id,
      pharmacy_id: pharmacyId,
      full_name: fullName,
      role,
      is_active: true,
    }, 201);
  } catch (err) {
    if (createdUser?.id) {
      await fetch(`${env.SUPABASE_URL}/auth/v1/admin/users/${encodeURIComponent(createdUser.id)}`, {
        method: "DELETE",
        headers: serviceHeaders(env),
      }).catch(() => undefined);
    }
    throw err;
  }
}

async function handlePharmacies(env, auth) {
  const rows = await supaTable(env, "pharmacies", {
    query: [
      "select=id,name",
      `org_id=eq.${encodeURIComponent(auth.staff.org_id)}`,
      "is_active=eq.true",
      "deleted_at=is.null",
      "order=name.asc",
      "limit=200",
    ].join("&"),
  });
  return json({ pharmacies: Array.isArray(rows) ? rows : [] }, 200, { "Cache-Control": "private, max-age=60" });
}
