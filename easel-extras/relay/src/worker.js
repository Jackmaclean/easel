// Atelier relay (Cloudflare Worker + D1).
// Job queue between Claude (MCP custom connector) and Geoffrey's phone.
// Every route needs the secret token in the path. Only its SHA-256 is here.

const TOKEN_SHA256 = "287db96bd1d97689bf49fe2d83833abf10eddd3cbb75057d9956823abc2498a9";
const JOB_TTL = 3600; // seconds a finished job is kept
const ONLINE_WINDOW = 45; // seconds since last phone poll to count as online
// Claude's MCP client gives up on a call after about 230 s. Never wait longer than this:
// a long job then returns its job_id (status running) instead of a timeout error.
const WAIT_CAP = 150;

const SCHEMA = [
  `CREATE TABLE IF NOT EXISTS jobs (id TEXT PRIMARY KEY, kind TEXT, params TEXT, status TEXT,
     progress TEXT, image TEXT, meta TEXT, error TEXT, created_at REAL, started_at REAL, finished_at REAL)`,
  `CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT)`,
];

const now = () => Date.now() / 1000;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const json = (obj, status = 200) =>
  new Response(JSON.stringify(obj), { status, headers: { "content-type": "application/json" } });
const deny = () => json({ error: "not found" }, 404);

let schemaReady = false;
async function db(env) {
  if (!schemaReady) {
    await env.DB.batch(SCHEMA.map((s) => env.DB.prepare(s)));
    schemaReady = true;
  }
  return env.DB;
}

async function okToken(token) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token));
  const hex = [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
  if (hex.length !== TOKEN_SHA256.length) return false;
  let diff = 0;
  for (let i = 0; i < hex.length; i++) diff |= hex.charCodeAt(i) ^ TOKEN_SHA256.charCodeAt(i);
  return diff === 0;
}

async function kvGet(D, k) {
  const r = await D.prepare("SELECT v FROM kv WHERE k=?").bind(k).first();
  return r ? r.v : null;
}
const kvSet = (D, k, v) =>
  D.prepare("INSERT INTO kv (k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v=excluded.v").bind(k, String(v)).run();
const touchPhone = (D) => kvSet(D, "last_seen", now());

async function phoneOnline(D) {
  const t = parseFloat((await kvGet(D, "last_seen")) || "0");
  return now() - t < ONLINE_WINDOW;
}

async function cleanup(D) {
  await D.prepare("DELETE FROM jobs WHERE finished_at IS NOT NULL AND finished_at < ?").bind(now() - JOB_TTL).run();
  // A job stuck in "running" for 20 min means the phone dropped it.
  await D.prepare(
    "UPDATE jobs SET status='error', error='phone stopped responding', finished_at=? WHERE status='running' AND started_at < ?",
  ).bind(now(), now() - 1200).run();
}

// ------------------------------------------------------------- phone side

async function phoneRoute(req, D, rest, url) {
  const [action, jid] = rest;
  if (action === "hello" && req.method === "POST") {
    const body = await req.text();
    await kvSet(D, "catalog", body);
    await touchPhone(D);
    return json({ ok: true });
  }
  if (action === "next" && req.method === "GET") {
    const wait = Math.max(1, Math.min(parseInt(url.searchParams.get("wait") || "25", 10) || 25, 50));
    await cleanup(D);
    const end = Date.now() + wait * 1000;
    while (true) {
      await touchPhone(D);
      const job = await D.prepare(
        `UPDATE jobs SET status='running', started_at=?1
         WHERE id = (SELECT id FROM jobs WHERE status='queued' ORDER BY created_at LIMIT 1) AND status='queued'
         RETURNING id, kind, params`,
      ).bind(now()).first();
      if (job) {
        await kvSet(D, "busy_job", job.id);
        return json({ id: job.id, kind: job.kind, params: JSON.parse(job.params) });
      }
      if (Date.now() + 1500 > end) return new Response(null, { status: 204 });
      await sleep(1500);
    }
  }
  if (action === "progress" && req.method === "POST" && jid) {
    const body = await req.json();
    delete body.image;
    delete body.preview_png_b64;
    await D.prepare("UPDATE jobs SET progress=? WHERE id=?").bind(JSON.stringify(body), jid).run();
    await touchPhone(D);
    return json({ ok: true });
  }
  if (action === "result" && req.method === "POST" && jid) {
    const body = await req.json();
    await touchPhone(D);
    await kvSet(D, "busy_job", "");
    if (body.error) {
      await D.prepare("UPDATE jobs SET status='error', error=?, finished_at=? WHERE id=?")
        .bind(String(body.error).slice(0, 2000), now(), jid).run();
    } else {
      await D.prepare("UPDATE jobs SET status='done', image=?, meta=?, finished_at=? WHERE id=?")
        .bind(body.png_b64 || body.image_b64 || "", JSON.stringify(body.meta || {}), now(), jid).run();
    }
    return json({ ok: true });
  }
  return deny();
}

