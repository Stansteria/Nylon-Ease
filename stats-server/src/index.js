// Nylon Ease anonymous install stats — Cloudflare Worker.
//
// POST /ping   {id, appVersion, platform}
//   id is a random UUID generated on the device at first launch.
//   It is NOT derived from any personal info or device identifier.
//   Records the device (deduplicated by id) and today's activity.
// GET  /stats  Authorization: Bearer <STATS_SECRET>
//   Returns total devices, today / last-7-days active devices and
//   the app-version distribution. Only the author can read this:
//   STATS_SECRET lives solely in the Worker's environment
//   (wrangler secret put STATS_SECRET) — never in code or the APK.
//
// POST /view   {standalone}
//   Anonymous web page-view counter (browser open or iOS home-screen
//   standalone open). Counts only: no identity, no IP, no fingerprint
//   is stored. A salted hash of the caller IP is kept for 60 seconds
//   purely to drop refresh spam, then expires.
// Storage: Workers KV namespace bound as STATS.
//   device:<id>        -> {firstSeen, lastSeen, appVersion, platform}
//   day:<yyyy-mm-dd>:<id> -> "1"   (daily active marker)
//   webviews           -> {total, standaloneTotal,
//                          days: {<yyyy-mm-dd>: {total, standalone}}}

const UUID_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

function dayKey(date) {
  return date.toISOString().slice(0, 10); // UTC yyyy-mm-dd
}

async function handlePing(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: "invalid json" }, 400);
  }
  const id = String(body.id || "");
  const appVersion = String(body.appVersion || "unknown").slice(0, 32);
  const platform = String(body.platform || "unknown").slice(0, 32);
  if (!UUID_RE.test(id)) return json({ error: "invalid id" }, 400);

  const now = new Date();
  const today = dayKey(now);
  const deviceKey = `device:${id}`;
  const existing = await env.STATS.get(deviceKey, "json");
  const record = {
    firstSeen: existing?.firstSeen || today,
    lastSeen: today,
    appVersion,
    platform,
  };
  await env.STATS.put(deviceKey, JSON.stringify(record));
  // Daily marker; expire after 30 days so KV stays small.
  await env.STATS.put(`day:${today}:${id}`, "1", {
    expirationTtl: 60 * 60 * 24 * 30,
  });
  return json({ ok: true });
}

const VIEW_ORIGINS = new Set([
  "https://nylon-ease-web.stansteria.workers.dev",
  "https://nylon-ease-web.pages.dev",
]);

function viewCors(request) {
  const origin = request.headers.get("origin") || "";
  return VIEW_ORIGINS.has(origin)
    ? {
        "access-control-allow-origin": origin,
        "access-control-allow-methods": "POST, OPTIONS",
        "access-control-allow-headers": "content-type",
        "access-control-max-age": "86400",
      }
    : {};
}

async function sha256Hex(text) {
  const digest = await crypto.subtle.digest(
    "SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)]
    .map((b) => b.toString(16).padStart(2, "0")).join("");
}

async function handleView(request, env) {
  const cors = viewCors(request);
  if (!cors["access-control-allow-origin"]) {
    return json({ error: "origin not allowed" }, 403);
  }
  let body = {};
  try { body = await request.json(); } catch { /* standalone defaults false */ }
  const standalone = body.standalone === true;

  // Anti-refresh-spam: same caller within 60s counts once. Only a
  // salted hash is stored, with a 60s TTL; the IP itself never is.
  const ip = request.headers.get("cf-connecting-ip") || "unknown";
  const dedupKey = "viewdedup:" +
    (await sha256Hex(`${env.STATS_SECRET || ""}:${ip}`)).slice(0, 32);
  if (await env.STATS.get(dedupKey)) {
    return new Response(JSON.stringify({ ok: true, counted: false }), {
      headers: { "content-type": "application/json; charset=utf-8", ...cors },
    });
  }
  await env.STATS.put(dedupKey, "1", { expirationTtl: 60 });

  const today = dayKey(new Date());
  const agg = (await env.STATS.get("webviews", "json")) ||
    { total: 0, standaloneTotal: 0, days: {} };
  agg.total += 1;
  if (standalone) agg.standaloneTotal += 1;
  const day = agg.days[today] || { total: 0, standalone: 0 };
  day.total += 1;
  if (standalone) day.standalone += 1;
  agg.days[today] = day;
  // Keep only the last 60 days of per-day detail.
  const cutoff = dayKey(new Date(Date.now() - 60 * 86400000));
  for (const d of Object.keys(agg.days)) {
    if (d < cutoff) delete agg.days[d];
  }
  await env.STATS.put("webviews", JSON.stringify(agg));
  return new Response(JSON.stringify({ ok: true, counted: true }), {
    headers: { "content-type": "application/json; charset=utf-8", ...cors },
  });
}

async function listKeys(env, prefix) {
  const keys = [];
  let cursor;
  do {
    const page = await env.STATS.list({ prefix, cursor, limit: 1000 });
    for (const k of page.keys) keys.push(k.name);
    cursor = page.list_complete ? undefined : page.cursor;
  } while (cursor);
  return keys;
}

async function handleStats(request, env) {
  const secret = env.STATS_SECRET;
  if (!secret) return json({ error: "STATS_SECRET not configured" }, 500);
  const auth = request.headers.get("authorization") || "";
  if (auth !== `Bearer ${secret}`) {
    return json({ error: "unauthorized" }, 401);
  }

  const now = new Date();
  const today = dayKey(now);
  const last7 = new Set();
  for (let i = 0; i < 7; i++) {
    last7.add(dayKey(new Date(now.getTime() - i * 86400000)));
  }

  const deviceKeys = await listKeys(env, "device:");
  const versions = {};
  const platforms = {};
  for (const key of deviceKeys) {
    const rec = await env.STATS.get(key, "json");
    if (!rec) continue;
    versions[rec.appVersion] = (versions[rec.appVersion] || 0) + 1;
    platforms[rec.platform] = (platforms[rec.platform] || 0) + 1;
  }

  const dayKeys = await listKeys(env, "day:");
  const activeToday = new Set();
  const active7 = new Set();
  for (const key of dayKeys) {
    // day:<yyyy-mm-dd>:<uuid>
    const day = key.slice(4, 14);
    const id = key.slice(15);
    if (day === today) activeToday.add(id);
    if (last7.has(day)) active7.add(id);
  }

  const views = (await env.STATS.get("webviews", "json")) ||
    { total: 0, standaloneTotal: 0, days: {} };
  const viewsToday = views.days[today] || { total: 0, standalone: 0 };

  return json({
    totalDevices: deviceKeys.length,
    activeToday: activeToday.size,
    activeLast7Days: active7.size,
    versions,
    platforms,
    webViews: {
      total: views.total || 0,
      today: viewsToday.total || 0,
      standaloneTotal: views.standaloneTotal || 0,
      standaloneToday: viewsToday.standalone || 0,
    },
    generatedAt: now.toISOString(),
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "POST" && url.pathname === "/ping") {
      return handlePing(request, env);
    }
    if (url.pathname === "/view" && request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: viewCors(request) });
    }
    if (request.method === "POST" && url.pathname === "/view") {
      return handleView(request, env);
    }
    if (request.method === "GET" && url.pathname === "/stats") {
      return handleStats(request, env);
    }
    return json({ error: "not found" }, 404);
  },
};
