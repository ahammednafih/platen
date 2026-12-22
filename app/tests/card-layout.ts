import { createAgent } from "@ui-sdk/svelte/agent";
import { mount, unmount } from "svelte";
import LayoutDialog from "../src/lib/LayoutDialog.svelte";
import { api, type Layout, type Page } from "../src/lib/api";
import "../src/app.css";

const agent = createAgent();
const results = document.querySelector("pre")!;
const check = (ok: boolean, message: string) => { if (!ok) throw new Error(message); };
const page = (file: string): Page => ({ file, dpi: 300, w: 1011, h: 638, secs: 0, kind: "A4" });

let render: Layout;
let output = "";
api.inspectCard = async () => [1011, 638, 0, null];
api.layoutPreview = async spec => {
  render = spec;
  return URL.createObjectURL(new Blob(['<svg xmlns="http://www.w3.org/2000/svg" width="210" height="297"/>'], { type: "image/svg+xml" }));
};
api.layoutPdf = async () => "test.pdf";

const dialog = mount(LayoutDialog, {
  target: document.querySelector("main")!,
  props: {
    initial: "Card", pages: [page("front"), page("back")], connected: false,
    onprint: path => output = path, onclose: () => {},
  },
});
const pause = () => new Promise(resolve => setTimeout(resolve, 350));
const labels = ["Crop Front", "Rotate Back", "Swap sides", "Card arrangement", "Vertical alignment", "Save PDF…", "Open in Print"];
async function act(ref: string, action = "press", args: string[] = []) {
  const r = await agent.act({ steps: [{ ref, action, args }] });
  check(r.ok, r.error?.message ?? ref);
  await pause();
}

async function test() {
  await pause();
  const entries = agent.snapshot().filter(e => !e.offPage && e.component !== "more");
  for (const e of entries) check(!!e.label, `Unnamed ${e.component}`);
  for (const label of labels) check(entries.some(e => e.label === label), `Missing ${label}`);
  check(render.columns === 2 && render.items[0].path === "front", "Front and back must start side by side");
  await act("Swap sides");
  check(render.items[0].path === "back", "Swap did not update the preview");
  await act("Rotate Back");
  check(render.items[1].turns === 1, "Rotation did not update the second side");
  await act("Card arrangement", "setValue", ["Stacked"]);
  check(render.columns === 1, "Expected a stacked sheet");
  await act("Open in Print");
  check(output === "test.pdf", "Print should receive the prepared PDF");
  return "Passed card layout controls, side order, rotation, stacking and Print handoff.";
}

test().catch(e => String(e) + "\n" + JSON.stringify(agent.snapshot(), null, 2)).then(async message => {
  await unmount(dialog);
  results.textContent = message;
});
