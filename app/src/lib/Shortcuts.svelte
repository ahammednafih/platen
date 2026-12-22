<script lang="ts">
  import Modal from "./Modal.svelte";

  let { onclose }: { onclose: () => void } = $props();

  const groups: [string, [string, string][]][] = [
    ["Anywhere", [["⌘1 – ⌘4", "Scan, Copy, Print, Saved scans"], ["⌘/", "Show these shortcuts"], ["Esc", "Close a dialog"]]],
    ["Scan", [
      ["⌘↩", "Scan page"], ["⌘L", "Long page"], ["⌘E", "Export"], ["⌘P", "Print these pages"], ["⌘Z / ⇧⌘Z", "Undo / redo a page change"],
      ["← →", "Select page"], ["⌘-click / ⇧-click", "Toggle a page / select a range"], ["⌘A", "Select all pages"], ["⌥← ⌥→", "Move page"], ["Space", "Preview page"], ["T", "Select text (in preview)"], ["R / ⇧R", "Rotate right / left"], ["⌫", "Delete page"],
    ]],
    ["Copy", [["⌘↩", "Scan / print the next step"]]],
    ["Print", [["⌘O", "Add files"], ["⌘P or ⌘↩", "Print"]]],
  ];
</script>

<Modal label="Keyboard shortcuts" {onclose} closeOnOutsidePress>
  <div class="card dialog">
    <header>
      <h2>Keyboard shortcuts</h2>
      <button class="ghost small close" onclick={onclose} title="Close (Esc)" aria-label="Close">
        <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"><path d="M4 4l8 8M12 4l-8 8" /></svg>
      </button>
    </header>
    {#each groups as [title, keys] (title)}
      <section>
        <h3 class="group-title">{title}</h3>
        <dl>
          {#each keys as [k, what] (k)}
            <dt><kbd>{k}</kbd></dt>
            <dd>{what}</dd>
          {/each}
        </dl>
      </section>
    {/each}
  </div>
</Modal>

<style>
  .dialog { width: min(420px, 92vw); max-height: 88vh; overflow-y: auto; padding: 20px 22px; display: grid; gap: 14px; }
  h2 { margin: 0; }
  header { display: flex; align-items: center; justify-content: space-between; }
  .close { width: 26px; min-height: 26px; padding: 0; margin-right: -8px; border-radius: 50%; }
  dl { display: grid; grid-template-columns: 110px 1fr; gap: 6px 12px; margin: 6px 0 0; }
  dt, dd { margin: 0; }
  kbd { font: inherit; font-size: 0.75rem; color: var(--muted); }
</style>
