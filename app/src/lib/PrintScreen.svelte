<script lang="ts">
  import Seg from "./Seg.svelte";
  import { onMount, tick } from "svelte";
  import { listen } from "@tauri-apps/api/event";
  import { open } from "@tauri-apps/plugin-dialog";
  import { api, covered, paperName, paperTypeName, type Plan, type PrintCaps, type PrintJob, type Quality, type Scale, type Subset } from "./api";
  import SheetViewer from "./SheetViewer.svelte";

  let { connected, active, actual, deviceKey, locked = $bindable(false), incoming = null, onreceived = () => {} }: {
    connected: boolean;
    active: boolean;
    actual: boolean;
    deviceKey: string;
    locked?: boolean;
    /// Files handed over from elsewhere (Saved scans → Print), taken once.
    incoming?: string[] | null;
    onreceived?: () => void;
  } = $props();

  const PREVIEWS = 60;
  const VIEW_DPI = 110;
  const printable = ["pdf", "jpg", "jpeg", "png"];

  let files = $state<string[]>([]);
  let caps = $state<PrintCaps | null>(null);
  let ranges = $state("");
  let reverse = $state(false);
  let nup = $state(1);
  let scaleMode = $state<"Fit" | "Actual" | "Percent">("Fit");
  let pct = $state(100);
  let copies = $state(1);
  let collate = $state(true);
  // Colour, the printer's own gray, or our clean black on white (paper whitened, ink kept dark).
  let tone = $state<"Colour" | "Gray" | "B&W">("Colour");
  const color = $derived(tone === "Colour");
  const clean = $derived(tone === "B&W");
  let media = $state("iso_a4_210x297mm");
  let quality = $state<Quality>("Normal");
  let mediaType = $state<string | null>(null);
  let borderless = $state(false);
  let twoSided = $state(false);

  let plan = $state<Plan | null>(null);
  // Picked pages across all files, in order; the Range field mirrors it.
  let sel = $state<boolean[]>([]);
  let anchor = 0;
  let planError = $state("");
  let previews = $state<string[]>([]);
  // Pages: pick what to print. Sheets: what comes out of the printer (N-up, odd/even, order).
  let view = $state<"Pages" | "Sheets">("Pages");
  let sheetPreviews = $state<string[]>([]);
  let busy = $state("");
  let flip = $state(false);
  let planning = $state(false);
  let sheetFile = $state("");
  let recovery = $state<{ job: PrintJob; count: number; accepted: number; label: string } | null>(null);
  let resumeAt = $state(1);
  let accepted = 0;
  let target = $state("");
  const frozen = $derived(!!busy || flip || !!recovery);
  $effect(() => { locked = frozen; });
  const fixedSheet = $derived(!!sheetFile && files.includes(sheetFile));
  let viewing = $state<{ of: "Pages" | "Sheets"; index: number } | null>(null);
  let log = $state<{ ok: boolean; text: string } | null>(null);

  const scale = $derived<Scale>(nup > 1 ? "Fit" : scaleMode === "Percent" ? { Percent: pct } : scaleMode);
  const papers = $derived((caps?.media ?? ["iso_a4_210x297mm", "na_letter_8.5x11in"]).filter((m) => !m.startsWith("custom_")));
  const qualities = $derived<Quality[]>(caps?.qualities.length ? caps.qualities : ["Draft", "Normal", "High"]);

  function job(over: Partial<PrintJob> = {}): PrintJob {
    return {
      files: $state.snapshot(files), ranges, subset: "All", reverse, nup, scale, collate, clean,
      opts: { copies, color, media, scaling: "fit", quality, media_type: mediaType, borderless: borderless && !!caps?.borderless },
      ...over,
    };
  }

  $effect(() => {
    if (!connected || !active || frozen) return;
    const key = deviceKey;
    let stale = false;
    Promise.all([api.printCaps(), api.printDefaults()]).then(([c, defaults]) => {
      if (stale) return;
      if (key !== lastDevice && defaults) {
        if (!fixedSheet) media = defaults.media;
        mediaType = defaults.media_type ?? null;
        tone = defaults.color ? "Colour" : defaults.clean ? "B&W" : "Gray";
        quality = defaults.quality;
      }
      lastDevice = key;
      caps = c;
      if (!c.media.includes(media)) media = c.media_default;
      if (mediaType && !c.media_types.includes(mediaType)) mediaType = null;
      if (!c.color && tone === "Colour") tone = "Gray";
      if (c.qualities.length && !c.qualities.includes(quality)) quality = c.qualities[0];
    }).catch(() => {});
    return () => { stale = true; };
  });
  let lastDevice = $state("");

  const none = $derived(sel.length > 0 && !sel.some(Boolean));

  // Re-plan shortly after any setting changes.
  $effect(() => {
    const j = job();
    const sheets = view === "Sheets";
    if (frozen) return;
    planning = true;
    if (!j.files.length || none) {
      planning = false;
      plan = null;
      return;
    }
    let stale = false;
    const t = setTimeout(async () => {
      try {
        const p = await api.printPlan(j);
        if (stale) return;
        plan = p;
        planning = false;
        planError = "";
        if (!sheets) return;
        await fill(j, p.order.length, sheetPreviews, (l) => (sheetPreviews = l), () => stale);
      } catch (e) {
        if (!stale) { planning = false; plan = null; planError = String(e); }
      }
    }, 250);
    return () => { stale = true; clearTimeout(t); };
  });

  // Swap each tile's image as soon as it's ready; the old one stays up until then.
  async function fill(j: PrintJob, count: number, old: string[], set: (l: string[]) => void, stale: () => boolean) {
    const n = Math.min(count, PREVIEWS);
    const urls = old.slice(0, n);
    old.slice(n).forEach((u) => u && URL.revokeObjectURL(u));
    set(urls);
    await Promise.all(Array.from({ length: n }, async (_, i) => {
      const u = await api.printPreview(j, i).catch(() => "");
      if (stale()) return u && URL.revokeObjectURL(u);
      if (urls[i]) URL.revokeObjectURL(urls[i]);
      urls[i] = u;
      set([...urls]);
    }));
  }

  // Every page, one per sheet; built by hand so picking pages (ranges) doesn't re-render every preview.
  function pagesJob(): PrintJob {
    return {
      files: $state.snapshot(files), ranges: "", subset: "All", reverse: false, nup: 1, scale, collate: true, clean,
      opts: { copies: 1, color, media, scaling: "fit", quality, media_type: mediaType, borderless: borderless && !!caps?.borderless },
    };
  }

  // The preview shows every page, one per tile, so pages can be picked by clicking.
  $effect(() => {
    const j = pagesJob();
    if (!j.files.length) {
      sel = [];
      previews.concat(sheetPreviews).forEach(url => { if (url) URL.revokeObjectURL(url); });
      previews = [];
      sheetPreviews = [];
      return;
    }
    let stale = false;
    const t = setTimeout(async () => {
      try {
        const p = await api.printPlan(j);
        if (stale) return;
        if (p.pages !== sel.length) setSel(Array(p.pages).fill(true));
        await fill(j, p.order.length, previews, (l) => (previews = l), () => stale);
      } catch (e) {
        if (!stale) planError = String(e);
      }
    }, 250);
    return () => { stale = true; clearTimeout(t); };
  });

  // "1-3, 7" for the picked pages; empty when every page is picked.
  function toRanges(s: boolean[]) {
    if (s.every(Boolean)) return "";
    const out: string[] = [];
    for (let i = 0; i < s.length; i++) {
      if (!s[i]) continue;
      let j = i;
      while (s[j + 1]) j++;
      out.push(i === j ? `${i + 1}` : `${i + 1}-${j + 1}`);
      i = j;
    }
    return out.join(", ");
  }

  // Same rules as the printer side: blank = all, open ends allowed. Null while half-typed.
  function fromRanges(text: string, n: number): boolean[] | null {
    const parts = text.split(",").map((p) => p.trim()).filter(Boolean);
    if (!parts.length) return Array(n).fill(true);
    const s = Array(n).fill(false);
    for (const part of parts) {
      const [a, b] = part.includes("-") ? part.split("-").map((x) => x.trim()) : [part, part];
      const lo = a ? Number(a) : 1;
      const hi = b ? Number(b) : n;
      if (!Number.isInteger(lo) || !Number.isInteger(hi) || lo < 1 || lo > hi || lo > n) return null;
      for (let i = lo - 1; i < Math.min(hi, n); i++) s[i] = true;
    }
    return s;
  }

  function setSel(s: boolean[]) {
    sel = s;
    ranges = toRanges(s);
  }

  function pickPreset(v: Subset) {
    setSel(sel.map((_, i) => v === "All" || (v === "Odd") === (i % 2 === 0)));
  }

  const preset = $derived.by<Subset | null>(() => {
    if (sel.every(Boolean)) return "All";
    for (const v of ["Odd", "Even"] as const) if (sel.every((on, i) => on === ((v === "Odd") === (i % 2 === 0)))) return v;
    return null;
  });

  // Click toggles a page; shift-click sets the run from the last clicked page to this one.
  function toggle(i: number, e: MouseEvent) {
    const s = [...sel];
    if (e.shiftKey) {
      const on = !s[i];
      for (let k = Math.min(anchor, i); k <= Math.max(anchor, i); k++) s[k] = on;
    } else s[i] = !s[i];
    anchor = i;
    setSel(s);
  }

  $effect(() => {
    if (!incoming) return;
    if (frozen) return;
    files = [...incoming];
    sheetFile = actual ? incoming[0] : "";
    sel = [];
    ranges = "";
    plan = null;
    anchor = 0;
    log = null;
    planError = "";
    nup = 1;
    reverse = twoSided = borderless = false;
    copies = 1;
    scaleMode = actual ? "Actual" : "Fit";
    if (actual) media = caps?.media.find(m => m === "iso_a4_210x297mm") ?? caps?.media_default ?? "iso_a4_210x297mm";
    view = actual ? "Sheets" : "Pages";
    onreceived();
  });

  export function discardUnder(dir: string) {
    if (!files.some(f => f.startsWith(dir))) return;
    files = files.filter(f => !f.startsWith(dir));
    previews.concat(sheetPreviews).forEach(url => { if (url) URL.revokeObjectURL(url); });
    previews = [];
    sheetPreviews = [];
    sel = [];
    sheetFile = "";
    ranges = "";
    plan = null;
    log = null;
    planError = "";
  }

  function add(paths: string[]) {
    const ok = paths.filter((p) => printable.includes(p.split(".").pop()?.toLowerCase() ?? ""));
    files = [...files, ...ok.filter((p) => !files.includes(p))];
    if (ok.length < paths.length) log = { ok: false, text: "Only PDFs, JPEGs and PNGs can be printed." };
  }

  async function pick() {
    const r = await open({ multiple: true, filters: [{ name: "PDF and images", extensions: printable }] });
    if (r) add(Array.isArray(r) ? r : [r]);
  }

  // Window drag-drop is off (it breaks page reordering), so files arrive as bytes and get staged.
  let dragging = $state(false);
  const hasFiles = (e: DragEvent) => !!e.dataTransfer?.types.includes("Files");

  function dragover(e: DragEvent) {
    if (!hasFiles(e) || frozen) return;
    e.preventDefault();
    dragging = true;
  }

  function dragleave(e: DragEvent) {
    if (!(e.currentTarget as Node).contains(e.relatedTarget as Node | null)) dragging = false;
  }

  async function drop(e: DragEvent) {
    if (!hasFiles(e) || frozen) return;
    e.preventDefault();
    dragging = false;
    const all = [...(e.dataTransfer?.files ?? [])];
    const ok = all.filter((f) => printable.includes(f.name.split(".").pop()?.toLowerCase() ?? ""));
    if (!ok.length) return void (log = { ok: false, text: "Only PDFs, JPEGs and PNGs can be printed." });
    try {
      add(await Promise.all(ok.map(api.stageFile)));
      if (ok.length < all.length) log = { ok: false, text: "Only PDFs, JPEGs and PNGs can be printed." };
    } catch (err) {
      log = { ok: false, text: String(err) };
    }
  }

  // Reordering detaches the row, which drops focus; put it back on the same row's control.
  async function move(i: number, d: number, e: MouseEvent) {
    const j = i + d;
    if (j < 0 || j >= files.length) return;
    const button = e.currentTarget as HTMLButtonElement;
    const f = [...files];
    [f[i], f[j]] = [f[j], f[i]];
    files = f;
    await tick();
    const row = button.closest("li");
    (button.disabled ? row?.querySelector<HTMLButtonElement>("button:not(:disabled)") : button)?.focus();
  }

  let stopping = $state(false);
  async function stop() {
    stopping = true;
    busy = "Stopping";
    await api.stopJob().catch(() => {});
  }
  const failed = (e: unknown) => (String(e) === "stopped" ? { ok: true, text: "Stopped sending. The printer may have started some sheets." } : { ok: false, text: String(e) });

  async function send(j: PrintJob, label: string, skip = 0) {
    accepted = skip;
    target = deviceKey;
    recovery = null;
    busy = label;
    log = null;
    try {
      const n = await api.print(j, skip);
      log = { ok: true, text: `Printer accepted ${n} ${n === 1 ? "job" : "jobs"}.` };
      return true;
    } catch (e) {
      log = failed(e);
      const count = (j.subset === "All" ? plan!.sheets : Math.ceil(plan!.sheets / 2)) * j.opts.copies;
      recovery = { job: j, count, accepted, label };
      resumeAt = Math.min(count, accepted + 1);
      return false;
    } finally {
      busy = "";
      stopping = false;
    }
  }

  async function resume() {
    if (!recovery) return;
    const { job, label } = recovery;
    if (await send($state.snapshot(job), label, resumeAt - 1) && job.subset === "Odd") flip = true;
  }

  async function print() {
    if (!printableNow) return;
    if (!duplex) return send(job(), "Printing");
    if (await send(job({ subset: "Odd" }), "Printing fronts")) flip = true;
  }

  async function backs() {
    flip = false;
    await send(job({ subset: "Even", reverse: !reverse }), "Printing backs");
  }

  function onkey(e: KeyboardEvent) {
    if (!active || frozen || covered()) return;
    if (!e.metaKey) {
      if (e.key !== " " || e.target instanceof HTMLInputElement || (e.target as Element).closest?.('[role="radiogroup"]') || !files.length) return;
      if (view === "Pages" && sel.length) viewing = { of: "Pages", index: Math.min(anchor, sel.length - 1) };
      else if (view === "Sheets" && plan) viewing = { of: "Sheets", index: 0 };
      else return;
      return e.preventDefault();
    }
    if (e.key === "o") pick();
    else if ((e.key === "p" || e.key === "Enter") && connected && plan && !none && !flip) print();
    else return;
    e.preventDefault();
  }

  onMount(() => {
    const un = listen<{ done: number; total: number }>("print-progress", (e) => {
      if (busy) accepted = e.payload.done;
      if (busy && !stopping) busy = busy.replace(/ \d+\/\d+$/, "") + ` ${e.payload.done}/${e.payload.total}`;
    });
    return () => {
      un.then((f) => f());
      previews.forEach((u) => u && URL.revokeObjectURL(u));
      sheetPreviews.forEach((u) => u && URL.revokeObjectURL(u));
    };
  });

  const name = (p: string) => p.split("/").pop();
  const duplex = $derived(twoSided && !!plan && plan.sheets > 1);
  const sheetsOut = $derived(plan ? (duplex ? Math.ceil(plan.sheets / 2) : plan.sheets) * Math.max(1, copies) : 0);
  const sheetCaption = (i: number) => {
    const side = plan?.order[i] ?? i;
    return duplex ? `Sheet ${Math.floor(side / 2) + 1} · ${side % 2 ? "Back" : "Front"}` : `Sheet ${i + 1}`;
  };
  const showSheets = () => { if (files.length) view = "Sheets"; };
  const paperSize = $derived.by(() => {
    const m = media.match(/_([\d.]+)x([\d.]+)(mm|in)$/);
    const k = m?.[3] === "in" ? 25.4 : 1;
    return m ? { w: +m[1] * k, h: +m[2] * k } : { w: 210, h: 297 };
  });
  const paperRatio = $derived(`${paperSize.w} / ${paperSize.h}`);
  const wrongPaper = $derived(fixedSheet && scaleMode === "Actual" && nup === 1 && (paperSize.w < 209.9 || paperSize.h < 296.9));
  const printableNow = $derived(connected && !frozen && !planning && !!plan && !none && !wrongPaper && Number.isInteger(copies) && copies > 0 && copies <= (caps?.max_copies ?? 99));
  // Where the printer stops printing (`PRINTER_MARGIN_MM` in core), outlined so its blank edge
  // doesn't read as part of the document.
  const MARGIN_MM = 3;
  const edge = $derived(borderless && caps?.borderless ? "" : `inset: ${(MARGIN_MM / paperSize.h) * 100}% ${(MARGIN_MM / paperSize.w) * 100}%`);
