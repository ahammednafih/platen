<script lang="ts">
  import { onMount } from "svelte";
  import Modal from "./Modal.svelte";
  import { api, fileImg, type Draft, type SessionView } from "./api";

  let { onopen }: { onopen: (s: SessionView) => void } = $props();

  let drafts = $state<Draft[]>([]);
  let temporary = $state(false);
  let name = $state("");
  let error = $state("");
  let confirming = $state<string[]>([]);
  let query = $state("");
  let chosen = $state<string[]>([]);
  let deleting = $state(false);
  let loading = $state(true);
  let opening = $state(false);
  const visible = $derived(drafts.filter(d => d.name.toLowerCase().includes(query.trim().toLowerCase())));

  async function remove() {
    deleting = true;
    error = "";
    try {
      for (const n of confirming) {
        drafts = await api.deleteDraft(n);
        chosen = chosen.filter(name => name !== n);
      }
    } catch (e) { error = String(e); }
    finally { deleting = false; confirming = []; }
  }

  async function open(n?: string, ephemeral = false) {
    error = "";
    if (opening) return;
    opening = true;
    try {
      onopen(await api.openSession(n, ephemeral));
    } catch (e) {
      error = String(e);
    } finally { opening = false; }
  }

  onMount(async () => {
    try { drafts = await api.drafts(); } catch (e) { error = String(e); }
    finally { loading = false; }
  });

  const when = (secs: number) =>
    new Date(secs * 1000).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
</script>

