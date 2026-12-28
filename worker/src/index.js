/**
 * Faznet upload API — Cloudflare Worker + KV.
 *
 * Devices register a random MAC-style id + 4-digit PIN. The website (GitHub Pages) lets the owner add
 * playlists to that device with MAC + PIN; the app pulls them with the same MAC + PIN.
 *
 * KV layout (binding FAZNET):
 *   dev:<MAC>   {pin: hmac, model, version, created, seen}
 *   pl:<MAC>    [{id, name, type, url?, server?, username?, password?, file?, created}]
 *   file:<tok>  raw M3U text
 *   fail:<MAC>  wrong-PIN counter (expires after 15 min)
 *   rep:<inverted day>-<MAC>  [{at, kind, mac, version, device, text}], a device's problem reports of one day
 *
 * Variables: SECRET hashes the PINs (never change it: every device's PIN would stop working);
 * ADMIN_KEY opens /admin/reports.
 *
 * Writes are kept rare on purpose (KV free tier: 1000 writes/day).
 *
 * Guessing a PIN: a wrong PIN counts against the MAC wherever it is tried (login, add, delete, the app's
 * playlist pull and register), and every IP may only try a few PINs a minute. KV is eventually consistent, so
 * the MAC counter alone can be outrun by many requests at once; the per-IP limit (kept in memory, plus the
 * optional RATE_LIMIT binding) is what slows that down.
 */
const MAC_RE = /^([0-9A-F]{2}:){5}[0-9A-F]{2}$/;
const PIN_RE = /^\d{4}$/;
const MAX_PLAYLISTS = 20;
const MAX_FAILS = 10;
const FAIL_TTL = 15 * 60;
const MAX_FILE = 20 * 1024 * 1024; // bytes; a KV value may be at most 25 MiB

/**
 * How often one IP may do something: PIN checks and problem reports per minute, devices never seen before per day (each
 * is a KV write; without this, one place making up MACs could use up the day's writes for everyone).
 */
const MINUTE = 60_000, DAY = 86_400_000;
const IP_LIMITS = { pin: { max: 20, per: MINUTE }, report: { max: 5, per: MINUTE }, newdev: { max: 20, per: DAY } };
/**
 * Reports one device may store per day (UTC). The app sends an automatic one up to every 10 minutes while a device
 * has problems; unlimited, a few such devices would use up the day's KV writes, and then registering devices and
 * adding playlists stop for everyone.
 */
const REPORT_CAP = { auto: 4, all: 10 };
const hits = new Map(); // "<kind>|<ip>" -> {n, until}, per Worker instance

/**
 * True if this IP may do one more [kind] now. Counted in memory (one Worker instance sees most requests from one
 * place) and, when the RATE_LIMIT binding exists, by Cloudflare as well.
 */
async function allowed(env, request, kind) {
  const ip = request.headers.get("CF-Connecting-IP") || "unknown";
  const now = Date.now();
  const { max, per } = IP_LIMITS[kind];
  const key = `${kind}|${ip}`;
  let hit = hits.get(key);
  if (!hit || hit.until <= now) hits.set(key, (hit = { n: 0, until: now - (now % per) + per }));
  hit.n++;
  if (hits.size > 5000) {
    for (const [k, h] of hits) if (h.until <= now) hits.delete(k);
  }
  if (hit.n > max) return false;
  // Cloudflare's own limit counts per minute.
  if (env.RATE_LIMIT && per === MINUTE) {
    try {
      const { success } = await env.RATE_LIMIT.limit({ key: `${kind}|${ip}` });
      if (!success) return false;
    } catch { /* the binding failing must not stop the service */ }
  }
  return true;
}

const tooMany = () => json({ error: "locked" }, 429);

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, X-Faznet-Mac, X-Faznet-Pin",
  "Access-Control-Max-Age": "86400",
};

