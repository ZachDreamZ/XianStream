/**
 * Pure validation, privacy sanitization, and Before->After digest aggregation
 * for XianStream's Recursive Self-Improvement (RSI) collector.
 *
 * Security & privacy invariants:
 * - Zero IP storage, zero watch history, zero titles, zero URLs.
 * - Strict event type and property key allowlists.
 * - Constant-time bearer comparison for /api/digest.
 */

export const MAX_BODY_BYTES = 8192;
export const MAX_EVENTS_PER_BATCH = 20;

export const ALLOWED_EVENTS = new Set([
  "setup_step",
  "setup_done",
  "setup_quit",
  "play_ok",
  "play_fail",
  "play_stall",
  "nexus_recover",
  "dl_ok",
  "dl_fail",
  "app_crash",
]);

export const ALLOWED_FEEDBACK_CATEGORIES = new Set([
  "playback",
  "extension",
  "download",
  "setup",
  "ui",
  "feature",
  "other",
]);

const ALLOWED_STRING_PROPS = new Map([
  ["step", 24],
  ["src", 32],
  ["cat", 24],
  ["mode", 24],
  ["installer", 20],
  ["sig", 64],
]);

const ALLOWED_INT_PROPS = new Map([
  ["http", [0, 999]],
  ["off", [0, 1]],
  ["ok", [0, 1]],
  ["rec", [0, 1]],
  ["hls", [0, 1]],
  ["storage", [0, 1]],
  ["ttff", [0, 120000]],
  ["secs", [0, 86400]],
  ["cnt", [0, 1000]],
  ["mb", [0, 100000]],
]);

const URL_REGEX = /https?:\/\/\S+/gi;
const EMAIL_REGEX = /[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/gi;
const IPV4_REGEX = /\b(?:\d{1,3}\.){3}\d{1,3}\b/g;

export function stripSensitivePatterns(value, maxLen = 120) {
  if (typeof value !== "string") return "";
  return value
    .replace(URL_REGEX, "[redacted-url]")
    .replace(EMAIL_REGEX, "[redacted-email]")
    .replace(IPV4_REGEX, "[redacted-ip]")
    .replace(/[\r\n\t]+/g, " ")
    .replace(/\s{2,}/g, " ")
    .trim()
    .slice(0, maxLen);
}

export function sanitizeToken(value, pattern, maxLen, fallback = "unknown") {
  if (typeof value !== "string") return fallback;
  const trimmed = value.trim().slice(0, maxLen);
  return pattern.test(trimmed) ? trimmed : fallback;
}

export function clampInt(value, min, max, fallback = 0) {
  const num = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(num)) return fallback;
  return Math.max(min, Math.min(max, Math.round(num)));
}

export function sanitizeEventProps(raw) {
  const clean = {};
  if (!raw || typeof raw !== "object") return clean;

  for (const [key, maxLen] of ALLOWED_STRING_PROPS.entries()) {
    if (key in raw && typeof raw[key] === "string") {
      const sanitized = raw[key]
        .toLowerCase()
        .replace(URL_REGEX, "")
        .replace(/[^a-z0-9_.:-]/g, "_")
        .replace(/_+/g, "_")
        .replace(/^_|_$/g, "")
        .slice(0, maxLen);
      if (sanitized) clean[key] = sanitized;
    }
  }

  for (const [key, [min, max]] of ALLOWED_INT_PROPS.entries()) {
    if (key in raw && raw[key] !== null && raw[key] !== undefined) {
      clean[key] = clampInt(raw[key], min, max, 0);
    }
  }

  return clean;
}

