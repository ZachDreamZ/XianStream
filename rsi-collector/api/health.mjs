export const config = { runtime: "edge" };
export default () =>
  new Response(
    JSON.stringify({ ok: true, service: "xianstream-rsi-collector", version: 1 }),
    { status: 200, headers: { "content-type": "application/json; charset=utf-8" } },
  );
