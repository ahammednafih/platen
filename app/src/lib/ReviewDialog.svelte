<script lang="ts">
  import { onMount } from "svelte";
  import { api, img, type SessionView, type Rect } from "./api";
  import Modal from "./Modal.svelte";
  import CropDialog from "./CropDialog.svelte";

  let { session, index, onclose, ondelete, onextract }: {
    session: SessionView; index: number | null; onclose: () => void;
    ondelete: (indices: number[]) => void; onextract: (items: Rect[]) => void;
  } = $props();

  const page = $derived(index === null ? null : session.pages[index]);
  const title = $derived(page ? "Extract items" : "Review pages");
  let boxes = $state<Rect[]>([]);
  let flags = $state<{ i: number; reason: string }[]>([]);
  let picked = $state<number[]>([]);
  let editing = $state<number | null>(null);
  let loading = $state(true);
  let error = $state("");
  onMount(async () => {
    try {
      if (page) {
        boxes = await api.detectItems(session.dir + "/pages/" + page.file);
        picked = boxes.map((_, i) => i);
      } else {
        const result = await api.reviewPages();
        flags = [
          ...result.blank.map(i => ({ i, reason: "Possibly blank" })),
          ...result.duplicates.map(([i, first]) => ({ i, reason: `Looks like page ${first + 1}` })),
        ].sort((a, b) => a.i - b.i);
      }
    } catch (e) { error = String(e); }
    finally { loading = false; }
  });

  function keep(rect: Rect) {
    const i = editing!;
    boxes[i] = rect;
    if (!picked.includes(i)) picked.push(i);
    editing = null;
  }
</script>

{#if editing !== null && page}
  <CropDialog {page} index={index!} label="Item {editing + 1}" initial={boxes[editing] ?? { x: 0.1, y: 0.1, w: 0.8, h: 0.8 }}
    src={img("pages", page.file, 1200)} onclose={() => editing = null} onapply={keep} />
{:else}
  <Modal label={title} {onclose}>
    <div class="card review">
      <h2>{title}</h2>
      {#if loading}
        <p role="status">Checking {page ? "the scan" : "all pages"}…</p>
      {:else if error}
        <p role="alert">{error}</p>
      {:else if page}
        <p class="muted">Each checked box replaces the page with a separate item. Undo restores the full scan.</p>
        <div class="items">
          <div class="glass">
            <img src={img("pages", page.file, 1000)} alt="Page {index! + 1}" />
            {#each boxes as r, i (i)}
              <button class="box" class:on={picked.includes(i)} aria-label="Adjust item {i + 1}" onclick={() => editing = i}
                style="left:{r.x * 100}%; top:{r.y * 100}%; width:{r.w * 100}%; height:{r.h * 100}%">{i + 1}</button>
            {/each}
          </div>
          <aside>
            {#if !boxes.length}<p>No clear edges found. Add a box for each item.</p>{/if}
            {#each boxes as _, i (i)}
              <div class="row">
                <label><input type="checkbox" value={i} bind:group={picked} /> Item {i + 1}</label>
                <button class="ghost small" onclick={() => editing = i}>Adjust</button>
              </div>
            {/each}
            <button disabled={boxes.length >= 32} onclick={() => editing = boxes.length}>Add box…</button>
          </aside>
        </div>
      {:else if flags.length}
        <p class="muted">Check the pages you want to remove. You can undo the whole change.</p>
        <div class="pages">
          {#each flags as f (f.i)}
            <label>
              <img src={img("pages", session.pages[f.i].file, 440)} alt="Page {f.i + 1}" />
              <span><input type="checkbox" value={f.i} bind:group={picked} /> Page {f.i + 1}</span>
              <span class="muted small">{f.reason}</span>
            </label>
          {/each}
        </div>
      {:else}
        <p>No likely blanks or duplicates found.</p>
      {/if}
      <footer>
        <button class="ghost" onclick={onclose}>Close</button>
        {#if page}
          <button class="primary" disabled={!picked.length} onclick={() => onextract(boxes.filter((_, i) => picked.includes(i)))}>Extract {picked.length}</button>
        {:else if flags.length}
          <button class="danger" disabled={!picked.length} onclick={() => ondelete([...picked].sort((a,b) => a - b))}>Remove {picked.length}</button>
        {/if}
      </footer>
    </div>
  </Modal>
{/if}

<style>
  .review { width: min(760px, 94vw); max-height: 94vh; overflow: auto; padding: 18px; display: grid; gap: 14px; }
  .items { display: grid; grid-template-columns: minmax(0, 1fr) 174px; gap: 16px; align-items: start; }
  .glass { display: grid; position: relative; justify-self: center; }
  .glass img { max-width: 100%; max-height: 56vh; }
  .box { position: absolute; display: flex; align-items: start; justify-content: start; padding: 2px; min-height: 0; border: 2px dashed var(--muted); color: #222; background: #fff6; }
  .box.on { border: 2px solid var(--accent); background: color-mix(in srgb, var(--accent) 15%, transparent); color: #111; text-shadow: 0 0 3px white; }
  aside { display: grid; gap: 8px; max-height: 56vh; overflow: auto; }
  footer, .row { display: flex; justify-content: space-between; align-items: center; }
  .pages { display: grid; gap: 12px; grid-template-columns: repeat(auto-fill, minmax(145px, 1fr)); overflow: auto; max-height: 58vh; }
  .pages label { display: grid; gap: 5px; padding: 8px; background: var(--sunken); border-radius: 6px; }
  .pages img { width: 100%; height: 166px; object-fit: contain; }
</style>