export function validateTelemetryPayload(body, nowMs = Date.now()) {
  if (!body || typeof body !== "object") {
    return { ok: false, error: "invalid_json" };
  }
  const app = sanitizeToken(body.app, /^[a-z0-9_-]{2,24}$/, 24, "");
  if (app !== "xianstream") {
    return { ok: false, error: "invalid_app" };
  }

  const build = sanitizeToken(body.b, /^[0-9][0-9A-Za-z._+-]{0,31}$/, 32, "");
  if (!build) {
    return { ok: false, error: "invalid_build" };
  }

  const code = clampInt(body.c, 1, 99999999, 0);
  const ed = sanitizeToken(body.ed, /^(android|dev|nightly|beta)$/, 16, "android");
  const api = clampInt(body.api, 21, 60, 0);
  const anonId = sanitizeToken(body.p, /^[a-z2-7]{8,24}$/, 24, "anon0000");
  const sessionId = sanitizeToken(body.s, /^[a-z2-7]{6,20}$/, 20, "sess00");
  const baseSeq = clampInt(body.i, 0, 1000000, 0);

  if (!Array.isArray(body.ev) || body.ev.length === 0) {
    return { ok: false, error: "missing_events" };
  }

  const events = [];
  const slice = body.ev.slice(0, MAX_EVENTS_PER_BATCH);
  for (let idx = 0; idx < slice.length; idx++) {
    const item = slice[idx];
    if (!item || typeof item !== "object") continue;
    const eventType = typeof item.e === "string" ? item.e.trim() : "";
    if (!ALLOWED_EVENTS.has(eventType)) continue;
    const tSec = Number.isFinite(Number(item.t))
      ? Math.max(0, Math.min(86400, Math.round(Number(item.t) * 10) / 10))
      : 0;
    const props = sanitizeEventProps(item);
    events.push({
      received_at: nowMs,
      app,
      build,
      code,
      ed,
      api,
      anon_id: anonId,
      session_id: sessionId,
      seq: baseSeq + idx,
      event_type: eventType,
      t_sec: tSec,
      props,
    });
  }

  if (events.length === 0) {
    return { ok: false, error: "no_valid_events" };
  }

  return { ok: true, events };
}

export function validateFeedbackPayload(body, nowMs = Date.now()) {
  if (!body || typeof body !== "object") {
    return { ok: false, error: "invalid_json" };
  }
  const app = sanitizeToken(body.app, /^[a-z0-9_-]{2,24}$/, 24, "");
  if (app !== "xianstream") {
    return { ok: false, error: "invalid_app" };
  }

  const build = sanitizeToken(body.b, /^[0-9][0-9A-Za-z._+-]{0,31}$/, 32, "unknown");
  const code = clampInt(body.c, 0, 99999999, 0);
  const ed = sanitizeToken(body.ed, /^(android|dev|nightly|beta)$/, 16, "android");
  const api = clampInt(body.api, 0, 60, 0);
  const category = ALLOWED_FEEDBACK_CATEGORIES.has(body.cat) ? body.cat : "other";
  const sourceTag = sanitizeToken(
    typeof body.src === "string" ? body.src.toLowerCase() : "",
    /^[a-z0-9_.-]{1,32}$/,
    32,
    "",
  );
  const message = stripSensitivePatterns(body.msg, 600);
  if (message.length < 3) {
    return { ok: false, error: "message_too_short" };
  }

  const diag = Array.isArray(body.diag)
    ? body.diag
        .slice(0, 8)
        .map((line) => stripSensitivePatterns(String(line ?? ""), 120))
        .filter(Boolean)
    : [];

  return {
    ok: true,
    feedback: {
      received_at: nowMs,
      app,
      build,
      code,
      ed,
      api,
      category,
      source_tag: sourceTag,
      message,
      diag,
    },
  };
}

export function timingSafeEqualStr(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const enc = new TextEncoder();
  const ba = enc.encode(a);
  const bb = enc.encode(b);
  if (ba.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ba.length; i++) {
    diff |= ba[i] ^ bb[i];
  }
  return diff === 0;
}

export function compareBuildVersions(a, b) {
  const pa = String(a).split(/[^0-9]+/).filter(Boolean).map(Number);
  const pb = String(b).split(/[^0-9]+/).filter(Boolean).map(Number);
  const len = Math.max(pa.length, pb.length);
  for (let i = 0; i < len; i++) {
    const va = pa[i] ?? 0;
    const vb = pb[i] ?? 0;
    if (va !== vb) return va - vb;
  }
  return String(a).localeCompare(String(b));
}

function median(values) {
  if (!values.length) return null;
  const sorted = [...values].sort((x, y) => x - y);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 === 0
    ? Math.round((sorted[mid - 1] + sorted[mid]) / 2)
    : sorted[mid];
}

function pct(num, den) {
  if (!den) return null;
  return Math.round((num / den) * 1000) / 10;
}