<div class="screen">
<header class="topbar"><h1>Scan</h1></header>
<div class="start">
  <div class="new">
    <span class="tile" aria-hidden="true"><svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round" stroke-linecap="round"><path d="M3.5 2.5h6l3 3v8h-9z M9.5 2.5v3h3 M1.5 9h13" /></svg></span>
    <h2>New scan</h2>
    <p class="muted">{temporary ? "Closing this scan or quitting removes its working files. Exports are kept." : "Pages are saved as you go, so you can close the app and come back to a draft."}</p>
    <form onsubmit={(e) => { e.preventDefault(); open(name, temporary); }}>
      <input type="text" aria-label="Scan name" placeholder="Name (optional, e.g. passport-renewal)" bind:value={name} />
      <button class="primary" disabled={opening}>{opening ? "Opening…" : "Start"}</button>
    </form>
    <label class="check"><input type="checkbox" bind:checked={temporary} /> Temporary scan</label>
    {#if error}<p role="alert" class="error">{error}</p>{/if}
  </div>

  <div class="drafts">
    <h3>Drafts{#if drafts.length} <span class="count">{drafts.length}</span>{/if}</h3>
    {#if loading}
      <p class="muted" role="status">Loading drafts…</p>
    {:else if drafts.length}
      <div class="actions">
        <input type="search" aria-label="Search drafts" placeholder="Search drafts" bind:value={query} oninput={() => chosen = []} />
        {#if chosen.length}
          <button class="ghost small" onclick={() => chosen = []}>Clear</button>
          <button class="danger small" onclick={() => confirming = [...chosen]}>Delete {chosen.length}…</button>
        {:else if visible.length}
          <button class="ghost small" onclick={() => chosen = visible.map(d => d.name)}>Select all</button>
        {/if}
      </div>
      {#if !visible.length}<p class="muted">No matching drafts.</p>{/if}
      <ul>
        {#each visible as d (d.name)}
          <li class="row">
            <input type="checkbox" aria-label="Select {d.name}" bind:group={chosen} value={d.name} />
            <button class="draft" onclick={() => open(d.name)}>
              <span class="thumbnail">{#if d.preview}<img src={fileImg(d.preview, 0, 90)} alt="" loading="lazy" />{/if}</span>
              <span class="dname">{d.name}</span>
              <span class="muted meta">{d.pages} {d.pages === 1 ? "page" : "pages"}, {when(d.modified)}</span>
              <span class="resume">Resume</span>
            </button>
            <button class="ghost del" aria-label="Delete {d.name}" title="Delete draft (exported files are kept)" onclick={() => confirming = [d.name]}>Delete</button>
          </li>
        {/each}
      </ul>
    {:else}
      <p class="muted">No drafts. Sessions you leave without exporting show up here.</p>
    {/if}
  </div>
</div>
</div>

{#if confirming.length}
  <Modal label="Delete drafts" onclose={() => confirming = []} dismissible={!deleting}>
    <div class="card confirm">
      <h2>Delete {confirming.length === 1 ? "this draft" : `${confirming.length} drafts`}?</h2>
      <p>Working scans will be permanently deleted. Exported files will be kept.</p>
      <ul>{#each confirming as n (n)}<li>{n}</li>{/each}</ul>
      <div class="actions">
        <button disabled={deleting} onclick={() => confirming = []}>Cancel</button>
        <button class="danger" disabled={deleting} onclick={remove}>{deleting ? "Deleting…" : "Delete"}</button>
      </div>
    </div>
  </Modal>
{/if}

<style>
  .start { grid-template-columns: minmax(0, 1fr); max-width: 600px; width: 100%; margin: 56px auto; padding: 0 24px; display: grid; gap: 36px; }
  .new { display: grid; gap: 10px; padding: 24px; border: 1px solid var(--line); border-radius: 12px; background: var(--panel); box-shadow: var(--shadow); }
  .tile { width: 36px; height: 36px; border-radius: 9px; display: grid; place-items: center; background: var(--accent-soft); color: var(--accent); margin-bottom: 4px; }
  .tile svg { width: 18px; height: 18px; }
  .count { font-size: 0.6875rem; color: var(--muted); background: var(--sunken); border: 1px solid var(--line); border-radius: 999px; padding: 0 6px; margin-left: 4px; font-variant-numeric: tabular-nums; }
  .new h2 { font-size: 1.25rem; }
  form { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 6px; }
  form input { flex: 1 1 180px; }
  .drafts { display: grid; grid-template-columns: minmax(0, 1fr); min-width: 0; gap: 8px; }
  ul { list-style: none; margin: 0; padding: 0; display: grid; border-top: 1px solid var(--line); }
  .row { display: flex; gap: 6px; align-items: center; border-bottom: 1px solid var(--line); }
  .draft {
    flex: 1; min-width: 0; min-height: 50px; display: grid; grid-template-columns: 30px minmax(0, 1fr) auto auto; gap: 10px;
    align-items: center; text-align: left; padding: 0 8px; border: none; background: none; border-radius: 0;
  }
  .draft:hover .resume { opacity: 1; }
  .del { font-size: 0.75rem; min-height: 24px; }
  .del:hover:not(:disabled) { color: var(--danger); }
  .confirm { display: grid; gap: 14px; padding: 18px; width: min(420px, 90vw); }
  .confirm ul { max-height: 35vh; overflow: auto; padding-block: 6px; overflow-wrap: anywhere; }
  .actions { display: flex; gap: 8px; align-items: center; justify-content: end; }
  .actions input { min-width: 0; flex: 1; }
  .thumbnail { display: grid; place-items: center; width: 30px; height: 40px; background: var(--sunken); }
  .thumbnail img { width: 100%; height: 40px; object-fit: contain; }
  @media (max-width: 1040px) {
    .draft { grid-template-columns: 30px minmax(0, 1fr); gap: 0 8px; }
    .thumbnail { grid-row: span 2; }
    .draft .meta { text-align: left; font-size: 0.6875rem; }
    .resume { display: none; }
  }
  .small { font-size: 0.75rem; }
  .meta { text-align: right; font-variant-numeric: tabular-nums; }
  .dname { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .resume { color: var(--accent); opacity: 0; transition: opacity 0.12s; }
</style>
