<script lang="ts">
  import { onDestroy, onMount } from "svelte";
  import { Button } from "@ui-sdk/svelte/button";
  import { api, fileImg, type Layout, type Page, type PageResult, type Rect, type SheetItem } from "./api";
  import Modal from "./Modal.svelte";
  import Seg from "./Seg.svelte";
  import CropDialog from "./CropDialog.svelte";

  type Source = SheetItem & { page: Page; hint?: string };
  let { initial, pages, connected, color = true, at, onclose, onadd, onprint }: {
    initial: Layout["format"]; pages: Page[]; connected: boolean; color?: boolean; at?: number;
    onclose: () => void; onadd?: (r: PageResult) => void; onprint: (pdf: string) => void;
  } = $props();

  const whole = (): Rect => ({ x: 0, y: 0, w: 1, h: 1 });
  const isCard = $derived(initial === "Card");
  const isPhoto = $derived(initial === "Photo");
  let items = $state<Source[]>([]);
  let columns = $state(2);
  let repeat = $state(1);
  let gap = $state(8);
  let margin = $state(10);
  let center = $state(true);
  let marks = $state(false);
  let width = $state(35);
  let height = $state(45);
  let busy = $state("Preparing pages");
  let error = $state("");
  let warning = $state("");
  let cropping = $state<number | null>(null);
  let preview = $state("");
  let preparing = $state(false);
  let scanned = false;
  const ready = $derived(isCard ? items.length === 2 : items.length === pages.length && items.length > 0);
  const blocked = $derived(!!busy || !ready || preparing || !!warning || !preview);
  const layout = $derived<Layout>({
    format: initial, columns, repeat, gap, margin, center, marks, width, height,
    items: items.map(({ path, crop, turns, angle }) => ({ path, crop: { ...crop }, turns, angle })),
  });
  const name = (i: number) => isCard ? i ? "Back" : "Front" : `Page ${i + 1}`;

  async function source(page: Page): Promise<Source> {
    const path = page.file;
    const item: Source = { page, path, crop: whole(), turns: 0, angle: 0 };
    if (!isCard) return item;
    const [w, h, angle, bounds] = await api.inspectCard(path);
    item.page = { ...page, w, h };
    const ratio = Math.max(w, h) / Math.min(w, h);
    if (Math.abs(ratio - 85.6 / 54) < 0.025) {
      item.turns = h > w ? 1 : 0;
    } else if (bounds && (w / page.dpi > 4 || (bounds.w * bounds.h > 0.67))) {
      item.crop = bounds;
      item.angle = Math.round(angle * 10) / 10;
      item.turns = bounds.h * h > bounds.w * w ? 1 : 0;
    } else {
      const cw = 85.6 * page.dpi / 25.4 / w, ch = 54 * page.dpi / 25.4 / h;
      if (cw <= 1 && ch <= 1) item.crop = { x: (1 - cw) / 2, y: (1 - ch) / 2, w: cw, h: ch };
      item.hint = "Check the crop. Card edges weren’t clear.";
    }
    return item;
  }

  onMount(async () => {
    if (isPhoto) { columns = 4; repeat = 8; marks = true; gap = 5; }
    try {
      for (const page of pages) items.push(await source(page));
    } catch (e) { error = String(e); }
    finally { busy = ""; }
  });
  onDestroy(() => {
    if (scanned) api.copyReset();
  });

  async function scan(i: number) {
    busy = `Scanning ${name(i).toLowerCase()}`;
    error = "";
    scanned = true;
    try {
      const path = await api.copyScan({ Size: "Card" }, color);
      items[i] = await source({ file: path, kind: "A4", dpi: 300, w: 0, h: 0, secs: 0 });
    } catch (e) { error = String(e); }
    finally { busy = ""; }
  }

  $effect(() => {
    if (!ready) return;
    const spec = $state.snapshot(layout);
    preparing = true;
    warning = "";
    let stale = false;
    let url = "";
    const timer = setTimeout(async () => {
      try {
        if (spec.items.some(i => !Number.isFinite(i.angle) || Math.abs(i.angle) > 15)) throw "Choose an angle from −15° to 15°.";
        if (![spec.width, spec.height, spec.margin, spec.gap, spec.repeat, spec.columns].every(Number.isFinite) || ![spec.columns, spec.repeat].every(Number.isInteger)) throw "Check the values for this sheet.";
        url = await api.layoutPreview(spec);
        if (stale) URL.revokeObjectURL(url);
        else preview = url;
      } catch (e) {
        if (!stale) { preview = ""; warning = String(e); }
      } finally {
        if (!stale) preparing = false;
      }
    }, 160);
    return () => { stale = true; clearTimeout(timer); if (url) URL.revokeObjectURL(url); };
  });

  async function finish(action: "save" | "print" | "add") {
    if (blocked) return;
    busy = "Preparing sheet";
    error = "";
    const spec = $state.snapshot(layout);
    try {
      if (action === "add") {
        onadd?.(await api.addLayout(spec, at));
      } else {
        const file = await api.layoutPdf(spec, action === "save");
        if (file && action === "print") onprint(file);
        else if (file) onclose();
      }
    } catch (e) { error = String(e); }
    finally { busy = ""; }
  }
