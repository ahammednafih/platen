<script lang="ts">
  import Seg from "./lib/Seg.svelte";
  import { onMount } from "svelte";
  import { listen } from "@tauri-apps/api/event";
  import { getCurrentWindow } from "@tauri-apps/api/window";
  import CopyScreen from "./lib/CopyScreen.svelte";
  import DevicePanel from "./lib/DevicePanel.svelte";
  import ExportDialog from "./lib/ExportDialog.svelte";
  import Library from "./lib/Library.svelte";
  import PrintScreen from "./lib/PrintScreen.svelte";
  import ScanScreen from "./lib/ScanScreen.svelte";
  import ScanSettings from "./lib/ScanSettings.svelte";
  import Shortcuts from "./lib/Shortcuts.svelte";
  import Modal from "./lib/Modal.svelte";
  import Start from "./lib/Start.svelte";
  import { Popover, PopoverContent, PopoverTrigger } from "@ui-sdk/svelte/popover";
  import { Radio, RadioGroup } from "@ui-sdk/svelte/radio";
  import { api, covered, type SessionView, type Workflow } from "./lib/api";

  type View = "scan" | "copy" | "print" | "library";

  let connected = $state(false);
  let session = $state<SessionView | null>(null);
  let exporting = $state(false);
  let ending = $state(false);
  let printing: ReturnType<typeof PrintScreen>;
  let workflow = $state<Workflow>({ clean: false, output: "Edit" });
  let compactPdf = $state(false);
  let exportRange = $state("");
  let printLocked = $state(false);
  let working = $state(false);
  const locked = $derived(printLocked || working);
  let actual = $state(false);
  let deviceKey = $state("");
  let view = $state<View>("scan");
  let help = $state(false);
  // Files sent from Saved scans to the Print screen.
  let toPrint = $state<string[] | null>(null);
  // A Scan-button press waiting for the scan screen to pick it up.
  let press = $state<number | null>(null);

  // The device waits for this Mac after a press, so open a session and go to Scan right away.
  onMount(() => {
    api.resumeTemporary().then(s => { if (s && !session) session = s; }).catch(() => {});
    const un = listen<{ seq: number }>("button-press", async (e) => {
      if (exporting || locked || covered()) return;
      view = "scan";
      if (!session) session = await api.openSession();
      press = e.payload.seq;
    });
    return () => { un.then((f) => f()); };
  });

  type Theme = "system" | "light" | "dark";
  const stored = (): Theme => { try { return (localStorage.getItem("theme") as Theme) || "system"; } catch { return "system"; } };
  let theme = $state<Theme>(stored());
  const accents = [
    ["ink", "Ink black", "#1c1d1f", "#e8e6e1"], ["magenta", "Magenta", "#c2185b", "#ec6a96"], ["orange", "Toner orange", "#bf3f0c", "#f2703a"],
    ["teal", "Teal", "#0f766e", "#2bb3a3"], ["coffee", "Coffee", "#7a4a2a", "#b8835d"],
  ] as const;
  type Accent = (typeof accents)[number][0];
  let accent = $state<Accent>((() => { try { return (localStorage.getItem("accent") as Accent) || "ink"; } catch { return "ink"; } })());
  $effect(() => {
    if (accent === "ink") delete document.documentElement.dataset.accent;
    else document.documentElement.dataset.accent = accent;
    try { localStorage.setItem("accent", accent); } catch {}
    api.setDockIcon(accent).catch(() => {});
  });
  $effect(() => {
    document.querySelector<HTMLMetaElement>('meta[name="color-scheme"]')!.content = theme === "system" ? "light dark" : theme;
    if (theme === "system") delete document.documentElement.dataset.theme;
    else document.documentElement.dataset.theme = theme;
    try { if (theme === "system") localStorage.removeItem("theme"); else localStorage.setItem("theme", theme); } catch {}
    getCurrentWindow().setTheme(theme === "system" ? null : theme).catch(() => {});
  });

  // 16px line icons, stroke drawn in currentColor.
  const icons: Record<View, string> = {
    scan: "M4 2.5h5.5L12 5v8.5H4z M9.5 2.5V5H12 M6 8h4 M6 10.5h4",
    copy: "M5.5 4.5V2.5h6L14 5v7h-2.5 M2.5 4.5h6L11 7v6.5H2.5z",
    print: "M4.5 6V2.5h7V6 M4.5 11.5h-2v-5.5h11v5.5h-2 M4.5 9.5h7v4h-7z",
    library: "M2.5 4.5v8.5h11V6H8L6.5 4.5z",
  };
  const nav: [View, string, string][] = [
    ["scan", "Scan", "1"],
    ["copy", "Copy", "2"],
    ["print", "Print", "3"],
    ["library", "Saved scans", "4"],
  ];

  function ended() {
    if (session?.temporary) printing.discardUnder(session.dir.slice(0, session.dir.lastIndexOf("/") + 1));
    session = null;
    ending = false;
  }

  async function close() {
    if (session?.temporary && !ending) { ending = true; return; }
    await api.closeSession();
    ended();
  }

  function onkey(e: KeyboardEvent) {
    if (!e.metaKey || locked || exporting || (covered() && !help)) return;
    if (e.key === "/") {
      help = !help;
      return e.preventDefault();
    }
    const hit = nav.find(([, , k]) => k === e.key);
    if (!hit) return;
    view = hit[0];
    e.preventDefault();
  }