// --------------------------------------------------------------- MCP side

const TOOLS = [
  {
    name: "phone_status",
    description:
      "Check whether Geoffrey's phone image generator (Easel) is online, which models are installed on it, and whether it is busy. Call this first.",
    inputSchema: { type: "object", properties: {} },
  },
  {
    name: "generate_image",
    description:
      "Generate an image on Geoffrey's phone with a local SD 1.5 model. Takes about 1.5-3 minutes on GPU at 512x512. " +
      "Waits up to wait_seconds (default 100) and returns the image if done, otherwise a job_id to fetch with get_image. " +
      "For img2img or inpaint pass init_image_b64 (PNG/JPEG base64) and optionally mask_b64 (white = repaint). " +
      "To fix part of an earlier result, pass init_job_id plus mask_rects / mask_ellipses / mask_polygons (no base64 needed). " +
      "Prompts are SD 1.5 keyword style, max ~75 tokens, most important first. Send the prompt exactly as intended; nothing is added.",
    inputSchema: {
      type: "object",
      properties: {
        prompt: { type: "string" },
        negative_prompt: { type: "string", default: "" },
        model: { type: "string", description: "Model id from phone_status. Omit to use the loaded model." },
        steps: { type: "integer", default: 25 },
        cfg: { type: "number", default: 7.0 },
        width: { type: "integer", default: 512 },
        height: { type: "integer", default: 512 },
        seed: { type: "integer", description: "Omit for random." },
        scheduler: { type: "string", description: "dpm, dpm_karras, euler, euler_a, lcm (see phone_status)" },
        init_image_b64: { type: "string" },
        mask_b64: { type: "string" },
        denoise_strength: { type: "number", default: 0.6 },
        init_job_id: {
          type: "string",
          description: "Use the result image of an earlier job as the img2img/inpaint source (instead of init_image_b64). Width/height default to that image's size.",
        },
        mask_rects: {
          type: "array",
          items: { type: "array", items: { type: "number" } },
          description: "Inpaint areas as [x, y, w, h] boxes in pixels. White = repaint.",
        },
        mask_ellipses: {
          type: "array",
          items: { type: "array", items: { type: "number" } },
          description: "Inpaint areas as [cx, cy, rx, ry] ellipses in pixels.",
        },
        mask_polygons: {
          type: "array",
          items: { type: "array", items: { type: "array", items: { type: "number" } } },
          description: "Inpaint areas as polygons: list of [[x,y],[x,y],...] point lists in pixels.",
        },
        mask_feather: { type: "integer", default: 6, description: "Soft edge width in pixels for generated masks." },
        loras: {
          type: "array",
          items: {
            type: "object",
            properties: { name: { type: "string" }, weight: { type: "number", default: 0.8 } },
            required: ["name"],
          },
          description: "LoRAs from the phone's library (names listed by phone_status in catalog.loras), each with a strength (typ. 0.4-1.0).",
        },
        wait_seconds: { type: "integer", default: 100 },
      },
      required: ["prompt"],
    },
  },
  {
    name: "get_image",
    description: "Fetch the result (or progress) of a generate_image job. Waits up to wait_seconds (default 100) for it to finish.",
    inputSchema: {
      type: "object",
      properties: { job_id: { type: "string" }, wait_seconds: { type: "integer", default: 100 } },
      required: ["job_id"],
    },
  },
  {
    name: "cancel_jobs",
    description: "Remove all queued (not yet started) jobs.",
    inputSchema: { type: "object", properties: {} },
  },
];

const text = (obj, isError = false) => {
  const r = { content: [{ type: "text", text: typeof obj === "string" ? obj : JSON.stringify(obj, null, 1) }] };
  if (isError) r.isError = true;
  return r;
};

async function waitJob(D, jid, seconds) {
  const end = Date.now() + Math.max(0, Math.min(seconds, WAIT_CAP)) * 1000;
  while (Date.now() < end) {
    const r = await D.prepare("SELECT status FROM jobs WHERE id=?").bind(jid).first();
    if (!r || r.status === "done" || r.status === "error") return;
    await sleep(2000);
  }
}

