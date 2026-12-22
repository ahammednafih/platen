<script lang="ts">
  import { onMount } from "svelte";
  import { api, img, type PageResult, type PassportLayout, type PassportPart } from "./api";
  import Modal from "./Modal.svelte";
  import Seg from "./Seg.svelte";

  let { at, ondone, oncancel }: {
    at?: number;
    ondone: (r: PageResult) => void;
    oncancel: () => void;
  } = $props();

  const parts: PassportPart[] = ["Cover", "Photo", "Address"];
  const names: Record<PassportPart, string> = { Cover: "Front cover", Photo: "Photo page", Address: "Address page" };
  const layouts: { value: PassportLayout; label: string; title: string }[] = [
    { value: "OnePage", label: "One page", title: "Cover, photo page and address page on one sheet, actual size" },
    { value: "TwoPages", label: "Two pages", title: "Open spreads at actual size, over two sheets" },
    { value: "Shrunk", label: "One page, smaller", title: "Cover and open spreads on one sheet, about 75% size" },
  ];

  let layout = $state<PassportLayout>("OnePage");
  let scans = $state<string[]>([]);
  let busy = $state("");
  let error = $state("");

  onMount(async () => {
    layout = await api.passportLayout();
  });

  const step = $derived(Math.min(scans.length, 2));
  const part = $derived(parts[step]);
  const spreads = $derived(layout !== "OnePage");

  async function scan(redo = false) {
    const i = redo || scans.length === 3 ? scans.length - 1 : scans.length;
    error = "";
    try {
      if (redo || scans.length < 3) {
        busy = `Scanning the ${names[parts[i]].toLowerCase()}…`;
        scans = [...scans.slice(0, i), await api.passportScan(layout, parts[i])];
      }
      if (scans.length === 3) {
        busy = "Laying out the pages…";
        ondone(await api.passportFinish(layout, scans, at));
      }
    } catch (e) {
      error = String(e);
    } finally {
      busy = "";
    }
  }

  const file = (p: string) => p.split("/").pop()!;
</script>

<Modal label="Passport" onclose={oncancel} dismissible={!busy}>
  <div class="card dialog">
    <header>
      <h2>Passport</h2>
      <ol class="steps">
        {#each parts as p, i (p)}
          <li class:on={i === step} aria-current={i === step ? "step" : undefined}>{i + 1}. {names[p]}</li>
        {/each}
      </ol>
    </header>

    <div class="layout">
      <span id="passport-layout" class="muted">Layout</span>
      <Seg aria-labelledby="passport-layout" value={layout} options={layouts.map((l) => ({ ...l, disabled: scans.length > 0 && l.value !== layout }))} onchange={(v) => (layout = v)} />
    </div>

    <div class="text">
      {#if part === "Cover"}
        <p>Close the passport and put it <strong>front cover</strong> face down in the corner of the glass marked with the arrow.</p>
      {:else if spreads}
        <p>Open the passport at the <strong>{names[part].toLowerCase()}</strong> and put it face down in the corner of the glass, both pages flat.</p>
      {:else}
        <p>Open the passport at the <strong>{names[part].toLowerCase()}</strong> and put that page face down in the corner of the glass.</p>
        <p class="muted">The facing page can lie past it; only the page in the corner is scanned.</p>
      {/if}
      {#if scans.length}
        <div class="thumbs">
          {#each scans as s, i (s)}
            <figure>
              <img src={img("raw", file(s), 200)} alt={names[parts[i]]} />
              <figcaption class="muted">{names[parts[i]]}</figcaption>
            </figure>
          {/each}
        </div>
      {/if}
      {#if error}<p role="alert" class="error">{error}</p>{/if}
    </div>

    <footer>
      <button class="ghost" onclick={oncancel} disabled={!!busy}>Cancel</button>
      <span class="grow"></span>
      {#if scans.length}
        <button onclick={() => scan(true)} disabled={!!busy}>Rescan {names[parts[scans.length - 1]].toLowerCase()}</button>
      {/if}
      <button class="primary" onclick={() => scan()} disabled={!!busy}>{busy || `Scan ${names[part].toLowerCase()}`}</button>
    </footer>
  </div>
</Modal>

<style>
  .dialog { width: min(640px, 92vw); padding: 20px 22px; display: grid; gap: 18px; }
  header { display: flex; justify-content: space-between; align-items: baseline; gap: 12px; }
  .steps { display: flex; gap: 14px; list-style: none; margin: 0; padding: 0; font-size: 0.75rem; color: var(--muted); }
  .steps .on { color: var(--accent); font-weight: 600; }
  .layout { display: flex; align-items: center; gap: 12px; }
  .text p { margin: 0 0 8px; }
  .thumbs { display: flex; gap: 12px; margin-top: 10px; }
  figure { margin: 0; }
  figure img { max-height: 120px; max-width: 180px; border: 1px solid var(--line); border-radius: 4px; display: block; }
  figcaption { font-size: 0.75rem; margin-top: 4px; }
  footer { display: flex; gap: 8px; }
  .grow { flex: 1; }
  .error { color: var(--danger); }
</style>
