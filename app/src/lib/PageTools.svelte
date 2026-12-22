<script lang="ts">
  import Modal from "./Modal.svelte";
  import Seg from "./Seg.svelte";
  import { api, img, type Page, type PageResult } from "./api";

  let { page, index, perspective, onclose, oncorrect, onmarked }: {
    page: Page; index: number; perspective: boolean; onclose: () => void;
    oncorrect: (corners: number[][]) => void; onmarked: (result: PageResult) => void;
  } = $props();

  const names = ["Top left", "Top right", "Bottom right", "Bottom left"];
  const initial = () => [[0, 0], [1, 0], [1, 1], [0, 1]];
  const title = $derived((perspective ? "Correct perspective" : "Mark up") + " · Page " + (index + 1));
  const tools = ["Text", "Date", "Signature", "Highlight", "Redact"];
  type Mark = { tool: string; points: number[][]; text: string; size: number };
  let corners = $state(initial());
  let frame: HTMLDivElement;
  let layer = $state<HTMLCanvasElement>();
  let tool = $state("Text");
  let content = $state("");
  let size = $state(14);
  let marks = $state<Mark[]>([]);
  let current = $state<Mark | null>(null);
  let busy = $state(false);
  let error = $state("");
  const clamp = (v: number) => Math.max(0, Math.min(1, v));
  const ratio = $derived(Math.min(1, 1600 / Math.max(page.w, page.h)));

  function point(e: PointerEvent) {
    const r = frame.getBoundingClientRect();
    return [clamp((e.clientX - r.left) / r.width), clamp((e.clientY - r.top) / r.height)];
  }

  function nudge(e: KeyboardEvent, i: number) {
    const step = e.shiftKey ? 0.02 : 0.002;
    const axis = ["ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown"].indexOf(e.key);
    if (axis === -1) return;
    e.preventDefault();
    const coord = Math.floor(axis / 2);
    corners[i][coord] = clamp(corners[i][coord] + (axis % 2 ? step : -step));
  }

  function draw(canvas: HTMLCanvasElement, edits: Mark[]) {
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("Not enough memory to mark up this page. Try a lower resolution.");
    const { width: w, height: h } = canvas;
    ctx.clearRect(0, 0, w, h);
    for (const { points, tool, text, size } of edits) {
      const [x, y] = points[0];
      const [u, v] = points[points.length - 1];
      if (tool === "Text" || tool === "Date") {
        ctx.font = `${size * page.dpi / 72 * w / page.w}px sans-serif`;
        ctx.fillStyle = "#111";
        ctx.textBaseline = "top";
        ctx.fillText(text, x * w, y * h);
      } else if (tool === "Signature") {
        ctx.beginPath();
        ctx.moveTo(x * w, y * h);
        ctx.strokeStyle = "#173571";
        ctx.lineWidth = Math.max(1, page.dpi / 55 * w / page.w);
        ctx.lineJoin = ctx.lineCap = "round";
        for (const [a, b] of points) ctx.lineTo(a * w, b * h);
        ctx.stroke();
      } else {
        ctx.fillStyle = tool === "Redact" ? "#000" : "rgba(255,210,0,0.38)";
        const left = Math.floor(Math.min(x, u) * w), top = Math.floor(Math.min(y, v) * h);
        ctx.fillRect(left, top, Math.ceil(Math.max(x, u) * w) - left, Math.ceil(Math.max(y, v) * h) - top);
      }
    }
  }

  $effect(() => {
    if (layer) draw(layer, current ? [...marks, current] : marks);
  });

  function start(e: PointerEvent) {
    if (busy || !e.isPrimary || e.button !== 0) return;
    error = "";
    if (tool === "Text" && !content.trim()) { error = "Enter text first."; return; }
    if ((tool === "Text" || tool === "Date") && !(size >= 6 && size <= 96)) { error = "Choose 6 to 96 points."; return; }
    layer!.setPointerCapture(e.pointerId);
    current = { tool, text: tool === "Date" ? new Date().toLocaleDateString() : content, points: [point(e)], size };
  }

  function move(e: PointerEvent) {
    if (!current || !e.isPrimary) return;
    if (current.tool === "Signature") current.points.push(point(e));
    else if (current.tool === "Redact" || current.tool === "Highlight") current.points[1] = point(e);
  }

  function finish(e: PointerEvent) {
    if (!current || !e.isPrimary) return;
    move(e);
    const [a, b] = current.points;
    if (["Highlight", "Redact"].includes(tool) && (a[0] === b[0] || a[1] === b[1])) error = "Drag a box over the area.";
    else marks.push(current);
    current = null;
  }

  async function apply() {
    if (perspective) return oncorrect(corners);
    busy = true;
    error = "";
    const out = document.createElement("canvas");
    try {
      out.width = page.w;
      out.height = page.h;
      draw(out, marks);
      const blob = await new Promise<Blob | null>(resolve => out.toBlob(resolve, "image/png"));
      if (!blob) throw new Error("This page is too large for markup. Try a lower resolution.");
      onmarked(await api.markPage(index, page.file, await blob.arrayBuffer()));
    } catch (e) { error = String(e); }
    finally { out.width = out.height = 0; busy = false; }
  }
