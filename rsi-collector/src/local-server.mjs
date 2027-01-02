import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import { handleRequest } from "./worker.mjs";

export function createJsonFileStore(filePath) {
  const state = { events: [], feedbacks: [] };
  if (filePath && fs.existsSync(filePath)) {
    try {
      const loaded = JSON.parse(fs.readFileSync(filePath, "utf8"));
      if (Array.isArray(loaded.events)) state.events = loaded.events;
      if (Array.isArray(loaded.feedbacks)) state.feedbacks = loaded.feedbacks;
    } catch {
      // Start fresh on unreadable state file
    }
  }

  const persist = () => {
    if (!filePath) return;
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    fs.writeFileSync(filePath, JSON.stringify(state, null, 2), "utf8");
  };

  return {
    async insertEvents(events) {
      state.events.push(...events);
      if (state.events.length > 20000) {
        state.events.splice(0, state.events.length - 20000);
      }
      persist();
    },
    async insertFeedback(fb) {
      state.feedbacks.push(fb);
      if (state.feedbacks.length > 2000) {
        state.feedbacks.splice(0, state.feedbacks.length - 2000);
      }
      persist();
    },
    async querySince(sinceMs) {
      return {
        events: state.events.filter((e) => e.received_at >= sinceMs),
        feedbacks: state.feedbacks.filter((f) => f.received_at >= sinceMs),
      };
    },
  };
}

export function createLocalCollectorServer({ dbPath = null, readToken = "dev-local-token" } = {}) {
  const store = createJsonFileStore(dbPath);
  const server = http.createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const bodyBuffer = Buffer.concat(chunks);
    const origin = `http://${req.headers.host || "127.0.0.1"}`;
    const webReq = new Request(`${origin}${req.url || "/"}`, {
      method: req.method,
      headers: req.headers,
      body: req.method === "GET" || req.method === "HEAD" || req.method === "OPTIONS" ? undefined : bodyBuffer,
    });
    const webRes = await handleRequest(webReq, store, readToken);
    res.statusCode = webRes.status;
    webRes.headers.forEach((value, key) => res.setHeader(key, value));
    const out = Buffer.from(await webRes.arrayBuffer());
    res.end(out);
  });
  return { server, store };
}

if (import.meta.url === `file:///${process.argv[1]?.replace(/\\/g, "/")}`) {
  const args = process.argv.slice(2);
  const portIdx = args.indexOf("--port");
  const port = portIdx >= 0 ? Number(args[portIdx + 1]) || 8787 : Number(process.env.PORT || 8787);
  const dbIdx = args.indexOf("--db");
  const dbPath = dbIdx >= 0 ? args[dbIdx + 1] : path.resolve("local-rsi-store.json");
  const readToken = process.env.RSI_READ_TOKEN || "dev-local-token";

  const { server } = createLocalCollectorServer({ dbPath, readToken });
  server.listen(port, "127.0.0.1", () => {
    console.log(`XianStream RSI local collector listening on http://127.0.0.1:${port}`);
    console.log(`Store: ${dbPath}`);
  });
}
