<script lang="ts">
  import { tick, untrack } from "svelte";
  import { open } from "@tauri-apps/plugin-dialog";
  import { api, covered, dur, img, mm, type Edit, type Layout, type PageAction, type PageResult, type SessionView, type Workflow } from "./api";
  import AdjustDialog from "./AdjustDialog.svelte";
  import CropDialog from "./CropDialog.svelte";
  import LongPageWizard from "./LongPageWizard.svelte";
  import PassportWizard from "./PassportWizard.svelte";
  import PageTools from "./PageTools.svelte";
  import ReviewDialog from "./ReviewDialog.svelte";
  import LayoutDialog from "./LayoutDialog.svelte";
  import { Menu, MenuContent, MenuItem, MenuSeparator, MenuTrigger } from "@ui-sdk/svelte/menu";
  import Modal from "./Modal.svelte";
  import Seg from "./Seg.svelte";
  import Lightbox from "./Lightbox.svelte";
  import { Toolbar, ToolbarButton, ToolbarGroup } from "@ui-sdk/svelte/toolbar";

  let { working = $bindable(false), workflow, session = $bindable(), connected, press = null, onpressed = () => {}, onprint = () => {}, onexport, onclose }: {
    session: SessionView;
    working?: boolean;
    workflow: Workflow;
    connected: boolean;
    /// A press of the device's Scan button, cleared with `onpressed` once taken.
    press?: number | null;
    onpressed?: () => void;
    /// Hand a PDF of this scan to the Print screen.
    onprint?: (path: string, actual?: boolean) => void;
    onexport: (range: string, compact?: boolean) => void;
    onclose: () => void;
  } = $props();

  let selected = $state<number | null>(session.pages.length ? session.pages.length - 1 : null);
  let others = $state<number[]>([]);
  let anchor = $state<number | null>(null);
  const chosen = $derived(selected === null ? [] : [selected, ...others].sort((a, b) => a - b));
  const multi = $derived(chosen.length > 1);
  const range = $derived(multi && chosen.length < session.pages.length ? chosen.map(i => i + 1).join(", ") : "");
  let tool = $state<"perspective" | "markup" | null>(null);
  let review = $state<"pages" | "items" | null>(null);
  let newCard = $state(false);
  const scanLabel = $derived(workflow.output === "IdCard" ? "Scan ID card…" : workflow.output === "Receipt" ? "Scan receipt…" : "Scan page");
  let layout = $state<Layout["format"] | null>(null);
  const sources = $derived(chosen.map(i => ({ ...session.pages[i], file: session.dir + "/pages/" + session.pages[i].file })));
  let split = $state(false);
  let vertical = $state(true);
  let cut = $state(50);

  function select(i: number | null, event?: MouseEvent | KeyboardEvent) {
    if (i === null || selected === null || !event) {
      selected = anchor = i;
      others = [];
    } else if (event.shiftKey) {
      anchor ??= selected;
      const start = Math.min(i, anchor);
      others = Array.from({ length: Math.abs(i - anchor) + 1 }, (_, n) => start + n).filter(n => n !== i);
      selected = i;
    } else if (event.metaKey || event.ctrlKey) {
      const rest = chosen.filter(n => n !== i);
      if (rest.length === chosen.length) {
        others = rest;
        selected = i;
      } else if (rest.length) {
        selected = rest[0];
        others = rest.slice(1);
      }
      anchor = selected;
    } else select(i);
  }

  async function batch(action: PageAction, label: string, indices = chosen) {
    const s = await run(label, () => api.changePages(indices, action));
    if (!s) return;
    session = s;
    if (action === "Delete" || typeof action === "object" && !("Apply" in action)) {
      select(s.pages.length ? Math.min(indices[0], s.pages.length - 1) : null);
    }
    log = { ok: true, text: `${indices.length} ${indices.length === 1 ? "page" : "pages"} changed. Undo with ⌘Z.` };
  }

  let busy = $state("");
  $effect(() => { working = !!busy; });
  let started = $state(0);
  let now = $state(Date.now());
  let log = $state<{ ok: boolean; text: string } | null>(null);
  let wizard = $state<{ replace?: number } | null>(null);
  let passport = $state(false);
  let preview = $state<number | null>(null);
  let adjusting = $state<number | null>(null);
  let cropping = $state<number | null>(null);
  let dragFrom = $state<number | null>(null);
  let dragOver = $state<number | null>(null);

  $effect(() => {
    if (!busy) return;
    const t = setInterval(() => (now = Date.now()), 250);
    return () => clearInterval(t);
  });

  // 16px line icons drawn in currentColor, matching the sidebar's.
  const svg = (d: string) => `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${d}"/></svg>`;
  const icon = {
    view: svg("M1.5 8s2.4-4.5 6.5-4.5S14.5 8 14.5 8 12.1 12.5 8 12.5 1.5 8 1.5 8z M8 6.2a1.8 1.8 0 1 0 0 3.6 1.8 1.8 0 0 0 0-3.6z"),
    retake: svg("M13 8a5 5 0 1 1-1.46-3.54 M13.2 2.6v2.6h-2.6"),
    // A page with an arrow curving over its corner, as in Preview.
    left: svg("M3.5 7.5h6v6h-6z M12.5 10V8a4.5 4.5 0 0 0-4.5-4.5H5.5 M7 2 5.5 3.5 7 5"),
    right: svg("M6.5 7.5h6v6h-6z M3.5 10V8A4.5 4.5 0 0 1 8 3.5h2.5 M9 2l1.5 1.5L9 5"),
    straighten: svg("M2 11 14 5.5 M2 13.5h12"),
    crop: svg("M4.5 1.5v10h10 M1.5 4.5h10v10"),
    fill: svg("M2.8 8.6 7.6 3.8l4 4-4.8 4.8a1 1 0 0 1-1.4 0L2.8 10a1 1 0 0 1 0-1.4z M12.8 10.6s1.4 1.6 1.4 2.4a1.4 1.4 0 0 1-2.8 0c0-.8 1.4-2.4 1.4-2.4z"),
    adjust: svg("M2.5 5h11 M2.5 11h11 M5.5 3.3v3.4 M10.5 9.3v3.4"),
    undo: svg("M5.5 3.5 2.5 6.5l3 3 M2.5 6.5h7a4 4 0 0 1 0 8H7"),
    redo: svg("M10.5 3.5l3 3-3 3 M13.5 6.5h-7a4 4 0 0 0 0 8H9"),
    specks: svg("M3 3.5h.01 M12.5 5h.01 M5 12.5h.01 M10 11h.01 M7.5 7.5h.01 M13 13h.01 M2.5 8.5h.01"),
    bw: svg("M8 2.5a5.5 5.5 0 1 0 0 11z M8 2.5a5.5 5.5 0 0 1 0 11"),
    trash: svg("M3 4.5h10 M6.5 4.5V3h3v1.5 M4.4 4.5l.6 9h6l.6-9"),
    earlier: svg("M9.5 3.5 5 8l4.5 4.5"),
    later: svg("M6.5 3.5 11 8l-4.5 4.5"),
  };

  const insertAt = $derived(selected === null ? undefined : selected + 1);
  const totalSecs = $derived(session.pages.reduce((a, p) => a + p.secs, 0));

  async function run<T>(label: string, f: () => Promise<T>): Promise<T | undefined> {
    busy = label;
    started = now = Date.now();
    try {
      return await f();
    } catch (e) {
      log = { ok: false, text: String(e) };
    } finally {
      busy = "";
    }
  }

  function landed(r: PageResult) {
    session = r.session;
    select(r.index);
    log = { ok: true, text: `Page ${r.index + 1}: ${r.note}` };
  }

  async function afterScan(r: PageResult) {
    landed(r);
    if (workflow.clean) {
      const clean = await run("Cleaning up", () => api.editPage(r.index, "Cleanup"));
      if (!clean) return;
      landed(clean);
    }
    const page = String(r.index + 1);
    if (workflow.output === "Print") await print(page);
    if (workflow.output === "Pdf500") onexport(page, true);
  }

  async function scanA4(replace?: number) {
    if (replace === undefined && workflow.output === "IdCard") {
      newCard = true;
      layout = "Card";
      return;
    }
    if (replace === undefined && workflow.output === "Receipt") { wizard = {}; return; }
    const r = await run(replace === undefined ? "Scanning page" : `Rescanning page ${replace + 1}`,
      () => api.scanA4({ replace, at: insertAt }));
    if (!r) return;
    if (replace === undefined) await afterScan(r);
    else landed(r);
  }

  // A second press while scanning is dropped; the device gives up on it by itself.
  $effect(() => {
    if (press === null) return;
    onpressed();
    untrack(() => {
      if (busy || covered()) return;
      run("Scanning from the device button", () => api.scanButton(insertAt)).then((r) => r && landed(r));
    });
  });

  function retake(i: number) {
    if (session.pages[i].kind === "Long") wizard = { replace: i };
    else scanA4(i);
  }

  async function fill(i: number) {
    if (multi) return batch("Fill", "Filling torn areas");
    const r = await run("Filling torn areas", () => api.fillPage(i));
    if (r) landed(r);
  }

  const editLabels: Record<string, string> = {
    Perspective: "Correcting perspective", FineTune: "Adjusting", Cleanup: "Cleaning up", RotateLeft: "Rotating", RotateRight: "Rotating", Rotate180: "Rotating",
    Straighten: "Straightening", Crop: "Cropping", CropTo: "Cropping", Levels: "Adjusting",
    Gray: "Converting", BlackWhite: "Converting", Colour: "Converting", Despeckle: "Removing specks",
  };

  async function edit(i: number, e: Edit) {
    const label = editLabels[typeof e === "string" ? e : Object.keys(e)[0]];
    if (multi && preview === null) return batch({ Apply: e }, label);
    const r = await run(label, () => api.editPage(i, e));
    if (r) landed(r);
  }

  async function remove(i: number) {
    if (multi) return batch("Delete", "Deleting pages");
    const s = await run("Deleting page", () => api.deletePage(i));
    if (!s) return;
    session = s;
    select(s.pages.length ? Math.min(i, s.pages.length - 1) : null);
    log = { ok: true, text: `Deleted page ${i + 1}` };
  }

  async function move(from: number, to: number) {
    if (from === to) return;
    const s = await run("Moving page", () => api.movePage(from, to));
    if (!s) return;
    session = s;
    select(to);
    log = { ok: true, text: `Moved page ${from + 1} to ${to + 1}` };
  }

  async function shift(d: number) {
    if (selected === null || multi) return;
    const to = selected + d;
    if (to < 0 || to >= session.pages.length) return;
    await move(selected, to);
    await tick();
    document.querySelector(".tile.sel")?.scrollIntoView({ block: "nearest", inline: "nearest" });
  }

  const importable = ["pdf", "jpg", "jpeg", "png"];
  const ext = (name: string) => name.split(".").pop()?.toLowerCase() ?? "";

  async function addFiles(paths: string[]) {
    if (!paths.length) return;
    const r = await run(paths.length === 1 ? "Adding pages" : `Adding pages from ${paths.length} files`, () => api.importFiles(paths, insertAt));
    if (r) {
      const added = r.session.pages.length - session.pages.length;
      landed(r);
      if (added === 2 && session.pages.length === 2) others = [r.index + 1];
    }
  }

  async function pickFiles() {
    const r = await open({ multiple: true, filters: [{ name: "PDF and images", extensions: importable }] });
    if (r) addFiles(Array.isArray(r) ? r : [r]);
  }

  // Window drag-drop is off (it breaks page reordering), so dropped files arrive as bytes and get staged.
  let dropping = $state(false);
  const hasFiles = (e: DragEvent) => !!e.dataTransfer?.types.includes("Files");

  function filesOver(e: DragEvent) {
    if (!hasFiles(e) || busy) return;
    e.preventDefault();
    dropping = true;
  }

  function filesLeave(e: DragEvent) {
    if (!(e.currentTarget as Node).contains(e.relatedTarget as Node | null)) dropping = false;
  }

  async function filesDrop(e: DragEvent) {
    if (!hasFiles(e) || busy || covered()) return;
    e.preventDefault();
    dropping = false;
    const ok = [...(e.dataTransfer?.files ?? [])].filter((f) => importable.includes(ext(f.name)));
    if (!ok.length) return void (log = { ok: false, text: "Only PDFs, JPEGs and PNGs can be added." });
    try {
      addFiles(await Promise.all(ok.map(api.stageFile)));
    } catch (err) {
      log = { ok: false, text: String(err) };
    }
  }

  // The name is the scan's folder name; renaming also renames exports that carry it.
  let renaming = $state(false);
  let draft = $state("");

  function startRename() {
    draft = session.name;
    renaming = true;
  }

  async function commitRename() {
    if (!renaming) return;
    renaming = false;
    const name = draft.trim();
    if (!name || name === session.name) return;
    try {
      session = await api.renameSession(name);
      log = { ok: true, text: `Renamed to “${name}”.` };
    } catch (e) {
      log = { ok: false, text: String(e) };
    }
  }

  function renameKey(e: KeyboardEvent) {
    if (e.key === "Enter") {
      if (e.isComposing || e.keyCode === 229) return;
      commitRename();
    }
    else if (e.key === "Escape") renaming = false;
    else return;
    e.preventDefault();
    e.stopPropagation();
  }

  function onkey(e: KeyboardEvent) {
    if (busy || covered()) return;
    if (e.metaKey) return command(e);
    if (e.target instanceof HTMLInputElement || (e.target as Element).closest?.('[role="toolbar"], [role="radiogroup"]')) return;
    const n = session.pages.length;
    if (!n) return;
    const i = selected ?? 0;
    if (e.altKey && e.key === "ArrowRight" && selected !== null) shift(1);
    else if (e.altKey && e.key === "ArrowLeft" && selected !== null) shift(-1);
    else if (e.key === "ArrowRight") select(Math.min(n - 1, i + 1), e);
    else if (e.key === "ArrowLeft") select(Math.max(0, i - 1), e);
    else if (e.key === "Escape" && multi) select(selected);
    else if (e.key === " " && selected !== null) preview = selected;
    else if ((e.key === "Backspace" || e.key === "Delete") && selected !== null) remove(selected);
    else if (e.key === "r" && selected !== null) edit(selected, "RotateRight");
    else if (e.key === "R" && selected !== null) edit(selected, "RotateLeft");
    else return;
    e.preventDefault();
  }

  // Page changes only; in a text field ⌘Z stays the field's own undo.
  async function step(forward: boolean) {
    if (busy || !(forward ? session.can_redo : session.can_undo)) return;
    try {
      const count = session.pages.length;
      session = forward ? await api.redo() : await api.undo();
      if (count !== session.pages.length || !multi) select(session.pages.length ? Math.min(selected ?? 0, session.pages.length - 1) : null);
      if (preview !== null) preview = selected;
      log = { ok: true, text: forward ? "Redone." : "Undone." };
    } catch (e) {
      log = { ok: false, text: String(e) };
    }
  }

  async function print(pages = range) {
    const path = await run("Preparing to print", () => api.scanToPrint(pages));
    if (path) { working = false; onprint(path); }
  }

  function command(e: KeyboardEvent) {
    if (e.key.toLowerCase() === "z" && !(e.target instanceof HTMLInputElement)) step(e.shiftKey);
    else if (e.key === "a" && session.pages.length && !(e.target instanceof HTMLInputElement)) {
      select(0);
      others = session.pages.slice(1).map((_, i) => i + 1);
    }
    else if (e.key === "Enter" && connected) scanA4();
    else if (e.key === "l" && connected) wizard = {};
    else if (e.key === "o") pickFiles();
    else if (e.key === "e" && session.pages.length) onexport(range);
    else if (e.key === "p" && session.pages.length) print();
    else return;
    e.preventDefault();
  }