</script>

{#if cropping !== null}
  {@const item = items[cropping]}
  <CropDialog page={item.page} index={cropping} src={fileImg(item.path, 0, 1400)} initial={item.crop}
    angle={item.angle} label="Crop {name(cropping).toLowerCase()}" onclose={() => cropping = null}
    onapply={(r) => { item.crop = r; item.hint = ""; cropping = null; }} />
{:else}
  <Modal label={isCard ? "ID card" : isPhoto ? "Photo sheet" : "Combine pages"} {onclose} dismissible={!busy}>
    <div class="card layout">
      <header>
        <h2>{isCard ? "ID card" : isPhoto ? "Photo sheet" : "Combine pages"}</h2>
        <span class="muted small">A4 · 210 × 297 mm</span>
      </header>
      <div class="workspace">
        <section class="canvas">
          {#if ready && preview && !warning}
            <img class:pending={preparing} src={preview} alt="Final A4 sheet" />
          {:else if warning}
            <p class="warn" role="alert">{warning}</p>
          {:else if isCard && !ready && !busy}
            <div class="guide">
              <div class="glass"><span>{name(items.length)}</span></div>
              <p>{items.length ? "Turn the card over." : "Place the card face down."} Centre it in the 90 × 60 mm area at the marked corner of the glass, long edge across.</p>
              <Button class="primary" disabled={!connected} onclick={() => scan(items.length)}>Scan {name(items.length).toLowerCase()}</Button>
              {#if !connected}<p class="muted">Waiting for a scanner.</p>{/if}
            </div>
          {:else if error && !busy}
            <span class="muted">Unable to load all the selected pages.</span>
          {:else}
            <span class="spinner"></span>
          {/if}
        </section>
        <div class="options">
          {#if isCard}
            <Seg aria-label="Card arrangement" value={columns} onchange={v => columns = v}
              options={[{value: 2, label: "Side by side"}, {value: 1, label: "Stacked"}]} />
            <span class="muted small">Each side fits within 85.6 × 54 mm. Check the edges before printing.</span>
          {/if}
          {#each items as item, i (item.path)}
            <div class="source">
              <img src={fileImg(item.path, 0, 200)} alt={name(i)} />
              <div>
                <strong>{name(i)}</strong>
                <div class="tools">
                  <Button class="ghost small" aria-label="Crop {name(i)}" disabled={!!busy} onclick={() => cropping = i}>Crop</Button>
                  <Button class="ghost small" aria-label="Rotate {name(i)}" disabled={!!busy} onclick={() => item.turns = (item.turns + 1) % 4}>Rotate</Button>
                  {#if isCard}
                    <Button class="ghost small" aria-label="Retake {name(i)}" disabled={!connected || !!busy} onclick={() => scan(i)}>Retake</Button>
                  {/if}
                </div>
              </div>
            </div>
            {#if isCard}
              <label class="small">{name(i)} angle (°) <input type="number" min="-15" max="15" step="0.1" bind:value={item.angle} /></label>
            {/if}
            {#if item.hint}<span class="small warn">{item.hint}</span>{/if}
          {/each}
          {#if isCard && ready}
            <Button disabled={!!busy} onclick={() => items = [...items].reverse()}>Swap sides</Button>
          {/if}
          {#if !isCard}
            <label>Columns <input type="number" min="1" max="8" bind:value={columns} /></label>
          {/if}
          {#if isPhoto}
            <label>Photo width (mm) <input type="number" min="5" max="202" bind:value={width} /></label>
            <label>Photo height (mm) <input type="number" min="5" max="289" bind:value={height} /></label>
            <span class="small muted">Photos are cropped from the centre to fill each frame.</span>
          {/if}
          <label>{isCard ? "Pairs" : "Sets"} per sheet <input type="number" min="1" max="32" bind:value={repeat} /></label>
          <label>Gap (mm) <input type="number" min="0" max="40" bind:value={gap} /></label>
          <label>Minimum margin (mm) <input type="number" min="4" max="60" bind:value={margin} /></label>
          <Seg aria-label="Vertical alignment" value={center} onchange={v => center = v}
            options={[{value: false, label: "Top"}, {value: true, label: "Centre"}]} />
          <label class="check"><input type="checkbox" bind:checked={marks} /> Cut marks</label>
        </div>
      </div>
      {#if error}<span class="error" role="alert">{error}</span>{/if}
      <footer>
        <Button class="ghost" disabled={!!busy} onclick={onclose}>Cancel</Button>
        <span role="status" class="muted small">{busy || (preparing ? "Updating…" : "")}</span>
        <span class="grow"></span>
        {#if onadd}<Button disabled={blocked} onclick={() => finish("add")}>Add to scan</Button>{/if}
        <Button disabled={blocked} onclick={() => finish("save")}>Save PDF…</Button>
        <Button class="primary" disabled={blocked} onclick={() => finish("print")}>Open in Print</Button>
      </footer>
    </div>
  </Modal>
{/if}

<style>
  .layout { width: min(820px, 94vw); padding: 18px; display: grid; gap: 14px; max-height: 94vh; overflow: auto; }
  header, footer, .source, .tools { display: flex; align-items: center; gap: 8px; }
  header { justify-content: space-between; }
  .workspace { display: grid; grid-template-columns: minmax(0, 1fr) 284px; height: min(62vh, 580px); gap: 18px; }
  .canvas { display: grid; place-items: center; background: var(--sunken); border-radius: 8px; padding: 14px; min-height: 0; grid-template-rows: minmax(0, 1fr); }
  .canvas img { height: 100%; max-width: 100%; object-fit: contain; filter: drop-shadow(0 1px 2px rgb(0 0 0 / 18%)); }
  .pending { opacity: 0.6; }
  .options { display: grid; align-content: start; gap: 12px; overflow: auto; padding: 2px 8px 6px 2px; }
  .options label:not(.check) { display: flex; justify-content: space-between; align-items: center; }
  input[type=number] { width: 70px; }
  .source { border-bottom: 1px solid var(--line); padding: 4px 0 8px; }
  .source img { width: 56px; height: 48px; object-fit: contain; }
  .tools { gap: 0; }
  .tools :global(button) { padding: 0 6px; }
  .guide { display: grid; gap: 16px; justify-items: center; max-width: 295px; line-height: 1.45; text-align: center; }
  .glass { width: 120px; height: 150px; border: 5px solid var(--line-strong); border-radius: 6px; text-align: left; padding: 2px; }
  .glass span { display: inline-grid; place-items: center; width: 48px; height: 30px; color: var(--accent); border: 1px solid; background: var(--accent-soft); font-size: 0.75rem; }
  .grow { flex: 1; }
  .warn { color: var(--warn); }
  .error { color: var(--danger); }
</style>