const json = (data, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json; charset=utf-8", ...CORS } });

function normMac(mac) {
  let m = String(mac || "").trim().toUpperCase().replace(/-/g, ":");
  if (/^[0-9A-F]{12}$/.test(m)) m = m.match(/.{2}/g).join(":");
  return m;
}

async function pinHash(env, mac, pin) {
  // Without SECRET every PIN hash could be computed by anyone: refuse to work instead of using a known key.
  if (!env.SECRET) throw new Error("SECRET is not set");
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(env.SECRET), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(`${mac}|${pin}`));
  return [...new Uint8Array(sig)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function safeEqual(a, b) {
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

function token(bytes = 24) {
  const b = crypto.getRandomValues(new Uint8Array(bytes));
  return btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** Returns [device, null] or [null, errorCode]. */
async function checkDevice(env, macRaw, pin) {
  const mac = normMac(macRaw);
  if (!MAC_RE.test(mac) || !PIN_RE.test(String(pin || ""))) return [null, "invalid"];
  const fails = await failCount(env, mac);
  if (fails >= MAX_FAILS) return [null, "locked"];
  const dev = await env.FAZNET.get(`dev:${mac}`, "json");
  const ok = dev && safeEqual(dev.pin, await pinHash(env, mac, pin));
  if (!ok) {
    // Only a device that exists has a PIN to guess: an unknown MAC costs no KV write.
    if (dev) await countFail(env, mac, fails);
    return [null, dev ? "wrong" : "unknown"];
  }
  return [{ ...dev, mac }, null];
}

async function failCount(env, mac) {
  return parseInt((await env.FAZNET.get(`fail:${mac}`)) || "0", 10);
}

async function countFail(env, mac, fails) {
  await env.FAZNET.put(`fail:${mac}`, String(fails + 1), { expirationTtl: FAIL_TTL });
}

const errStatus = (e) => (e === "locked" ? 429 : e === "invalid" ? 400 : 403);

async function playlists(env, mac) {
  return (await env.FAZNET.get(`pl:${mac}`, "json")) || [];
}

function forDevice(p, origin) {
  const d = { id: p.id, name: p.name, type: p.type, updated: p.created };
  if (p.type === "xtream") Object.assign(d, { server: p.server, username: p.username, password: p.password });
  else if (p.type === "file") Object.assign(d, { type: "url", url: `${origin}/p/${p.file}.m3u` });
  else d.url = p.url;
  return d;
}

function forWeb(p) {
  const detail = p.type === "xtream" ? "Xtream" : p.type === "file" ? "File" : "URL";
  return { id: p.id, name: p.name, type: p.type, detail };
}

async function body(request) {
  try { return await request.json(); } catch { return {}; }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;
    if (request.method === "OPTIONS") return new Response(null, { headers: CORS });

    // Every route that checks a PIN: a few tries per IP and minute.
    const pinRoute = path === "/api/device/register" || path === "/api/device/playlists" ||
      path === "/api/web/login" || path === "/api/web/add" || path === "/api/web/delete";
    if (pinRoute && request.method !== "OPTIONS" && !(await allowed(env, request, "pin"))) return tooMany();

    // ---------- device (app) ----------
    if (path === "/api/device/register" && request.method === "POST") {
      const b = await body(request);
      const mac = normMac(b.mac), pin = String(b.pin || "");
      if (!MAC_RE.test(mac) || !PIN_RE.test(pin)) return json({ error: "invalid" }, 400);
      const h = await pinHash(env, mac, pin);
      const dev = await env.FAZNET.get(`dev:${mac}`, "json");
      const now = Date.now();
      const model = String(b.model || "").slice(0, 80), version = String(b.version || "").slice(0, 20);
      if (!dev) {
        if (!(await allowed(env, request, "newdev"))) return tooMany();
        await env.FAZNET.put(`dev:${mac}`, JSON.stringify({ pin: h, model, version, created: now, seen: now }));
        return json({ ok: true, created: true });
      }
      // "This MAC has another PIN" tells whether a guessed PIN is right, so it counts like a wrong login.
      const fails = await failCount(env, mac);
      if (fails >= MAX_FAILS) return json({ error: "locked" }, 429);
      if (!safeEqual(dev.pin, h)) {
        await countFail(env, mac, fails);
        return json({ error: "mac_taken" }, 409);
      }
      // Only write when something changed or once a day — keeps KV writes low.
      if (dev.model !== model || dev.version !== version || now - (dev.seen || 0) > 86400000) {
        await env.FAZNET.put(`dev:${mac}`, JSON.stringify({ ...dev, model, version, seen: now }));
      }
      return json({ ok: true, created: false });
    }

    if (path === "/api/device/playlists" && request.method === "GET") {
      const [dev, err] = await checkDevice(env, request.headers.get("X-Faznet-Mac"), request.headers.get("X-Faznet-Pin"));
      if (err) return json({ error: err }, errStatus(err));
      const list = await playlists(env, dev.mac);
      return json({ playlists: list.map((p) => forDevice(p, url.origin)) });
    }

    const file = path.match(/^\/p\/([A-Za-z0-9_-]{20,64})\.m3u$/);
    if (file && request.method === "GET") {
      const text = await env.FAZNET.get(`file:${file[1]}`);
      if (text == null) return new Response("Not found", { status: 404, headers: CORS });
      return new Response(text, { headers: { "Content-Type": "audio/x-mpegurl; charset=utf-8", ...CORS } });
    }

    // ---------- website ----------
    if (path === "/api/web/login" && request.method === "POST") {
      const b = await body(request);
      const [dev, err] = await checkDevice(env, b.mac, b.pin);
      if (err) return json({ error: err }, errStatus(err));
      const list = await playlists(env, dev.mac);
      return json({ ok: true, mac: dev.mac, model: dev.model || "", max: MAX_PLAYLISTS, playlists: list.map(forWeb) });
    }

    if (path === "/api/web/add" && request.method === "POST") {
      const b = await body(request);
      const [dev, err] = await checkDevice(env, b.mac, b.pin);
      if (err) return json({ error: err }, errStatus(err));
      const list = await playlists(env, dev.mac);
      if (list.length >= MAX_PLAYLISTS) return json({ error: "limit" }, 400);
      const type = String(b.type || "url");
      const p = { id: Date.now() * 1000 + Math.floor(Math.random() * 1000), name: String(b.name || "").trim().slice(0, 60), type, created: Date.now() };
      const host = (u) => u.replace(/^https?:\/\//i, "").split("/")[0];
      if (type === "url") {
        const u = String(b.url || "").trim();
        if (!/^https?:\/\//i.test(u)) return json({ error: "badurl" }, 400);
        p.url = u; p.name ||= host(u);
      } else if (type === "xtream") {
        let s = String(b.server || "").trim().replace(/\/+$/, "");
        const user = String(b.username || "").trim(), pass = String(b.password || "");
        if (!s || !user || !pass) return json({ error: "fields" }, 400);
        if (!/^https?:\/\//i.test(s)) s = "http://" + s;
        Object.assign(p, { server: s, username: user, password: pass });
        p.name ||= host(s);
      } else if (type === "file") {
        const content = String(b.content || "");
        if (!content || new TextEncoder().encode(content).length > MAX_FILE) return json({ error: "fields" }, 400);
        const head = content.slice(0, 2048);
        if (!head.includes("#EXT") && !head.includes("://")) return json({ error: "badfile" }, 400);
        p.file = token();
        await env.FAZNET.put(`file:${p.file}`, content);
        p.name ||= "Playlist";
      } else {
        return json({ error: "fields" }, 400);
      }
      list.push(p);
      await env.FAZNET.put(`pl:${dev.mac}`, JSON.stringify(list));
      return json({ ok: true, playlists: list.map(forWeb) });
    }

    if (path === "/api/web/delete" && request.method === "POST") {
      const b = await body(request);
      const [dev, err] = await checkDevice(env, b.mac, b.pin);
      if (err) return json({ error: err }, errStatus(err));
      const list = await playlists(env, dev.mac);
      const gone = list.find((p) => p.id === Number(b.id));
      const rest = list.filter((p) => p.id !== Number(b.id));
      if (gone?.file) await env.FAZNET.delete(`file:${gone.file}`);
      await env.FAZNET.put(`pl:${dev.mac}`, JSON.stringify(rest));
      return json({ ok: true, playlists: rest.map(forWeb) });
    }

    // ---------- problem reports from the app ----------
    if (path === "/api/report" && request.method === "POST") {
      // Each report is a KV write; without a limit anyone could use up the day's writes for every device.
      if (!(await allowed(env, request, "report"))) return tooMany();
      const b = await body(request);
      const text = String(b.text || "").slice(0, 20000);
      if (!text) return json({ error: "fields" }, 400);
      const now = Date.now();
      const kind = String(b.kind || "manual").slice(0, 20);
      const mac = normMac(b.mac);
      const rep = {
        at: now,
        kind,
        mac: mac.slice(0, 17),
        version: String(b.version || "").slice(0, 20),
        device: String(b.device || "").slice(0, 120),
        text,
      };
      // One key per device and day (UTC) holds that day's reports, so the daily cap needs no counter of its own:
      // a report costs one write, and a device can cost at most REPORT_CAP.all writes a day.
      // Newest day first in KV listings: the key starts with an inverted timestamp. Kept for 30 days.
      const day = now - (now % 86400000);
      // A MAC that was never registered could be made up, a new one for every report: those share one key and its cap.
      const known = MAC_RE.test(mac) && (await env.FAZNET.get(`dev:${mac}`)) != null;
      const key = `rep:${String(9999999999999 - day).padStart(13, "0")}-${known ? mac : "anon"}`;
      const stored = await env.FAZNET.get(key, "json");
      const today = Array.isArray(stored) ? stored : [];
      const full = today.length >= REPORT_CAP.all;
      if (kind === "auto" && (full || today.filter((r) => r.kind === "auto").length >= REPORT_CAP.auto)) {
        // "ok" on purpose: the app sends an automatic report again until it is taken, and this one never will be.
        return json({ ok: true, dropped: true });
      }
      if (full) return tooMany();
      today.push(rep);
      await env.FAZNET.put(key, JSON.stringify(today), { expirationTtl: 30 * 86400 });
      return json({ ok: true });
    }

    if (path === "/admin/reports" && (request.method === "GET" || request.method === "POST")) {
      // ADMIN_KEY only opens this page. Until it is set, SECRET (which also hashes the PINs) still does.
      const want = env.ADMIN_KEY || env.SECRET;
      let given = url.searchParams.get("key") || (request.headers.get("Authorization") || "").replace(/^Bearer\s+/i, "");
      if (!given && request.method === "POST") {
        try { given = (await request.formData()).get("key"); } catch { /* not a form */ }
      }
      const page = (inner, status = 200) => new Response(
        `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">` +
        `<meta name="referrer" content="no-referrer"><title>Faznet reports</title>` +
        `<style>body{font:14px system-ui;background:#0e1116;color:#e8eaed;margin:16px;max-width:900px}` +
        `section{background:#171b22;border-radius:10px;padding:12px;margin:12px 0}h3{margin:0 0 4px;color:#ff6a3d;font-size:15px}` +
        `p{margin:0 0 8px;color:#9aa3ae}pre{white-space:pre-wrap;margin:0;font-size:12px}` +
        `input,button{font:inherit;padding:8px 12px;border-radius:8px;border:0;margin-right:8px}</style>${inner}`,
        { status, headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
      // Without a key: a form that posts it, so the key stays out of the address bar and the browser history.
      if (!given && request.method === "GET") {
        return page(`<h1>Faznet · raportet</h1><form method="post"><input type="password" name="key" placeholder="Çelësi" autofocus><button>Hap</button></form>`);
      }
      if (!want || !safeEqual(String(given || ""), want)) return new Response("Forbidden", { status: 403 });
      const list = await env.FAZNET.list({ prefix: "rep:", limit: 100 });
      // A value is one report (keys written before the daily cap) or a device's reports of one day.
      const reps = (await Promise.all(list.keys.map((k) => env.FAZNET.get(k.name, "json"))))
        .flatMap((v) => (Array.isArray(v) ? v : [v])).filter(Boolean)
        .sort((a, b) => b.at - a.at).slice(0, 200);
      if (url.searchParams.get("format") === "json") return json({ reports: reps });
      const esc = (t) => String(t).replace(/[&<>]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;" })[c]);
      const rows = reps.map((r) => `<section><h3>${esc(new Date(r.at).toLocaleString("sq-AL", { timeZone: "Europe/Belgrade" }))} · ${esc(r.kind)} · v${esc(r.version)}</h3>` +
        `<p>${esc(r.device)} · MAC ${esc(r.mac)}</p><pre>${esc(r.text)}</pre></section>`).join("") || "<p>Asnjë raport.</p>";
      return page(`<h1>Faznet · raportet (${reps.length})</h1>${rows}`);
    }

    if (path === "/" || path === "/health") return json({ ok: true, service: "faznet" });
    return json({ error: "not_found" }, 404);
  },
};