async function jobResult(D, jid) {
  const job = await D.prepare("SELECT * FROM jobs WHERE id=?").bind(jid).first();
  if (!job) return text({ error: "unknown job_id", job_id: jid }, true);
  if (job.status === "done") {
    const meta = JSON.parse(job.meta || "{}");
    const content = [];
    if (job.image) content.push({ type: "image", data: job.image, mimeType: meta.mime || "image/png" });
    content.push({ type: "text", text: JSON.stringify({ job_id: jid, status: "done", ...meta }) });
    return { content };
  }
  if (job.status === "error") return text({ job_id: jid, status: "error", error: job.error }, true);
  const info = {
    job_id: jid,
    status: job.status,
    progress: job.progress ? JSON.parse(job.progress) : null,
    phone_online: await phoneOnline(D),
    hint: `Not finished yet (each call waits at most ${WAIT_CAP} s). Call get_image again with this job_id.`,
  };
  if (job.status === "queued") {
    const r = await D.prepare("SELECT COUNT(*) AS n FROM jobs WHERE status='queued' AND created_at <= ?")
      .bind(job.created_at).first();
    info.queue_position = r.n;
  }
  return text(info);
}

async function callTool(D, name, args) {
  await cleanup(D);
  if (name === "phone_status") {
    const last = parseFloat((await kvGet(D, "last_seen")) || "0");
    const q = await D.prepare("SELECT COUNT(*) AS n FROM jobs WHERE status='queued'").first();
    let catalog = {};
    try { catalog = JSON.parse((await kvGet(D, "catalog")) || "{}"); } catch {}
    if (Array.isArray(catalog.tools)) catalog.tools = catalog.tools.map((t) => t.name);
    return text({
      online: now() - last < ONLINE_WINDOW,
      seconds_since_seen: last ? Math.round((now() - last) * 10) / 10 : null,
      busy_job: (await kvGet(D, "busy_job")) || null,
      queued: q.n,
      catalog,
    });
  }
  if (name === "generate_image") {
    const wait = parseInt(args.wait_seconds ?? 100, 10) || 0;
    delete args.wait_seconds;
    if (!args.prompt) return text("prompt is required", true);
    if (args.init_job_id) {
      const src = await D.prepare("SELECT image, meta FROM jobs WHERE id=? AND status='done'").bind(String(args.init_job_id)).first();
      if (!src || !src.image) return text({ error: "init_job_id not found or not finished", init_job_id: args.init_job_id }, true);
      const m = JSON.parse(src.meta || "{}");
      args.init_image_b64 = src.image;
      if (!args.width && m.width) args.width = m.width;
      if (!args.height && m.height) args.height = m.height;
    }
    if (typeof args.loras === "string") {
      try { args.loras = JSON.parse(args.loras); } catch { return text("loras must be a JSON array", true); }
    }
    for (const k of ["mask_rects", "mask_ellipses", "mask_polygons"]) {
      if (typeof args[k] === "string") {
        try { args[k] = JSON.parse(args[k]); } catch { return text(`${k} must be a JSON array`, true); }
      }
      if (args[k] !== undefined && !Array.isArray(args[k])) return text(`${k} must be an array`, true);
    }
    if (args.mask_rects || args.mask_ellipses || args.mask_polygons) {
      if (!args.init_image_b64 && !args.init_svg && !args.init_url && !args.source_job_id)
        return text("a mask needs an init image (init_job_id, source_job_id, init_svg, init_url or init_image_b64)", true);
      try { args.mask_b64 = await buildMask(args.width || 512, args.height || 512, args); }
      catch (e) { return text(String(e.message || e), true); }
    }
    for (const k of ["init_job_id", "mask_rects", "mask_ellipses", "mask_polygons", "mask_feather"]) delete args[k];
    const jid = crypto.randomUUID().replace(/-/g, "").slice(0, 12);
    const kind = args.init_image_b64 ? "img2img" : "txt2img";
    await D.prepare("INSERT INTO jobs (id, kind, params, status, created_at) VALUES (?, ?, ?, 'queued', ?)")
      .bind(jid, kind, JSON.stringify(args), now()).run();
    if (!(await phoneOnline(D))) {
      return text({ job_id: jid, status: "queued", warning: "Phone is offline. The job runs when Easel connects." });
    }
    await waitJob(D, jid, wait);
    return jobResult(D, jid);
  }
  if (name === "get_image") {
    const jid = String(args.job_id || "");
    await waitJob(D, jid, parseInt(args.wait_seconds ?? 100, 10) || 0);
    return jobResult(D, jid);
  }
  if (name === "cancel_jobs") {
    const r = await D.prepare("UPDATE jobs SET status='error', error='cancelled', finished_at=? WHERE status='queued'")
      .bind(now()).run();
    return text({ cancelled: r.meta.changes });
  }
  // Tools the phone declares in its hello (catalog.tools) run as phone jobs.
  let declared = [];
  try { declared = JSON.parse((await kvGet(D, "catalog")) || "{}").tools || []; } catch {}
  if (declared.some((t) => t && t.name === name)) {
    const wait = parseInt(args.wait_seconds ?? 100, 10) || 0;
    delete args.wait_seconds;
    const jid = crypto.randomUUID().replace(/-/g, "").slice(0, 12);
    await D.prepare("INSERT INTO jobs (id, kind, params, status, created_at) VALUES (?, ?, ?, 'queued', ?)")
      .bind(jid, name, JSON.stringify(args), now()).run();
    if (!(await phoneOnline(D))) return text({ job_id: jid, status: "queued", warning: "Phone is offline. The job runs when Easel connects." });
    await waitJob(D, jid, wait);
    return jobResult(D, jid);
  }
  return text(`unknown tool ${name}`, true);
}