</script>

<Modal label={title} {onclose} dismissible={!busy}>
  <div class="card tools">
    <h2>{title}</h2>
    {#if perspective}
      <p class="muted">Drag each handle to a corner of the document, or focus a handle and use the arrow keys.</p>
    {:else}
      <Seg aria-label="Markup tool" value={tool} options={tools.map(value => ({ value, label: value }))} onchange={v => tool = v} />
      {#if tool === "Text" || tool === "Date"}
        <div class="row">
          {#if tool === "Text"}<input type="text" aria-label="Text to add" placeholder="Enter text" bind:value={content} />{/if}
          <label><input type="number" min="6" max="96" aria-label="Font size" bind:value={size} /> pt</label>
          <span class="muted">Click the page to place {tool === "Text" ? "text" : new Date().toLocaleDateString()}.</span>
        </div>
      {:else}
        <p class="muted">{tool === "Signature" ? "Draw your signature on the page." : "Drag a rectangle over the area."}</p>
      {/if}
    {/if}
    <div class="stage">
      <div class="frame" bind:this={frame}>
        <img src={img("pages", page.file, 1600)} alt="Page {index + 1}" draggable="false" />
        {#if perspective}
          <svg viewBox="0 0 1 1" preserveAspectRatio="none" aria-hidden="true">
            <polygon points={corners.map(p => p.join(",")).join(" ")} fill="#4690ef30" stroke="#1972d7" stroke-width="2" vector-effect="non-scaling-stroke" />
          </svg>
          {#each corners as c, i (i)}
            <button class="handle" aria-label="{names[i]} corner" style:left={c[0] * 100 + "%"} style:top={c[1] * 100 + "%"}
              onpointerdown={e => e.currentTarget.setPointerCapture(e.pointerId)}
              onpointermove={e => { if (e.currentTarget.hasPointerCapture(e.pointerId)) corners[i] = point(e); }}
              onkeydown={e => nudge(e, i)}></button>
          {/each}
        {:else}
          <canvas bind:this={layer} width={Math.round(page.w * ratio)} height={Math.round(page.h * ratio)}
            onpointerdown={start} onpointermove={move} onpointerup={finish} onpointercancel={() => current = null}></canvas>
        {/if}
      </div>
    </div>
    {#if tool === "Redact" || marks.some(m => m.tool === "Redact")}
      <p class="small">Applied boxes replace pixels in new exports. The draft keeps the original for undo. Earlier exports are unchanged.</p>
    {/if}
    {#if error}<p role="alert">{error}</p>{/if}
    <footer>
      <button class="ghost" disabled={busy} onclick={onclose}>Cancel</button>
      {#if perspective}
        <button onclick={() => corners = initial()}>Reset</button>
      {:else}
        <button disabled={busy || !marks.length} onclick={() => marks.pop()}>Undo mark</button>
      {/if}
      <button class="primary" disabled={busy || (!perspective && !marks.length)} onclick={apply}>{busy ? "Applying…" : "Apply"}</button>
    </footer>
  </div>
</Modal>

<style>
  .tools { width: min(820px, 94vw); display: grid; gap: 12px; padding: 18px; max-height: 94vh; overflow: auto; }
  .stage { display: grid; place-items: center; padding: 14px; background: var(--sunken); border-radius: 8px; }
  .frame { position: relative; }
  img { display: block; max-width: min(80vw, 740px); max-height: 53vh; }
  svg, canvas { position: absolute; inset: 0; height: 100%; width: 100%; }
  canvas { touch-action: none; cursor: crosshair; }
  .handle { position: absolute; width: 17px; height: 17px; padding: 0; min-height: 0; touch-action: none; transform: translate(-50%, -50%); border-radius: 50%; border: 2px solid #1972d7; background: white; cursor: move; }
  footer, .row { display: flex; align-items: center; gap: 10px; }
  input[type="number"] { width: 64px; }
  .primary { margin-left: auto; }
  [role="alert"] { color: var(--danger); }
</style>