</script>

<svelte:window onkeydown={onkey} />

<div class="screen" class:dropping role="region" aria-label="Scan" ondragover={filesOver} ondragleave={filesLeave} ondrop={filesDrop}>
  <header class="topbar">
    <button class="ghost crumb" onclick={onclose} disabled={!!busy} title={session.temporary ? "End this temporary scan" : "Back to drafts (keeps this one)"}>{session.temporary ? "End temporary scan" : "Scan"}</button>
    <span class="faint">/</span>
    {#if renaming}
      <!-- svelte-ignore a11y_autofocus -->
      <input class="rename" aria-label="Scan name" bind:value={draft} autofocus onfocus={(e) => e.currentTarget.select()}
        onkeydown={renameKey} onblur={commitRename} size={Math.max(12, draft.length + 2)} />
    {:else}
      <h1>
        <button class="ghost title" onclick={startRename} disabled={!!busy} title="Rename this scan">
          <span>{session.name}</span>
          <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M10.5 2.5l3 3-8 8H2.5v-3z M9 4l3 3" /></svg>
        </button>
      </h1>
    {/if}
    <span class="count faint small">
      {session.pages.length} {session.pages.length === 1 ? "page" : "pages"}{totalSecs ? `, ${dur(totalSecs)} scanning` : ""}
    </span>
    <span class="grow"></span>
    <div class="history">
      <button class="ghost square" title="Undo (⌘Z)" aria-label="Undo" onclick={() => step(false)} disabled={!!busy || !session.can_undo}>{@html icon.undo}</button>
      <button class="ghost square" title="Redo (⇧⌘Z)" aria-label="Redo" onclick={() => step(true)} disabled={!!busy || !session.can_redo}>{@html icon.redo}</button>
    </div>
    <button onclick={() => print()} disabled={!!busy || !session.pages.length} title="Open these pages in Print (⌘P)">{multi ? `Print ${chosen.length}` : "Print"}</button>
    <button onclick={() => onexport(range)} disabled={!!busy || !session.pages.length}>{multi ? `Export ${chosen.length}…` : "Export…"}</button>
    <button onclick={pickFiles} disabled={!!busy} title="Add pages from PDFs or images (⌘O)">Add files…</button>
    <button onclick={() => { newCard = false; layout = "Card"; }} disabled={!!busy || (!connected && chosen.length !== 2)}
      title={chosen.length === 2 ? "Lay out the two selected pages on A4" : "Scan front and back onto one sheet"}>ID card…</button>
    <Menu>
      <MenuTrigger disabled={!!busy}>More ▾</MenuTrigger>
      <MenuContent class="menu card" align="end" sideOffset={4}>
        <MenuItem disabled={!connected} onSelect={() => wizard = {}}>Long page…</MenuItem>
        <MenuItem disabled={!connected} onSelect={() => passport = true}>Passport…</MenuItem>
        <MenuSeparator />
        <MenuItem disabled={chosen.length !== 1} onSelect={() => tool = "markup"}>Mark up…</MenuItem>
        <MenuItem disabled={chosen.length !== 1} onSelect={() => tool = "perspective"}>Correct perspective…</MenuItem>
        <MenuItem disabled={!session.pages.length} onSelect={() => review = "pages"}>Review blanks and duplicates…</MenuItem>
        <MenuItem disabled={chosen.length !== 1} onSelect={() => review = "items"}>Extract items…</MenuItem>
        <MenuSeparator />
        <MenuItem disabled={!chosen.length || chosen.length > 16} onSelect={() => layout = "Pages"}>Combine on A4…</MenuItem>
        <MenuItem disabled={chosen.length !== 1} onSelect={() => layout = "Photo"}>Photo sheet…</MenuItem>
        {#if selected !== null && !multi}
          <MenuSeparator />
          <MenuItem onSelect={() => print(String(selected! + 1))}>Print page {selected + 1}</MenuItem>
          <MenuItem onSelect={() => onexport(String(selected! + 1))}>Export page {selected + 1}…</MenuItem>
        {/if}
      </MenuContent>
    </Menu>
    <button class="primary" onclick={() => scanA4()} disabled={!connected || !!busy} title="Use the selected workflow">{scanLabel}</button>
  </header>
  <div class="content">

  <div class="status" class:err={log && !log.ok} role="status">
    {#if busy}
      <span class="spinner"></span> {busy}… <span class="muted" aria-hidden="true">{dur((now - started) / 1000)}</span>
    {:else if log}
      {log.text}
    {:else if !connected}
      <span>Waiting for the scanner. You can still review, reorder and export pages.</span>
    {:else}
      <span>New pages go after the selected one. Drag or press ⌥← ⌥→ to reorder, or drop PDFs and images in.</span>
    {/if}
  </div>

  {#if session.pages.length && selected !== null && session.pages[selected]}
    {@const i = selected}
    {@const p = session.pages[i]}
    <Toolbar class="pagebar" aria-label="Page {i + 1} tools">
      <div class="which">
        {#if multi}
          <strong>{chosen.length} selected</strong>
          <ToolbarButton class="ghost small" onclick={() => select(i)}>Clear</ToolbarButton>
        {:else}
        <strong>Page {i + 1}</strong>
        <span class="muted">{p.kind === "Long" ? "Long, " : ""}{mm(p).join(" × ")} mm</span>
        {/if}
      </div>
      {#if !multi}
      <ToolbarGroup class="group" aria-label="View">
        <ToolbarButton class="ghost small" title="View larger (Space)" onclick={() => (preview = i)}>{@html icon.view} View</ToolbarButton>
        <ToolbarButton class="ghost small" title="Scan this page again" onclick={() => retake(i)} disabled={!connected || !!busy}>{@html icon.retake} Retake</ToolbarButton>
      </ToolbarGroup>
      <ToolbarGroup class="group" aria-label="Order">
        <ToolbarButton class="ghost small square" title="Move earlier (⌥←)" aria-label="Move page {i + 1} earlier" onclick={() => shift(-1)} disabled={!!busy || i === 0}>{@html icon.earlier}</ToolbarButton>
        <ToolbarButton class="ghost small square" title="Move later (⌥→)" aria-label="Move page {i + 1} later" onclick={() => shift(1)} disabled={!!busy || i === session.pages.length - 1}>{@html icon.later}</ToolbarButton>
      </ToolbarGroup>
      {/if}
      <ToolbarGroup class="group" aria-label="Shape">
        <ToolbarButton class="ghost small square" title="Rotate left (⇧R)" aria-label="Rotate left" onclick={() => edit(i, "RotateLeft")} disabled={!!busy}>{@html icon.left}</ToolbarButton>
        <ToolbarButton class="ghost small square" title="Rotate right (R)" aria-label="Rotate right" onclick={() => edit(i, "RotateRight")} disabled={!!busy}>{@html icon.right}</ToolbarButton>
        <ToolbarButton class="ghost small" title="Straighten tilted text" onclick={() => edit(i, "Straighten")} disabled={!!busy}>{@html icon.straighten} Straighten</ToolbarButton>
        <ToolbarButton class="ghost small" title="Crop to the paper, a standard size, or a box you draw" onclick={() => (cropping = i)} disabled={!!busy}>{@html icon.crop} Crop</ToolbarButton>
      </ToolbarGroup>
      <ToolbarGroup class="group" aria-label="Clean up">
        <ToolbarButton class="ghost small" title="Crop dark borders, straighten and whiten the background" onclick={() => edit(i, "Cleanup")} disabled={!!busy}>Auto clean</ToolbarButton>
        <ToolbarButton class="ghost small" title="Paint torn or cut-away edges" onclick={() => fill(i)} disabled={!!busy}>{@html icon.fill} Fill</ToolbarButton>
        <ToolbarButton class="ghost small" title="Brightness and contrast" onclick={() => (adjusting = i)} disabled={!!busy}>{@html icon.adjust} Adjust</ToolbarButton>
        <ToolbarButton class="ghost small" title="Remove small stray marks: dust, toner specks, photocopy noise. Dots that belong to text are kept" onclick={() => edit(i, { Despeckle: { dpi: p.dpi } })} disabled={!!busy}>{@html icon.specks} Clean specks</ToolbarButton>
        <ToolbarButton class="ghost small" title="Make this page black and white" onclick={() => edit(i, "BlackWhite")} disabled={!!busy}>{@html icon.bw} B&W</ToolbarButton>
        <ToolbarButton class="ghost small" title="Make this page gray" onclick={() => edit(i, "Gray")} disabled={!!busy}>Gray</ToolbarButton>
        {#if chosen.some(n => session.pages[n]?.color)}
          <ToolbarButton class="ghost small" title="Back to the colour scan this page was made from" onclick={() => edit(i, "Colour")} disabled={!!busy}>Colour</ToolbarButton>
        {/if}
      </ToolbarGroup>
      <ToolbarButton class="ghost small" disabled={!!busy} onclick={() => { cut = 50; split = true; }}>Split…</ToolbarButton>
      <span class="grow"></span>
      <ToolbarButton class="ghost small danger" title="Delete (⌫)" onclick={() => remove(i)} disabled={!!busy}>{@html icon.trash} Delete</ToolbarButton>
    </Toolbar>
  {/if}

  {#if session.pages.length}
    <span class="faint small">⌘-click to pick pages, ⇧-click for a range or ⌘A for all. Drag a single page to reorder.</span>
    <ol class="grid">
      {#each session.pages as p, i (p.file)}
        <li
          class="tile"
          class:sel={chosen.includes(i)}
          class:over={dragOver === i && dragFrom !== i}
          draggable={!busy && !multi}
          ondragstart={(e) => { dragFrom = i; e.dataTransfer!.effectAllowed = "move"; }}
          ondragover={(e) => { e.preventDefault(); if (dragFrom !== null) dragOver = i; }}
          ondragleave={() => { if (dragOver === i) dragOver = null; }}
          ondrop={(e) => { e.preventDefault(); if (dragFrom !== null) move(dragFrom, i); dragFrom = dragOver = null; }}
          ondragend={() => (dragFrom = dragOver = null)}
        >
          <button class="thumb" aria-pressed={chosen.includes(i)} disabled={!!busy} onclick={(e) => select(i, e)} ondblclick={() => { select(i); preview = i; }}>
            <img src={img("pages", p.file)} alt="Page {i + 1}" loading="lazy" draggable="false" />
          </button>
          <div class="meta">
            <span class="num">{i + 1}</span>
            {#if p.kind === "Long"}<span class="faint small">Long</span>{/if}
          </div>
        </li>
      {/each}
    </ol>
  {:else}
    <div class="empty">
      <p>Put a page face down on the glass and press <strong>{scanLabel}</strong>.</p>
      <p class="muted">Pick the original's size on the right. For pages taller than the glass, choose <strong>More → Long page</strong> to join the top and bottom halves.</p>
      <p class="muted">To add pages from a PDF or image, use <strong>Add files</strong> or drop them here.</p>
    </div>
  {/if}
  </div>
</div>

{#if wizard}
  <LongPageWizard
    replace={wizard.replace}
    at={insertAt}
    oncancel={() => (wizard = null)}
    ondone={(r) => { const retake = wizard?.replace !== undefined; wizard = null; if (retake) landed(r); else afterScan(r); }}
  />
{/if}

{#if tool && selected !== null}
  <PageTools page={session.pages[selected]} index={selected} perspective={tool === "perspective"}
    onclose={() => tool = null} onmarked={r => { tool = null; landed(r); }}
    oncorrect={corners => { tool = null; edit(selected!, { Perspective: { corners } }); }} />
{/if}

{#if review}
  <ReviewDialog {session} index={review === "items" ? selected : null} onclose={() => review = null}
    ondelete={indices => { review = null; batch("Delete", "Removing pages", indices); }}
    onextract={boxes => { review = null; batch({ Extract: boxes }, "Extracting items"); }} />
{/if}

{#if layout}
  <LayoutDialog initial={layout} pages={layout === "Card" && (newCard || chosen.length !== 2) ? [] : sources} {connected}
    at={chosen.length ? chosen[chosen.length - 1] + 1 : undefined}
    onclose={() => layout = null} onadd={r => { layout = null; landed(r); }}
    onprint={path => { layout = null; onprint(path, true); }} />
{/if}

{#if passport}
  <PassportWizard
    at={insertAt}
    oncancel={() => (passport = false)}
    ondone={(r) => { passport = false; landed(r); }}
  />
{/if}

{#if split && selected !== null}
  <Modal label="Split pages" onclose={() => (split = false)}>
    <div class="card divide">
      <h2>Split {multi ? `${chosen.length} pages` : `page ${selected + 1}`}</h2>
      <Seg aria-label="Split direction" value={vertical} onchange={(v) => (vertical = v)}
        options={[{ value: true, label: "Left and right" }, { value: false, label: "Top and bottom" }]} />
      <div class="guide">
        <img src={img("pages", session.pages[selected].file, 900)} alt="Page {selected + 1}" />
        <span class:vertical style={vertical ? `left:${cut}%` : `top:${cut}%`}></span>
      </div>
      <label>Split at {cut}% <input type="range" min="5" max="95" bind:value={cut} /></label>
      <div><button onclick={() => (split = false)}>Cancel</button>
        <button class="primary" onclick={() => { split = false; batch({ Split: { vertical, at: cut / 100 } }, "Splitting pages"); }}>Split</button></div>
    </div>
  </Modal>
{/if}

{#if adjusting !== null}
  <AdjustDialog
    page={session.pages[adjusting]}
    number={adjusting + 1}
    oncancel={() => (adjusting = null)}
    onapply={(brightness, contrast, degrees) => { const i = adjusting!; adjusting = null; edit(i, { FineTune: { brightness, contrast, degrees } }); }}
  />
{/if}

{#if cropping !== null && session.pages[cropping]}
  <CropDialog
    page={session.pages[cropping]}
    index={cropping}
    onclose={() => (cropping = null)}
    onapply={(r) => { const i = cropping!; cropping = null; edit(i, { CropTo: r }); }}
  />
{/if}

{#if preview !== null && cropping === null && adjusting === null}
  <Lightbox pages={session.pages} bind:index={preview} busy={!!busy} canUndo={!!session.can_undo}
    message={busy || (log && !log.ok ? log.text : "")} onedit={(e) => edit(preview!, e)} onundo={() => step(false)}
    oncrop={() => (cropping = preview)} onadjust={() => (adjusting = preview)}
    onclose={() => { select(preview); preview = null; }} />
{/if}

<style>
  .screen { position: relative; }
  .topbar :global(.menu) { display: grid; padding: 4px; margin: 0; min-width: 180px; color: var(--text); background: var(--raised); border: none; border-radius: 8px; box-shadow: var(--shadow-pop); }
  .topbar :global([data-slot="menu-item"]) { display: flex; align-items: center; min-height: 27px; padding: 0 10px; border-radius: 5px; outline: none; }
  .topbar :global([data-slot="menu-item"][data-highlighted]) { background: var(--accent); color: var(--accent-text); }
  .topbar :global([data-slot="menu-item"][data-disabled]) { opacity: 0.5; }
  .topbar :global([data-slot="menu-separator"]) { border-top: 1px solid var(--line); margin: 4px 6px; }
  .topbar { flex-wrap: wrap; padding-block: 6px; }
  .divide { padding: 18px; display: grid; gap: 12px; }
  .guide { position: relative; justify-self: center; }
  .guide img { max-width: 62vw; max-height: 52vh; display: block; }
  .guide span { position: absolute; left: 0; right: 0; height: 2px; background: var(--accent); box-shadow: 0 0 0 1px var(--paper); }
  .guide .vertical { top: 0; bottom: 0; width: 2px; height: auto; }
  .divide label { display: flex; align-items: center; gap: 12px; }
  .divide input { flex: 1; }
  .dropping::after {
    content: "Drop to add pages"; position: absolute; inset: 8px; display: grid; place-content: center; pointer-events: none;
    border: 2px dashed var(--accent); border-radius: 12px; background: color-mix(in srgb, var(--bg) 80%, transparent);
    font-weight: 600; z-index: 5;
  }
  .crumb { padding: 0 6px; margin-left: -6px; }
  .count { margin-left: 4px; }
  .history { display: flex; gap: 1px; margin-right: 4px; }
  .history .square { width: 28px; padding: 0; }
  .history .square :global(svg) { width: 16px; height: 16px; }
  h1 { display: flex; min-width: 0; max-width: min(30%, 170px); }
  .title span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .title { min-width: 0; }
  @media (max-width: 1400px) { .count { display: none; } }
  .title { font: inherit; color: var(--text); min-height: 28px; padding: 0 6px; margin: 0 -2px; gap: 6px; }
  .title svg { opacity: 0; color: var(--muted); transition: opacity 0.14s var(--ease); }
  .title:hover svg, .title:focus-visible svg { opacity: 1; }
  .rename { font: inherit; font-weight: 600; min-height: 28px; padding: 0 6px; max-width: 360px; }
  .content { padding: 12px 20px 40px; display: grid; grid-template-columns: minmax(0, 1fr); gap: 14px; align-content: start; }
  .status { min-height: 22px; font-size: 0.75rem; color: var(--muted); display: flex; gap: 8px; align-items: center; }
  .status.err { color: var(--danger); }
  .status:has(.spinner) { color: var(--text); }
  .grid { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 14px; }
  .tile { display: grid; gap: 8px; align-content: start; padding: 4px; scroll-margin: 12px; }
  /* The sheet itself carries selection: an accent ring around the paper, not a tinted box. */
  .thumb {
    height: auto; padding: 0; border: none; border-radius: 2px; background: var(--paper);
    aspect-ratio: 210 / 297; overflow: hidden; display: grid; place-items: center;
    box-shadow: 0 0 0 1px var(--line-strong), 0 2px 6px rgb(0 0 0 / 8%);
    outline: 2px solid transparent; outline-offset: 3px;
    transition: outline-color 0.15s var(--ease), box-shadow 0.15s var(--ease), transform 0.1s var(--ease);
  }
  .thumb:hover:not(:disabled) { background: var(--paper); box-shadow: 0 0 0 1px var(--line-strong), 0 4px 14px rgb(0 0 0 / 12%); }
  .sel .thumb { outline-color: var(--accent); }
  .over .thumb { outline: 2px dashed var(--warn); }
  .thumb:focus-visible { outline-color: var(--accent); }
  .thumb img { max-width: 100%; max-height: 100%; object-fit: contain; display: block; }
  .meta { display: flex; gap: 6px; align-items: baseline; justify-content: center; }
  .num { font-size: 0.75rem; font-weight: 600; font-variant-numeric: tabular-nums; color: var(--muted); min-width: 20px; text-align: center; padding: 1px 6px; border-radius: 10px; }
  .sel .num { color: var(--accent-text); background: var(--accent); }
  .content :global(.pagebar) {
    position: sticky; top: 0; z-index: 2; display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px;
    padding: 6px 8px 6px 12px; border: 1px solid var(--line); border-radius: 10px; background: var(--raised); box-shadow: var(--shadow);
  }
  .which { display: flex; gap: 8px; align-items: baseline; margin-right: 4px; font-size: 0.8125rem; white-space: nowrap; }
  .content :global(.pagebar .group) { display: flex; flex-wrap: wrap; min-width: 0; align-items: center; gap: 1px; padding-left: 10px; border-left: 1px solid var(--line); }
  .content :global(.pagebar button) { gap: 5px; }
  .content :global(.pagebar .square) { width: 26px; padding: 0; }
  .content :global(.pagebar .square svg) { width: 16px; height: 16px; }
  .content :global(.pagebar .danger) { color: var(--danger); }
  .content .grow { flex: 1; }
  @media (max-width: 1150px) {
    .content { padding: 10px 12px 36px; gap: 10px; }
    .content :global(.pagebar) { position: static; gap: 4px; padding: 5px; }
    .content :global(.pagebar .group) { padding-left: 4px; }
    .content :global(.pagebar button) { padding-inline: 5px; }
    .topbar { gap: 5px; padding-inline: 12px; }
    .topbar :global(button) { padding-inline: 7px; }
    .history { margin-right: 0; }
  }
  .empty { margin: 80px auto; max-width: 400px; text-align: center; display: grid; gap: 8px; }
</style>