function aggregateBuild(events, feedbacks) {
  const setupStartedSessions = new Set();
  const setupCompletedSessions = new Set();
  const setupQuitSteps = {};
  const setupStepSessions = {};

  let playOk = 0;
  let playFail = 0;
  let playStall = 0;
  const ttffSamples = [];
  const playErrorsByCategory = {};
  const bySource = {};
  let nexusAttempts = 0;
  let nexusRecovered = 0;

  let dlOk = 0;
  let dlFail = 0;
  const dlFailuresByCategory = {};

  let crashTotal = 0;
  const crashBySignature = {};

  for (const ev of events) {
    const p = ev.props || (ev.props_json ? JSON.parse(ev.props_json) : {});
    const type = ev.event_type;
    if (type === "setup_step") {
      setupStartedSessions.add(ev.session_id);
      const step = p.step || "unknown";
      setupStepSessions[step] = (setupStepSessions[step] || 0) + 1;
    } else if (type === "setup_done") {
      setupStartedSessions.add(ev.session_id);
      setupCompletedSessions.add(ev.session_id);
    } else if (type === "setup_quit") {
      setupStartedSessions.add(ev.session_id);
      const step = p.step || "unknown";
      setupQuitSteps[step] = (setupQuitSteps[step] || 0) + 1;
    } else if (type === "play_ok") {
      playOk++;
      if (typeof p.ttff === "number" && p.ttff > 0) ttffSamples.push(p.ttff);
      const src = p.src || "unknown";
      bySource[src] = bySource[src] || { ok: 0, fail: 0, stall: 0 };
      bySource[src].ok++;
    } else if (type === "play_fail") {
      playFail++;
      const cat = p.http ? `${p.cat || "http"}_${p.http}` : (p.cat || "other");
      playErrorsByCategory[cat] = (playErrorsByCategory[cat] || 0) + 1;
      const src = p.src || "unknown";
      bySource[src] = bySource[src] || { ok: 0, fail: 0, stall: 0 };
      bySource[src].fail++;
    } else if (type === "play_stall") {
      playStall++;
      const src = p.src || "unknown";
      bySource[src] = bySource[src] || { ok: 0, fail: 0, stall: 0 };
      bySource[src].stall++;
    } else if (type === "nexus_recover") {
      nexusAttempts++;
      if (p.ok === 1) nexusRecovered++;
    } else if (type === "dl_ok") {
      dlOk++;
    } else if (type === "dl_fail") {
      dlFail++;
      const cat = p.http ? `${p.cat || "http"}_${p.http}` : (p.cat || "other");
      dlFailuresByCategory[cat] = (dlFailuresByCategory[cat] || 0) + 1;
    } else if (type === "app_crash") {
      crashTotal++;
      const sig = p.sig || "unknown";
      crashBySignature[sig] = (crashBySignature[sig] || 0) + 1;
    }
  }

  for (const srcStats of Object.values(bySource)) {
    srcStats.successRate = pct(srcStats.ok, srcStats.ok + srcStats.fail);
  }

  const feedbackByCategory = {};
  const recentFeedback = [];
  for (const fb of feedbacks) {
    feedbackByCategory[fb.category] = (feedbackByCategory[fb.category] || 0) + 1;
    recentFeedback.push({
      receivedAt: fb.received_at,
      category: fb.category,
      source: fb.source_tag || null,
      message: fb.message,
      diag: Array.isArray(fb.diag)
        ? fb.diag
        : fb.diag_json
          ? JSON.parse(fb.diag_json)
          : [],
      api: fb.api,
    });
  }
  recentFeedback.sort((a, b) => b.receivedAt - a.receivedAt);

  return {
    eventCount: events.length,
    uniqueSessions: new Set(events.map((e) => e.session_id)).size,
    setup: {
      started: setupStartedSessions.size,
      completed: setupCompletedSessions.size,
      completionRate: pct(setupCompletedSessions.size, setupStartedSessions.size),
      stepViews: setupStepSessions,
      quitByStep: setupQuitSteps,
    },
    playback: {
      ok: playOk,
      fail: playFail,
      stall: playStall,
      successRate: pct(playOk, playOk + playFail),
      medianTtffMs: median(ttffSamples),
      errorsByCategory: playErrorsByCategory,
      bySource,
      nexusAttempts,
      nexusRecovered,
      nexusRecoveryRate: pct(nexusRecovered, nexusAttempts),
    },
    downloads: {
      ok: dlOk,
      fail: dlFail,
      successRate: pct(dlOk, dlOk + dlFail),
      failuresByCategory: dlFailuresByCategory,
    },
    crashes: {
      total: crashTotal,
      bySignature: crashBySignature,
    },
    feedback: {
      total: feedbacks.length,
      byCategory: feedbackByCategory,
      recent: recentFeedback.slice(0, 25),
    },
  };
}