async function handleRpc(D, msg) {
  const { id, method = "", params = {} } = msg || {};
  if (id === undefined || id === null) return null; // notification
  let result;
  if (method === "initialize") {
    result = {
      protocolVersion: params.protocolVersion || "2025-06-18",
      capabilities: { tools: { listChanged: false } },
      serverInfo: { name: "easel-phone", version: "0.5.0" },
      instructions: "Image generation on Geoffrey's phone (Easel, local SD 1.5 + LoRAs). Call phone_status first.",
    };
  } else if (method === "ping") {
    result = {};
  } else if (method === "tools/list") {
    // The phone can extend or replace tool descriptions and schemas (sent in
    // its hello as catalog.tools), so new app features need no relay update.
    let tools = TOOLS;
    try {
      const cat = JSON.parse((await kvGet(D, "catalog")) || "{}");
      if (Array.isArray(cat.tools)) {
        const byName = Object.fromEntries(cat.tools.filter((t) => t && t.name).map((t) => [t.name, t]));
        tools = TOOLS.map((t) => (byName[t.name] ? { ...t, ...byName[t.name] } : t));
        const known = new Set(TOOLS.map((t) => t.name));
        for (const t of cat.tools) if (t && t.name && t.description && t.inputSchema && !known.has(t.name)) tools.push(t);
      }
    } catch {}
    result = { tools };
  } else if (method === "tools/call") {
    result = await callTool(D, params.name || "", { ...(params.arguments || {}) });
  } else {
    return { jsonrpc: "2.0", id, error: { code: -32601, message: `Method not found: ${method}` } };
  }
  return { jsonrpc: "2.0", id, result };
}

async function mcpRoute(req, D) {
  if (req.method === "GET") return new Response(null, { status: 405 });
  if (req.method === "DELETE") return new Response(null, { status: 200 });
  if (req.method !== "POST") return deny();
  const body = await req.json();
  if (Array.isArray(body)) {
    const out = (await Promise.all(body.map((m) => handleRpc(D, m)))).filter((r) => r !== null);
    return out.length ? json(out) : new Response(null, { status: 202 });
  }
  const r = await handleRpc(D, body);
  return r === null ? new Response(null, { status: 202 }) : json(r);
}


// ------------------------------------------------------------ mask builder
// Builds a grayscale PNG (white = repaint) from simple shapes.

