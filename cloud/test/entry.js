import worker, { Room, readAnswer } from "../src/index.js";

export { Room };
export const AI = {
  async run(model, input) {
    const text = input.messages[1].content;
    if (text.includes("FAILFIRST") && model === "one") throw new Error("down");
    if (text.includes("USED")) throw new Error("4006: you have used up your daily free allocation of 10,000 neurons");
    if (text.includes("BADSTEP")) return { response: '{"say":"ok","steps":[{"do":"shell","cmd":"rm"},{"do":"effect","id":"absent.glow","evil":1}]}' };
    return { response: `<think>x</think>Here: {"say":"${model}","steps":[]}` };
  },
};
export default {
  async fetch(request, env, ctx) {
    if (new URL(request.url).pathname === "/parse") return Response.json(readAnswer(await request.text()));
    return worker.fetch(request, { ...env, AI }, ctx);
  },
};