function rankPriorities(latestStats) {
  const priorities = [];
  if (!latestStats) return priorities;

  for (const [src, stats] of Object.entries(latestStats.playback.bySource)) {
    const total = stats.ok + stats.fail;
    if (stats.fail >= 2 && (stats.successRate === null || stats.successRate < 85)) {
      priorities.push({
        area: "extension",
        target: src,
        severity: stats.fail * 3 + stats.stall * 2,
        summary: `Source '${src}' playback success is ${stats.successRate ?? 0}% (${stats.fail} fails, ${stats.stall} stalls)`,
      });
    }
  }

  for (const [step, count] of Object.entries(latestStats.setup.quitByStep)) {
    if (count >= 2) {
      priorities.push({
        area: "setup",
        target: step,
        severity: count * 2,
        summary: `Setup Wizard drop-off at step '${step}' (${count} quits)`,
      });
    }
  }

  if (latestStats.downloads.fail >= 2) {
    priorities.push({
      area: "download",
      target: "offline_downloader",
      severity: latestStats.downloads.fail * 3,
      summary: `Offline downloads failed ${latestStats.downloads.fail} times (${latestStats.downloads.successRate ?? 0}% pass)`,
    });
  }

  for (const [sig, count] of Object.entries(latestStats.crashes.bySignature)) {
    priorities.push({
      area: "crash",
      target: sig,
      severity: count * 5,
      summary: `Crash signature '${sig}' observed ${count} time(s)`,
    });
  }

  for (const [cat, count] of Object.entries(latestStats.feedback.byCategory)) {
    priorities.push({
      area: "feedback",
      target: cat,
      severity: count * 2,
      summary: `${count} user feedback report(s) in '${cat}'`,
    });
  }

  return priorities.sort((a, b) => b.severity - a.severity).slice(0, 10);
}

export function buildDigest(events, feedbacks, options = {}) {
  const buildEvents = new Map();
  const buildFeedbacks = new Map();

  for (const ev of events) {
    if (options.build && ev.build !== options.build) continue;
    if (!buildEvents.has(ev.build)) buildEvents.set(ev.build, []);
    buildEvents.get(ev.build).push(ev);
  }
  for (const fb of feedbacks) {
    if (options.build && fb.build !== options.build) continue;
    if (!buildFeedbacks.has(fb.build)) buildFeedbacks.set(fb.build, []);
    buildFeedbacks.get(fb.build).push(fb);
  }

  const allBuilds = Array.from(
    new Set([...buildEvents.keys(), ...buildFeedbacks.keys()]),
  ).sort(compareBuildVersions);

  const byBuild = {};
  for (const b of allBuilds) {
    byBuild[b] = aggregateBuild(buildEvents.get(b) || [], buildFeedbacks.get(b) || []);
  }

  const latestBuild = allBuilds.length ? allBuilds[allBuilds.length - 1] : null;
  const previousBuild = allBuilds.length >= 2 ? allBuilds[allBuilds.length - 2] : null;

  let beforeAfter = null;
  if (previousBuild && latestBuild) {
    const prev = byBuild[previousBuild];
    const curr = byBuild[latestBuild];
    const delta = (a, b) => (a === null || b === null ? null : Math.round((b - a) * 10) / 10);
    beforeAfter = {
      beforeBuild: previousBuild,
      afterBuild: latestBuild,
      setupCompletionRateDelta: delta(prev.setup.completionRate, curr.setup.completionRate),
      playbackSuccessRateDelta: delta(prev.playback.successRate, curr.playback.successRate),
      nexusRecoveryRateDelta: delta(prev.playback.nexusRecoveryRate, curr.playback.nexusRecoveryRate),
      downloadSuccessRateDelta: delta(prev.downloads.successRate, curr.downloads.successRate),
      medianTtffDeltaMs: delta(prev.playback.medianTtffMs, curr.playback.medianTtffMs),
    };
  }

  return {
    generatedAt: new Date().toISOString(),
    windowHours: options.hours ?? 48,
    builds: allBuilds,
    latestBuild,
    previousBuild,
    beforeAfter,
    priorities: latestBuild ? rankPriorities(byBuild[latestBuild]) : [],
    byBuild,
  };
}
