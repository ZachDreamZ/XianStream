import assert from "node:assert/strict";
import test from "node:test";
import {
  buildDigest,
  stripSensitivePatterns,
  validateFeedbackPayload,
  validateTelemetryPayload,
} from "../src/core.mjs";
import { createLocalCollectorServer } from "../src/local-server.mjs";

test("stripSensitivePatterns redacts URLs, emails, and IPv4s", () => {
  const input =
    "Episode broke at https://secret.example.com/ep/1?token=abc contact me@test.org from 192.168.1.42";
  const out = stripSensitivePatterns(input, 300);
  assert.doesNotMatch(out, /https?:/i);
  assert.doesNotMatch(out, /me@test\.org/);
  assert.doesNotMatch(out, /192\.168\.1\.42/);
  assert.match(out, /\[redacted-url\]/);
});

test("validateTelemetryPayload accepts allowlisted events and strips unknown fields", () => {
  const res = validateTelemetryPayload({
    app: "xianstream",
    b: "0.21.3.129",
    c: 40,
    ed: "android",
    api: 34,
    p: "abcdefghijklmnop",
    s: "sessabcdef",
    i: 1,
    ev: [
      {
        e: "play_fail",
        t: 12.34,
        src: "DonghuaStream",
        cat: "HTTP",
        http: 403,
        off: 0,
        title: "SHOULD_BE_DROPPED",
        url: "https://leak.example.com/video.m3u8",
      },
      { e: "not_allowed_event", t: 1 },
    ],
  });
  assert.equal(res.ok, true);
  assert.equal(res.events.length, 1);
  assert.deepEqual(res.events[0].props, {
    src: "donghuastream",
    cat: "http",
    http: 403,
    off: 0,
  });
});

test("validateFeedbackPayload strips URLs and rejects too-short messages", () => {
  const bad = validateFeedbackPayload({ app: "xianstream", b: "0.21.3.129", msg: "hi" });
  assert.equal(bad.ok, false);

  const ok = validateFeedbackPayload({
    app: "xianstream",
    b: "0.21.3.129",
    c: 40,
    api: 34,
    cat: "playback",
    src: "AnimeXin",
    msg: "Stalls on episode 12 https://animexin.dev/secret",
    diag: ["Error: HTTP (online)", "URL https://foo.bar/x.m3u8"],
  });
  assert.equal(ok.ok, true);
  assert.equal(ok.feedback.source_tag, "animexin");
  assert.doesNotMatch(ok.feedback.message, /animexin\.dev/);
  assert.doesNotMatch(ok.feedback.diag[1], /foo\.bar/);
});

test("buildDigest computes Before->After deltas and ranked priorities", () => {
  const now = Date.now();
  const events = [
    ...validateTelemetryPayload(
      {
        app: "xianstream",
        b: "0.21.3.128",
        c: 40,
        ed: "android",
        api: 34,
        p: "aaaaaaaaaaaaaaaa",
        s: "sessaaaa",
        ev: [
          { e: "setup_step", t: 1, step: "sources" },
          { e: "setup_quit", t: 5, step: "sources" },
          { e: "play_fail", t: 10, src: "donghuastream", cat: "http", http: 403, off: 0 },
          { e: "play_fail", t: 12, src: "donghuastream", cat: "http", http: 403, off: 0 },
          { e: "play_ok", t: 20, src: "donghuastream", ttff: 2400, off: 0 },
          { e: "nexus_recover", t: 21, src: "donghuastream", ok: 0, mode: "cross_ext" },
        ],
      },
      now - 10000,
    ).events,
    ...validateTelemetryPayload(
      {
        app: "xianstream",
        b: "0.21.3.129",
        c: 40,
        ed: "android",
        api: 34,
        p: "bbbbbbbbbbbbbbbb",
        s: "sessbbbb",
        ev: [
          { e: "setup_step", t: 1, step: "sources" },
          { e: "setup_done", t: 18, src_cnt: 3 },
          { e: "play_ok", t: 22, src: "donghuastream", ttff: 1100, off: 0 },
          { e: "play_ok", t: 30, src: "donghuastream", ttff: 1300, off: 0 },
          { e: "nexus_recover", t: 31, src: "donghuastream", ok: 1, mode: "cross_ext" },
        ],
      },
      now,
    ).events,
  ];

  const digest = buildDigest(events, [], { hours: 48 });
  assert.equal(digest.previousBuild, "0.21.3.128");
  assert.equal(digest.latestBuild, "0.21.3.129");
  assert.equal(digest.beforeAfter.setupCompletionRateDelta, 100);
  assert.equal(digest.beforeAfter.playbackSuccessRateDelta, 66.7);
  assert.equal(digest.beforeAfter.nexusRecoveryRateDelta, 100);
  assert.equal(digest.beforeAfter.medianTtffDeltaMs, -1200);
});

test("HTTP end-to-end: /api/health, /api/t, /api/f, and auth-gated /api/digest", async () => {
  const { server } = createLocalCollectorServer({ dbPath: null, readToken: "secret-token-123" });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const base = `http://127.0.0.1:${port}`;

  try {
    const health = await fetch(`${base}/api/health`);
    assert.equal(health.status, 200);

    const tRes = await fetch(`${base}/api/t`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        app: "xianstream",
        b: "0.21.3.129",
        c: 40,
        ed: "android",
        api: 34,
        p: "aaaaaaaaaaaaaaaa",
        s: "sessaaaa",
        ev: [
          { e: "play_fail", t: 3.1, src: "animexin", cat: "http", http: 403, off: 0 },
          { e: "play_fail", t: 5.2, src: "animexin", cat: "http", http: 403, off: 0 },
        ],
      }),
    });
    assert.equal(tRes.status, 202);

    const fRes = await fetch(`${base}/api/f`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        app: "xianstream",
        b: "0.21.3.129",
        c: 40,
        api: 34,
        cat: "playback",
        src: "animexin",
        msg: "Older episodes return 403 on AnimeXin",
        diag: ["Error: HTTP (online)"],
      }),
    });
    assert.equal(fRes.status, 202);

    // Unauthorized digest must be rejected
    const unauth = await fetch(`${base}/api/digest`);
    assert.equal(unauth.status, 401);

    // Authorized digest returns aggregated metrics & ranked priorities
    const authRes = await fetch(`${base}/api/digest?hours=24`, {
      headers: { authorization: "Bearer secret-token-123" },
    });
    assert.equal(authRes.status, 200);
    const digest = await authRes.json();
    assert.equal(digest.latestBuild, "0.21.3.129");
    assert.equal(digest.byBuild["0.21.3.129"].playback.fail, 2);
    assert.equal(digest.byBuild["0.21.3.129"].feedback.total, 1);
    assert.equal(digest.priorities[0].target, "animexin");
  } finally {
    server.close();
  }
});
