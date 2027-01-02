# XianStream RSI Collector

Lightweight, zero-SDK friction telemetry (`/api/t`), 1-tap feedback (`/api/f`), and build-over-build digest (`/api/digest`) service for XianStream's Recursive Self-Improvement loop.

## Privacy Guarantees
- Opt-in only on the Android app (OFF by default, never sent in Incognito mode).
- Strict event & property allowlist: never stores watch history, series titles, episode names, URLs, emails, or IP addresses.
- `/api/digest` is read-protected by a constant-time Bearer token (`RSI_READ_TOKEN`).

## Deploy to Cloudflare Workers (Free Tier, Recommended)
```bash
cd xianstream-app/rsi-collector
npx wrangler login
npx wrangler d1 create xianstream-rsi
# Copy the database_id into wrangler.toml, then:
npx wrangler d1 execute xianstream-rsi --remote --file=./schema.sql
npx wrangler secret put RSI_READ_TOKEN
npx wrangler deploy
```

## Deploy to Vercel (Alternative)
1. Import `xianstream-app/rsi-collector` as a Vercel project (or run `npx vercel --prod`).
2. Attach a free Upstash / Vercel KV store (`KV_REST_API_URL`, `KV_REST_API_TOKEN`) and set `RSI_READ_TOKEN`.

## Wire into XianStream Builds & Local RSI Agent
1. Set `XIANSTREAM_RSI_ENDPOINT=https://<your-worker-or-vercel-url>` as a GitHub Actions Repository Variable (or pass `-PrsiEndpointUrl=...` locally) so releases bake the endpoint into `BuildConfig.RSI_ENDPOINT_URL`.
2. Set `XIANSTREAM_RSI_ENDPOINT` and `XIANSTREAM_RSI_READ_TOKEN` in your local shell / `.env.rsi` so `tools/rsi/digest.py` reads live build-over-build metrics automatically.

## Run Local Tests
```bash
npm test
```
