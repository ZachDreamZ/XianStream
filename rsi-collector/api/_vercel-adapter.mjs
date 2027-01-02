/**
 * Vercel Edge / Serverless shared handler using Upstash / Vercel KV REST API
 * (env: KV_REST_API_URL + KV_REST_API_TOKEN + RSI_READ_TOKEN).
 */
import { handleRequest } from "../src/worker.mjs";

function createKvRestStore(baseUrl, token) {
  async function cmd(parts) {
    const res = await fetch(`${baseUrl}`, {
      method: "POST",
      headers: {
        authorization: `Bearer ${token}`,
        "content-type": "application/json",
      },
      body: JSON.stringify(parts),
    });
    if (!res.ok) throw new Error(`KV error ${res.status}`);
    const data = await res.json();
    return data.result;
  }

  return {
    async insertEvents(events) {
      const serialized = events.map((e) => JSON.stringify(e));
      await cmd(["LPUSH", "xs:rsi:events", ...serialized]);
      await cmd(["LTRIM", "xs:rsi:events", "0", "19999"]);
    },
    async insertFeedback(fb) {
      await cmd(["LPUSH", "xs:rsi:feedback", JSON.stringify(fb)]);
      await cmd(["LTRIM", "xs:rsi:feedback", "0", "1999"]);
    },
    async querySince(sinceMs) {
      const [rawEv, rawFb] = await Promise.all([
        cmd(["LRANGE", "xs:rsi:events", "0", "9999"]),
        cmd(["LRANGE", "xs:rsi:feedback", "0", "499"]),
      ]);
      const parseList = (arr) =>
        (Array.isArray(arr) ? arr : [])
          .map((item) => {
            try {
              return JSON.parse(item);
            } catch {
              return null;
            }
          })
          .filter((item) => item && item.received_at >= sinceMs);
      return {
        events: parseList(rawEv),
        feedbacks: parseList(rawFb),
      };
    },
  };
}

export async function dispatchVercel(request) {
  const url = process.env.KV_REST_API_URL || process.env.UPSTASH_REDIS_REST_URL || "";
  const token = process.env.KV_REST_API_TOKEN || process.env.UPSTASH_REDIS_REST_TOKEN || "";
  if (!url || !token) {
    return new Response(
      JSON.stringify({ ok: false, error: "kv_rest_not_configured" }),
      { status: 503, headers: { "content-type": "application/json" } },
    );
  }
  return handleRequest(request, createKvRestStore(url, token), process.env.RSI_READ_TOKEN || "");
}
