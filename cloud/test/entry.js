import worker, { Room, Meter, Shelf, Parcel, Depot, readAnswer } from "../src/index.js";

export { Room, Meter, Shelf, Parcel, Depot };
export const AI = {
  async run(model, input) {
    if (input.tools) {
      if (input.messages[0].role !== "system" || input.messages.slice(1).some((m) => m.role === "system")) throw new Error("rules");
      const last = JSON.stringify(input.messages.at(-1).content);
      if (last.includes("USED")) throw new Error("4006: daily free allocation");
      if (last.includes("SEE")) return { choices: [{ message: { content: String(input.messages.at(-1).content.filter((p) => p.type === "image_url").length) } }] };
      if (last.includes("CALL")) return { choices: [{ message: { content: null, tool_calls: [{ id: "a", type: "function", function: { name: "edit", arguments: '{"steps":[]}' } }, { id: "b", type: "function", function: { name: "shell", arguments: "{}" } }, { id: "c", type: "function", function: { name: "look", arguments: "{broken" } }] } }] };
      return { choices: [{ message: { content: "<think>no</think>hello" } }] };
    }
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
