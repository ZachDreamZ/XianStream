import {
  MAX_BODY_BYTES,
  buildDigest,
  timingSafeEqualStr,
  validateFeedbackPayload,
  validateTelemetryPayload,
} from "./core.mjs";

const CORS_HEADERS = {
  "access-control-allow-origin": "*",
  "access-control-allow-methods": "GET, POST, OPTIONS",
  "access-control-allow-headers": "content-type, authorization",
  "cache-control": "no-store",
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      ...CORS_HEADERS,
      "content-type": "application/json; charset=utf-8",
    },
  });
}

async function readBoundedJson(request) {
  const lenHeader = Number(request.headers.get("content-length") || 0);
  if (lenHeader > MAX_BODY_BYTES) {
    return { ok: false, status: 413, error: "payload_too_large" };
  }
  const text = await request.text();
  if (new TextEncoder().encode(text).length > MAX_BODY_BYTES) {
    return { ok: false, status: 413, error: "payload_too_large" };
  }
  try {
    return { ok: true, body: JSON.parse(text) };
  } catch {
    return { ok: false, status: 400, error: "invalid_json" };
  }
}

export async function handleRequest(request, store, readToken) {
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: CORS_HEADERS });
  }

  const url = new URL(request.url);
  const path = url.pathname.replace(/\.mjs$/i, "").replace(/\/+$/, "") || "/";

  if (request.method === "GET" && (path === "/api/health" || path === "/")) {
    return json({ ok: true, service: "xianstream-rsi-collector", version: 1 });
  }

  if (request.method === "POST" && path === "/api/t") {
    const parsed = await readBoundedJson(request);
    if (!parsed.ok) return json({ ok: false, error: parsed.error }, parsed.status);
    const validated = validateTelemetryPayload(parsed.body);
    if (!validated.ok) return json({ ok: false, error: validated.error }, 400);
    await store.insertEvents(validated.events);
    return json({ ok: true, accepted: validated.events.length }, 202);
  }

  if (request.method === "POST" && path === "/api/f") {
    const parsed = await readBoundedJson(request);
    if (!parsed.ok) return json({ ok: false, error: parsed.error }, parsed.status);
    const validated = validateFeedbackPayload(parsed.body);
    if (!validated.ok) return json({ ok: false, error: validated.error }, 400);
    await store.insertFeedback(validated.feedback);
    return json({ ok: true, accepted: 1 }, 202);
  }

  if (request.method === "GET" && path === "/api/digest") {
    if (!readToken) {
      return json({ ok: false, error: "digest_token_not_configured" }, 503);
    }
    const auth = request.headers.get("authorization") || "";
    const provided = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
    if (!provided || !timingSafeEqualStr(provided, readToken)) {
      return json({ ok: false, error: "unauthorized" }, 401);
    }
    const hours = Math.max(1, Math.min(720, Number(url.searchParams.get("hours")) || 48));
    const buildFilter = url.searchParams.get("build") || undefined;
    const sinceMs = Date.now() - hours * 3600 * 1000;
    const { events, feedbacks } = await store.querySince(sinceMs);
    const digest = buildDigest(events, feedbacks, { hours, build: buildFilter });
    return json(digest, 200);
  }

  return json({ ok: false, error: "not_found" }, 404);
}

function createD1Store(db) {
  return {
    async insertEvents(events) {
      const stmt = db.prepare(
        `INSERT INTO rsi_events
          (received_at, app, build, code, ed, api, anon_id, session_id, seq, event_type, t_sec, props_json)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)`,
      );
      const batch = events.map((e) =>
        stmt.bind(
          e.received_at,
          e.app,
          e.build,
          e.code,
          e.ed,
          e.api,
          e.anon_id,
          e.session_id,
          e.seq,
          e.event_type,
          e.t_sec,
          JSON.stringify(e.props),
        ),
      );
      await db.batch(batch);
    },
    async insertFeedback(fb) {
      await db
        .prepare(
          `INSERT INTO rsi_feedback
            (received_at, app, build, code, ed, api, category, source_tag, message, diag_json)
           VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)`,
        )
        .bind(
          fb.received_at,
          fb.app,
          fb.build,
          fb.code,
          fb.ed,
          fb.api,
          fb.category,
          fb.source_tag,
          fb.message,
          JSON.stringify(fb.diag),
        )
        .run();
    },
    async querySince(sinceMs) {
      const evRes = await db
        .prepare(
          `SELECT received_at, app, build, code, ed, api, anon_id, session_id, seq, event_type, t_sec, props_json
           FROM rsi_events WHERE received_at >= ?1 ORDER BY received_at DESC LIMIT 10000`,
        )
        .bind(sinceMs)
        .all();
      const fbRes = await db
        .prepare(
          `SELECT received_at, app, build, code, ed, api, category, source_tag, message, diag_json
           FROM rsi_feedback WHERE received_at >= ?1 ORDER BY received_at DESC LIMIT 500`,
        )
        .bind(sinceMs)
        .all();
      return {
        events: evRes.results || [],
        feedbacks: fbRes.results || [],
      };
    },
  };
}

export default {
  async fetch(request, env) {
    if (!env.RSI_DB) {
      return json({ ok: false, error: "storage_not_bound" }, 503);
    }
    const store = createD1Store(env.RSI_DB);
    return handleRequest(request, store, env.RSI_READ_TOKEN || "");
  },
};