</script>

<!-- Stop files dropped outside a drop target from replacing the app with the file. -->
<svelte:window onkeydown={onkey} ondragover={(e) => e.preventDefault()} ondrop={(e) => e.preventDefault()} />

<div class="shell">
  <aside class="side">
    <div class="brand"><span class="mark" aria-hidden="true"></span>Platen{#if import.meta.env.DEV}<span class="dev">Dev</span>{/if}</div>
    <nav>
      {#each nav as [v, label, key] (v)}
        <button disabled={locked && view !== v} class:on={view === v} aria-current={view === v ? "page" : undefined} onclick={() => (view = v)} title="{label} (⌘{key})">
          <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round" stroke-linecap="round"><path d={icons[v]} /></svg>
          {label}
        </button>
      {/each}
    </nav>
    <div class="grow"></div>
    <DevicePanel bind:connected bind:deviceKey />
    <div class="foot">
      <Popover>
        <PopoverTrigger class="ghost small">
          <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" aria-hidden="true"><circle cx="8" cy="8" r="5.5" /><path d="M8 2.5v11A5.5 5.5 0 0 0 8 2.5z" fill="currentColor" /></svg>
          Appearance
        </PopoverTrigger>
        <PopoverContent class="pop card" side="top" align="start" sideOffset={6} aria-label="Appearance">
          <Seg class="theme" aria-label="Theme" value={theme} onchange={(v) => (theme = v)}
            options={[{ value: "system" as Theme, label: "System" }, { value: "light" as Theme, label: "Light" }, { value: "dark" as Theme, label: "Dark" }]} />
          <RadioGroup class="accents" aria-label="Accent colour" value={accent} onValueChange={(v) => { if (v) accent = v as Accent; }}>
            {#each accents as [v, label, light, dark] (v)}
              <Radio value={v} title={label} aria-label={label} style="--light: {light}; --dark: {dark}" />
            {/each}
          </RadioGroup>
        </PopoverContent>
      </Popover>
      <button class="ghost small" onclick={() => (help = true)} title="Keyboard shortcuts (⌘/)">Shortcuts <span class="faint">⌘/</span></button>
    </div>
  </aside>

  <main>
    <div class="print" hidden={view !== "print"}>
      <PrintScreen bind:this={printing} bind:locked={printLocked} active={view === "print"} {connected} {deviceKey} incoming={toPrint} {actual} onreceived={() => { toPrint = null; actual = false; }} />
    </div>
    {#if view === "library"}
      <Library bind:working onedit={s => { session = s; view = "scan"; }} onprint={(p) => { toPrint = [p]; view = "print"; }} />
    {:else if view === "copy"}
      <CopyScreen bind:working {connected} onprint={p => { actual = true; toPrint = [p]; view = "print"; }} />
    {:else if view === "scan"}
      <div class="with-pane">
        <div class="col">
          {#if session}
            <ScanScreen bind:working {workflow} bind:session {connected} {press} onpressed={() => (press = null)} onprint={(p, size) => { actual = !!size; toPrint = [p]; view = "print"; }} onexport={(range, compact) => { compactPdf = !!compact; exportRange = range; exporting = true; }} onclose={close} />
          {:else}
            <Start onopen={(s) => (session = s)} />
          {/if}
        </div>
        <aside class="pane scan-pane" inert={working}>
          <ScanSettings bind:workflow {connected} />
        </aside>
      </div>
    {/if}
  </main>
</div>

{#if ending}
  <Modal label="End temporary scan" onclose={() => ending = false}>
    <div class="card end">
      <h2>End temporary scan?</h2>
      <p>This removes all working pages, previews and undo history for this scan. Exported files are kept.</p>
      <div><button onclick={() => ending = false}>Cancel</button> <button class="danger" onclick={close}>End scan</button></div>
    </div>
  </Modal>
{/if}

{#if help}
  <Shortcuts onclose={() => (help = false)} />
{/if}

{#if exporting && session}
  <ExportDialog
    pages={session.pages.length} {compactPdf} initialRange={exportRange}
    onclose={() => (exporting = false)}
    onended={() => { exporting = false; ended(); }}
  />
{/if}

<style>
  .end { width: min(420px, 90vw); padding: 18px; display: grid; gap: 14px; }
  .end div { text-align: right; }
  .shell { display: grid; grid-template-columns: 220px 1fr; height: 100%; }
  .side { background: var(--side); border-right: 1px solid var(--line); padding: 10px 8px 12px; display: flex; flex-direction: column; gap: 14px; min-height: 0; overflow: auto; }
  .brand { font-weight: 600; padding: 4px 8px; min-height: 28px; display: flex; align-items: center; gap: 8px; letter-spacing: -0.01em; }
  .mark { width: 18px; height: 18px; border-radius: 5px; background: var(--accent); position: relative; transition: background-color 0.25s var(--ease); }
  .dev { font-size: 0.625rem; font-weight: 600; color: var(--warn); border: 1px solid currentColor; border-radius: 4px; padding: 0 4px; line-height: 14px; }
  .mark::after { content: ""; position: absolute; left: 3px; right: 3px; top: 8px; height: 2px; border-radius: 1px; background: var(--accent-text); opacity: 0.9; }
  .foot { display: flex; justify-content: space-between; align-items: center; padding-top: 8px; border-top: 1px solid var(--line); }
  .foot :global([data-slot="popover-trigger"][data-open]) { background: var(--hover); color: var(--text); }
  .foot :global(.pop) {
    margin: 0; width: 196px; padding: 10px; display: grid; gap: 10px; color: inherit;
    background: var(--raised); box-shadow: var(--shadow-pop); border: none; border-radius: 10px;
    @media (prefers-reduced-motion: no-preference) { animation: pop-in 0.16s var(--ease); }
  }
  nav { display: grid; gap: 1px; }
  nav button { justify-content: flex-start; border: none; background: none; min-height: 28px; padding: 0 8px; color: var(--muted); gap: 10px; }
  nav button:hover:not(:disabled) { background: var(--hover); color: var(--text); }
  nav button.on { background: var(--hover); color: var(--text); }
  nav button svg { transition: color 0.14s var(--ease); }
  nav button.on svg { color: var(--accent); }
  nav svg { width: 16px; height: 16px; }
  .grow { flex: 1; }
  .foot :global(.theme) { margin: 0; }
  .foot :global(.accents) { display: flex; justify-content: space-between; padding: 0 4px; }
  .foot :global(.accents [data-slot="radio"]) { width: 18px; height: 18px; padding: 0; border-radius: 50%; border: none; background: linear-gradient(135deg, var(--light) 50%, var(--dark) 50%); box-shadow: 0 0 0 1px var(--line-strong); cursor: pointer; transition: transform 0.1s; }
  .foot :global(.accents [data-slot="radio"]:hover:not(:disabled)) { background: linear-gradient(135deg, var(--light) 50%, var(--dark) 50%); @media (prefers-reduced-motion: no-preference) { transform: scale(1.15); } }
  .foot :global(.accents [data-slot="radio"][data-checked]) { box-shadow: 0 0 0 2px var(--raised), 0 0 0 3.5px var(--text); }
  .foot :global(.accents [data-slot="radio"]:focus-visible) { outline: 2px solid var(--text); outline-offset: 2px; }
  main { min-width: 0; min-height: 0; overflow: hidden; }
  .print { height: 100%; }
  .with-pane { display: flex; height: 100%; }
  .col { flex: 1; min-width: 0; overflow: auto; }
  .scan-pane { padding-top: 0; }
  @media (max-width: 1080px) {
    .shell { grid-template-columns: 174px minmax(0, 1fr); }
    .scan-pane { width: 242px; }
  }
</style>