function crc32(buf) {
  let c, crc = 0xffffffff;
  for (let n = 0; n < buf.length; n++) {
    c = (crc ^ buf[n]) & 0xff;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    crc = (crc >>> 8) ^ c;
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
  const out = new Uint8Array(12 + data.length);
  const dv = new DataView(out.buffer);
  dv.setUint32(0, data.length);
  out.set(new TextEncoder().encode(type), 4);
  out.set(data, 8);
  dv.setUint32(8 + data.length, crc32(out.subarray(4, 8 + data.length)));
  return out;
}

async function deflate(bytes) {
  const cs = new CompressionStream("deflate");
  const stream = new Blob([bytes]).stream().pipeThrough(cs);
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

function boxBlur(px, w, h, r) {
  if (r <= 0) return px;
  const tmp = new Float32Array(w * h);
  const out = new Uint8Array(w * h);
  const d = 2 * r + 1;
  for (let y = 0; y < h; y++) {
    let acc = 0;
    for (let x = -r; x <= r; x++) acc += px[y * w + Math.min(w - 1, Math.max(0, x))];
    for (let x = 0; x < w; x++) {
      tmp[y * w + x] = acc / d;
      acc += px[y * w + Math.min(w - 1, x + r + 1)] - px[y * w + Math.max(0, x - r)];
    }
  }
  for (let x = 0; x < w; x++) {
    let acc = 0;
    for (let y = -r; y <= r; y++) acc += tmp[Math.min(h - 1, Math.max(0, y)) * w + x];
    for (let y = 0; y < h; y++) {
      out[y * w + x] = Math.round(acc / d);
      acc += tmp[Math.min(h - 1, y + r + 1) * w + x] - tmp[Math.max(0, y - r) * w + x];
    }
  }
  return out;
}

async function buildMask(w, h, a) {
  const px = new Uint8Array(w * h);
  for (const [x, y, rw, rh] of a.mask_rects || []) {
    for (let j = Math.max(0, Math.floor(y)); j < Math.min(h, Math.ceil(y + rh)); j++)
      px.fill(255, j * w + Math.max(0, Math.floor(x)), j * w + Math.min(w, Math.ceil(x + rw)));
  }
  for (const [cx, cy, rx, ry] of a.mask_ellipses || []) {
    for (let j = Math.max(0, Math.floor(cy - ry)); j < Math.min(h, Math.ceil(cy + ry)); j++)
      for (let i = Math.max(0, Math.floor(cx - rx)); i < Math.min(w, Math.ceil(cx + rx)); i++) {
        const dx = (i - cx) / rx, dy = (j - cy) / ry;
        if (dx * dx + dy * dy <= 1) px[j * w + i] = 255;
      }
  }
  for (const poly of a.mask_polygons || []) {
    if (!poly || poly.length < 3) continue;
    const ys = poly.map((p) => p[1]);
    for (let j = Math.max(0, Math.floor(Math.min(...ys))); j < Math.min(h, Math.ceil(Math.max(...ys))); j++) {
      const yc = j + 0.5, xs = [];
      for (let k = 0; k < poly.length; k++) {
        const [x1, y1] = poly[k], [x2, y2] = poly[(k + 1) % poly.length];
        if ((y1 <= yc && y2 > yc) || (y2 <= yc && y1 > yc)) xs.push(x1 + ((yc - y1) / (y2 - y1)) * (x2 - x1));
      }
      xs.sort((p, q) => p - q);
      for (let k = 0; k + 1 < xs.length; k += 2)
        px.fill(255, j * w + Math.max(0, Math.round(xs[k])), j * w + Math.min(w, Math.round(xs[k + 1])));
    }
  }
  if (!px.some((v) => v)) throw new Error("mask is empty: the shapes are outside the image");
  const f = Math.max(0, Math.min(parseInt(a.mask_feather ?? 6, 10) || 0, 32));
  const soft = boxBlur(px, w, h, Math.floor(f / 2));
  const raw = new Uint8Array((w + 1) * h);
  for (let y = 0; y < h; y++) raw.set(soft.subarray(y * w, (y + 1) * w), y * (w + 1) + 1);
  const ihdr = new Uint8Array(13);
  const dv = new DataView(ihdr.buffer);
  dv.setUint32(0, w); dv.setUint32(4, h);
  ihdr[8] = 8; ihdr[9] = 0; // 8-bit grayscale
  const sig = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
  const parts = [sig, chunk("IHDR", ihdr), chunk("IDAT", await deflate(raw)), chunk("IEND", new Uint8Array(0))];
  const png = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0;
  for (const p of parts) { png.set(p, o); o += p.length; }
  let bin = "";
  for (let i = 0; i < png.length; i += 0x8000) bin += String.fromCharCode(...png.subarray(i, i + 0x8000));
  return btoa(bin);
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const parts = url.pathname.split("/").filter(Boolean);
    if (parts.length === 0) return json({ service: "atelier-relay", ok: true });
    const [area, token, ...rest] = parts;
    if (!token || !(await okToken(token))) return deny();
    const D = await db(env);
    if (area === "p") return phoneRoute(req, D, rest, url);
    if (area === "mcp" && rest.length === 0) return mcpRoute(req, D);
    return deny();
  },
};
