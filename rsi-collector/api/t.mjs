import { dispatchVercel } from "./_vercel-adapter.mjs";
export const config = { runtime: "edge" };
export default (request) => dispatchVercel(request);