</script>

<svelte:window onkeydown={onkey} />

<div class="screen" class:dragging role="region" aria-label="Print" ondragover={dragover} ondragleave={dragleave} ondrop={drop}>
  <header class="topbar">
    <h1>Print</h1>
    {#if none}
      <span class="faint small count">No pages picked</span>
    {:else if plan}
      <span class="faint small count">
        {plan.picked} of {plan.pages} {plan.pages === 1 ? "page" : "pages"} on {sheetsOut} {sheetsOut === 1 ? "sheet" : "sheets"}
      </span>
    {/if}
    <span class="grow"></span>
    <button onclick={pick} disabled={frozen}>Add files…</button>
    <button class="primary" onclick={print} disabled={!printableNow}>
      {duplex ? "Print fronts" : "Print"}
    </button>
  </header>

  <div class="screen-body">
    <div class="screen-main">
      {#if wrongPaper}
        <p class="small warn" role="alert">This sheet needs A4 or larger at 100%. Choose larger paper or select Fit to reduce it.</p>
      {:else if files.length && (scale !== "Fit" || (borderless && caps?.borderless))}
        <p class="small warn">{borderless && caps?.borderless ? "Borderless printing enlarges the page and trims its edges." : "At this scale, content outside the dashed margin may be cut off."}</p>
      {/if}
      {#if files.length}
        <ul class="files" inert={frozen}>
          {#each files as f, i (f)}
            <li>
              <span class="fname" title={f}>{name(f)}</span>
              <button class="ghost small" title="Move up" aria-label="Move {name(f)} up" disabled={i === 0} onclick={(e) => move(i, -1, e)}>↑</button>
              <button class="ghost small" title="Move down" aria-label="Move {name(f)} down" disabled={i === files.length - 1} onclick={(e) => move(i, 1, e)}>↓</button>
              <button class="ghost small" aria-label="Remove {name(f)}" onclick={() => (files = files.filter((x) => x !== f))}>Remove</button>
            </li>
          {/each}
        </ul>
      {/if}

      <div role="status">
      {#if busy || log || planError || flip}
        <div class="status" class:err={(log && !log.ok) || (planError && !busy)}>
          {#if busy}
            <span class="spinner"></span>{busy}…
            <button class="ghost small stop" onclick={stop} disabled={stopping}>Stop</button>
          {:else if recovery}
            <div class="flip">
              <p>{log?.text} {recovery.label} · {recovery.accepted} of {recovery.count} sheets accepted so far. Check the output before resuming. Count from the start of this pass, including all copies.</p>
              <div class="flip-actions">
                <label>Resume at sheet <input type="number" min="1" max={recovery.count} bind:value={resumeAt} /></label>
                <button class="primary" disabled={!connected || target !== deviceKey || !Number.isInteger(resumeAt) || resumeAt < 1 || resumeAt > recovery.count} onclick={resume}>Resume</button>
                <button class="ghost" onclick={() => { recovery = null; log = null; }}>Cancel</button>
              </div>
            </div>
          {:else if flip}
            <div class="flip">
              <p><strong>Fronts accepted.</strong> Wait for all sheets to finish. Put the printed stack back in the paper tray, blank side up as the printer feeds it, top edge first.</p>
              <div class="flip-actions">
                <button class="primary" disabled={!connected || target !== deviceKey} onclick={backs}>Print backs</button>
                <button class="ghost" onclick={() => (flip = false)}>Cancel</button>
              </div>
            </div>
          {:else if planError}
            {planError}
          {:else if log}
            {log.text}
          {/if}
        </div>
      {/if}
      </div>

      {#if !files.length}
        <button class="drop" onclick={pick}>
          <strong>Choose or drop PDFs and images to print</strong>
          <span class="muted">Pick pages, put several on a sheet, or print both sides by hand</span>
        </button>
      {/if}

      {#if files.length && sel.length}
        <Seg class="view" aria-label="Preview" value={view} onchange={(v) => (view = v)} options={[{ value: "Pages" as const, label: "Pages" }, { value: "Sheets" as const, label: "Sheets" }]} />
      {/if}

      {#if files.length && view === "Sheets"}
        {#if plan}
          <ol class="sheets">
            {#each plan.order.slice(0, PREVIEWS) as s, i (i)}
              <li>
                <button class="paper sheet" style="aspect-ratio: {paperRatio}" title="View larger" onclick={() => (viewing = { of: "Sheets", index: i })}>
                  {#if sheetPreviews[i]}<img src={sheetPreviews[i]} alt={sheetCaption(i)} />{/if}
                  {#if edge && sheetPreviews[i]}<span class="edge" style={edge} aria-hidden="true"></span>{/if}
                </button>
                <span class="faint small">{s === null ? "Blank back" : sheetCaption(i)}</span>
              </li>
            {/each}
          </ol>
          {#if plan.order.length > PREVIEWS}
            <p class="faint small more">and {plan.order.length - PREVIEWS} more sheets</p>
          {/if}
        {/if}
      {:else if files.length && sel.length}
        <ol class="sheets">
          {#each sel.slice(0, PREVIEWS) as on, i (i)}
            <li>
              <button class="paper sheet" disabled={frozen} class:off={!on} style="aspect-ratio: {paperRatio}" aria-pressed={on}
                title={on ? "Click to leave out, shift-click for a run, double-click to view" : "Click to print, shift-click for a run, double-click to view"}
                onclick={(e) => toggle(i, e)} ondblclick={() => (viewing = { of: "Pages", index: i })}>
                {#if previews[i]}<img src={previews[i]} alt="Page {i + 1}" />{/if}
                {#if edge && previews[i]}<span class="edge" style={edge} aria-hidden="true"></span>{/if}
                <span class="tick" aria-hidden="true">{on ? "✓" : ""}</span>
              </button>
              <button class="ghost small peek" title="View larger (Space)" aria-label="View page {i + 1}" onclick={() => (viewing = { of: "Pages", index: i })}>
                <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M1.5 8s2.4-4.5 6.5-4.5S14.5 8 14.5 8 12.1 12.5 8 12.5 1.5 8 1.5 8z M8 6.2a1.8 1.8 0 1 0 0 3.6 1.8 1.8 0 0 0 0-3.6z" /></svg>
              </button>
              <span class="faint small">Page {i + 1}</span>
            </li>
          {/each}
        </ol>
        {#if sel.length > PREVIEWS}
          <p class="faint small more">and {sel.length - PREVIEWS} more pages; use Range to pick them</p>
        {/if}
      {/if}
    </div>

    <aside class="pane" inert={frozen}>
      <section>
        <h2 class="group-title">Pages</h2>
        <div class="props">
          <label class="label" for="print-range">Range</label>
          <input id="print-range" type="text" spellcheck="false" placeholder="All, or e.g. 1-3, 7" bind:value={ranges}
            oninput={() => { const s = fromRanges(ranges, sel.length); if (s) sel = s; }} />
          <label class="label" for="print-nup">Per sheet</label>
          <select id="print-nup" bind:value={nup} onchange={showSheets}>
            {#each [1, 2, 4, 6, 9, 16] as n (n)}<option value={n}>{n === 1 ? "1 page" : `${n} pages`}</option>{/each}
          </select>
          <span class="label" id="print-scale">Scale</span>
          {#if nup > 1}
            <span class="small">Fit each page</span>
          {:else}
            <Seg aria-labelledby="print-scale" value={scaleMode} onchange={(v) => { scaleMode = v; showSheets(); }}
              options={[
                { value: "Fit" as const, label: "Fit" },
                { value: "Actual" as const, label: "100%" },
                { value: "Percent" as const, label: "Custom" },
              ]} />
          {/if}
          {#if scaleMode === "Percent" && nup === 1}
            <label class="label" for="print-pct">Percent</label>
            <input id="print-pct" type="number" min="10" max="400" step="5" bind:value={pct} oninput={showSheets} />
          {/if}
          <span class="label" id="print-pick">Pick</span>
          <Seg aria-labelledby="print-pick" value={preset} onchange={pickPreset} options={(["All", "Odd", "Even"] as const).map((v) => ({ value: v, label: v }))} />
          <span class="label">Order</span>
          <label class="check"><input type="checkbox" bind:checked={reverse} onchange={showSheets} /> Last sheet first</label>
        </div>
      </section>

      <section>
        <h2 class="group-title">Two-sided</h2>
        <label class="check"><input type="checkbox" bind:checked={twoSided} onchange={showSheets} disabled={plan?.sheets === 1} /> Print both sides by hand</label>
        <p class="faint small hint">
          {plan?.sheets === 1 ? "Everything fits on one side." : caps?.duplex ? "This printer can also print two-sided on its own." : "Prints the fronts, then asks you to put the stack back for the backs."}
        </p>
      </section>

      <section>
        <h2 class="group-title">Copies</h2>
        <div class="props">
          <label class="label" for="print-copies">Copies</label>
          <input id="print-copies" type="number" min="1" max={caps?.max_copies ?? 99} bind:value={copies} />
          <span class="label">Collate</span>
          <label class="check"><input type="checkbox" bind:checked={collate} disabled={copies < 2} /> Whole sets</label>
        </div>
      </section>

      <section>
        <h2 class="group-title">Paper</h2>
        <div class="props">
          <label class="label" for="print-media">Size</label>
          <select id="print-media" bind:value={media} onchange={showSheets}>
            {#each papers as m (m)}<option value={m}>{paperName(m)}</option>{/each}
          </select>
          {#if caps?.media_types.length}
            <label class="label" for="print-type">Type</label>
            <select id="print-type" bind:value={mediaType}>
              <option value={null}>Printer default</option>
              {#each caps.media_types as t (t)}<option value={t}>{paperTypeName(t)}</option>{/each}
            </select>
          {/if}
          {#if caps?.borderless}
            <span class="label">Edges</span>
            <label class="check"><input type="checkbox" bind:checked={borderless} onchange={showSheets} /> Borderless</label>
          {/if}
          <span class="label" id="print-tone">Colour</span>
          <Seg aria-labelledby="print-tone" value={tone} onchange={(v) => (tone = v)}
            options={[
              { value: "Colour" as const, label: "Colour", disabled: caps ? !caps.color : false, title: "Sheets with no colour on them still print with black ink only" },
              { value: "Gray" as const, label: "Gray", title: "Shades of gray, as the printer renders them" },
              { value: "B&W" as const, label: "B&W", title: "Clean black on white: paper pushed to white, ink kept dark. Best for scanned documents" },
            ]} />
          <span class="label" id="print-quality">Quality</span>
          <Seg aria-labelledby="print-quality" value={quality} onchange={(v) => (quality = v)} options={qualities.map((q) => ({ value: q, label: q }))} />
        </div>
      </section>
    </aside>
  </div>
</div>

{#if viewing?.of === "Pages"}
  {@const j = pagesJob()}
  <SheetViewer count={sel.length} bind:index={viewing.index} caption={(i) => `Page ${i + 1}`}
    render={(i) => api.printPreview(j, i, VIEW_DPI)} onclose={() => (viewing = null)} />
{:else if viewing?.of === "Sheets" && plan}
  {@const j = job()}
  {@const order = plan.order}
  <SheetViewer count={order.length} bind:index={viewing.index} caption={(i) => (order[i] === null ? `Blank back, sheet ${i + 1}` : `Sheet ${i + 1}`)}
    render={(i) => api.printPreview(j, i, VIEW_DPI)} onclose={() => (viewing = null)} />
{/if}

<style>
  .count { margin-left: 4px; }
  .screen-main { padding: 16px 20px 40px; display: grid; gap: 16px; align-content: start; }
  .files { list-style: none; margin: 0; padding: 0; border: 1px solid var(--line); border-radius: 8px; }
  .files li { display: flex; align-items: center; gap: 2px; min-height: 34px; padding: 0 6px 0 12px; }
  .files li + li { border-top: 1px solid var(--line); }
  .fname { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .status { font-size: 0.75rem; color: var(--muted); display: flex; gap: 8px; align-items: center; }
  .status.err { color: var(--danger); }
  .status:has(.spinner) { color: var(--text); }
  .flip { border: 1px solid var(--accent); background: var(--accent-soft); border-radius: 8px; padding: 12px 14px; display: grid; gap: 10px; color: var(--text); font-size: 0.8125rem; }
  .flip-actions input { width: 68px; }
  .flip-actions { display: flex; gap: 6px; }
  .drop {
    min-height: 260px; display: grid; place-content: center; gap: 4px; text-align: center;
    border: 1px dashed var(--line-strong); border-radius: 10px; background: none;
  }
  .screen { position: relative; }
  .dragging::after {
    content: "Drop to add"; position: absolute; inset: 8px; display: grid; place-content: center; pointer-events: none;
    border: 2px dashed var(--accent); border-radius: 12px; background: color-mix(in srgb, var(--bg) 80%, transparent);
    font-weight: 600; z-index: 5;
  }
  .drop:hover:not(:disabled) { background: var(--panel); border-color: var(--accent); }
  .sheets { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(130px, 1fr)); gap: 18px 16px; }
  .sheets li { display: grid; gap: 6px; justify-items: center; position: relative; }
  .peek {
    position: absolute; top: 6px; left: 6px; width: 24px; min-height: 24px; padding: 0; display: grid; place-content: center;
    border-radius: 50%; background: var(--bg); box-shadow: 0 0 0 1px var(--line); opacity: 0; transition: opacity 0.14s var(--ease);
  }
  .peek svg { width: 14px; height: 14px; }
  .sheets li:hover .peek, .peek:focus-visible { opacity: 1; }
  .sheet {
    width: 100%; height: auto; display: grid; position: relative; padding: 0; border: 0; border-radius: 2px; background: var(--paper);
    outline: 2px solid transparent; outline-offset: 3px; transition: opacity 0.15s var(--ease), outline-color 0.15s var(--ease), transform 0.1s var(--ease);
  }
  .sheet:hover { background: var(--paper); outline-color: var(--line-strong); }
  .sheet.off { opacity: 0.35; }
  .screen-main :global(.seg.view) { justify-self: start; }
  .tick {
    position: absolute; top: 6px; right: 6px; width: 18px; height: 18px; border-radius: 50%; display: grid; place-content: center;
    font-size: 0.6875rem; font-weight: 700; color: #fff; background: var(--accent); box-shadow: 0 0 0 1.5px var(--bg);
  }
  .off .tick { background: var(--bg); border: 1.5px solid var(--line-strong); }
  .sheet img { width: 100%; height: 100%; object-fit: contain; display: block; }
  .edge { position: absolute; border: 1px dashed var(--line-strong); pointer-events: none; }
  .more { text-align: center; }
  section { display: grid; gap: 8px; }
  .check { display: flex; gap: 8px; align-items: center; font-size: 0.8125rem; }
  .warn { color: var(--warn); margin-bottom: 10px; }
  .hint { margin-top: -2px; }
</style>
