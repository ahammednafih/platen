//! Commands the Svelte frontend invokes. Blocking work (network, image) runs off the main thread.
use crate::{AppState, Res, err};
use platen_core::adjust::{self, Edit};
use platen_core::capture::{self, Captured, Settings, TopHalf};
use platen_core::device::{self, Draft};
use platen_core::escl::{Caps, Scanner};
use platen_core::ipp::{Ink, Printer, Status};
use platen_core::maintenance::{self, Inks, Strength};
use platen_core::presets::{self, Preset};
use platen_core::session::{ExportOpts, Page, Session};
use platen_core::passport::{self, Layout, Part};
use platen_core::{pushscan, webui};
use serde::Serialize;
use std::path::PathBuf;
use tauri::State;

#[derive(Serialize)]
pub struct Device {
    name: String,
    host: String,
}

#[derive(Serialize)]
pub struct DeviceStatus {
    scanner: String,
    printer: Option<Status>,
}

#[derive(Serialize)]
pub struct SessionView {
    name: String,
    dir: PathBuf,
    pages: Vec<Page>,
    temporary: bool,
    can_undo: bool,
    can_redo: bool,
}

#[derive(Serialize)]
pub struct Exported {
    files: Vec<PathBuf>,
    closed: bool,
}

fn view(s: &Session) -> SessionView {
    SessionView { temporary: s.dir.starts_with(crate::temporary::root()), name: s.name.clone(), dir: s.dir.clone(), pages: s.pages.clone(), can_undo: false, can_redo: false }
}

pub(crate) async fn blocking<T: Send + 'static>(f: impl FnOnce() -> anyhow::Result<T> + Send + 'static) -> Res<T> {
    tauri::async_runtime::spawn_blocking(f).await.map_err(err)?.map_err(err)
}

pub(crate) fn scanner(st: &AppState) -> Res<Scanner> {
    st.scanner.lock().unwrap().clone().ok_or_else(|| "Not connected to a scanner".into())
}

pub(crate) fn session_dir(st: &AppState) -> Res<PathBuf> {
    st.session.lock().unwrap().as_ref().map(|s| s.dir.clone()).ok_or_else(|| "No session open".into())
}

/// Lock the open session, apply `f`, persist, and return the new view.
fn edit(st: &AppState, f: impl FnOnce(&mut Vec<Page>) -> Res<()>) -> Res<SessionView> {
    let mut guard = st.session.lock().unwrap();
    let s = guard.as_mut().ok_or("No session open")?;
    let before = s.pages.clone();
    if let Err(e) = f(&mut s.pages).and_then(|_| s.save().map_err(err)) {
        s.pages = before;
        return Err(e);
    }
    st.history.lock().unwrap().record(before);
    Ok(with_history(st, view(s)))
}

fn with_history(st: &AppState, mut v: SessionView) -> SessionView {
    (v.can_undo, v.can_redo) = st.history.lock().unwrap().can();
    v
}

/// Step back (or forward) through changes to the open scan.
fn step(st: &AppState, forward: bool) -> Res<SessionView> {
    let mut guard = st.session.lock().unwrap();
    let s = guard.as_mut().ok_or("No session open")?;
    let mut h = st.history.lock().unwrap();
    let now = s.pages.clone();
    let pages = if forward { h.redo(now) } else { h.undo(now) };
    drop(h);
    if let Some(p) = pages {
        s.pages = p;
        s.save().map_err(err)?;
    }
    Ok(with_history(st, view(s)))
}

#[tauri::command]
pub fn undo(st: State<'_, AppState>) -> Res<SessionView> {
    step(&st, false)
}

#[tauri::command]
pub fn redo(st: State<'_, AppState>) -> Res<SessionView> {
    step(&st, true)
}

#[derive(Serialize)]
pub struct PageResult {
    session: SessionView,
    index: usize,
    note: String,
}

/// Put a captured page at `replace`, else insert at `at`, else append.
pub(crate) fn place(st: &AppState, c: Captured, replace: Option<usize>, at: Option<usize>) -> Res<PageResult> {
    let mut index = 0;
    let session = edit(st, |pages| {
        index = match replace {
            Some(i) if i < pages.len() => {
                pages[i] = c.page;
                i
            }
            _ => {
                let i = at.unwrap_or(pages.len()).min(pages.len());
                pages.insert(i, c.page);
                i
            }
        };
        Ok(())
    })?;
    Ok(PageResult { session, index, note: c.note })
}

#[tauri::command]
pub async fn connect(app: tauri::AppHandle, st: State<'_, AppState>, host: Option<String>) -> Res<Device> {
    let s = blocking(move || device::connect(host.as_deref())).await?;
    let d = Device { name: s.name.clone(), host: s.host().to_string() };
    *st.scanner.lock().unwrap() = Some(s);
    crate::button::resume(&app, &st, d.host.split(':').next().unwrap_or_default());
    Ok(d)
}

#[tauri::command]
pub async fn status(st: State<'_, AppState>) -> Res<DeviceStatus> {
    let s = scanner(&st)?;
    blocking(move || {
        let scanner = s.state().unwrap_or_else(|_| "Offline".into());
        let printer = Printer::for_host(s.host()).status().ok();
        Ok(DeviceStatus { scanner, printer })
    })
    .await
}

#[tauri::command]
pub async fn capabilities(st: State<'_, AppState>) -> Res<Caps> {
    let s = scanner(&st)?;
    blocking(move || s.capabilities()).await
}

#[tauri::command]
pub async fn drafts() -> Res<Vec<Draft>> {
    blocking(|| Ok(device::drafts(&device::default_root()))).await
}

/// Open (or resume) a session by name; a fresh dated name when none is given.
#[tauri::command]
pub async fn open_session(st: State<'_, AppState>, name: Option<String>, temporary: Option<bool>) -> Res<SessionView> {
    let (tmp, s) = blocking(move || {
        let name = name.filter(|n| !n.trim().is_empty()).unwrap_or_else(device::default_name);
        platen_core::session::check_name(name.trim())?;
        let tmp = if temporary.unwrap_or(false) {
            Some(crate::temporary::Temporary::new(&crate::temporary::root())?)
        } else { None };
        let root = tmp.as_ref().map(|t| t.dir.clone()).unwrap_or_else(device::default_root);
        Ok((tmp, Session::open(root.join(name.trim()))?))
    }).await?;
    let mut guard = st.session.lock().unwrap();
    if st.temporary_dir().is_some() { return Err("Close the temporary scan first".into()); }
    *st.temporary.lock().unwrap() = tmp;
    st.history.lock().unwrap().clear();
    let v = view(&s);
    *guard = Some(s);
    Ok(v)
}

/// Keep a shrink draft: move it next to the original. Returns where it went.
#[tauri::command]
pub fn keep_shrunk(st: State<'_, AppState>, original: PathBuf, draft: PathBuf) -> Res<PathBuf> {
    let draft = draft_path(&draft)?;
    let original = crate::thumbs::allowed(&st, &original).ok_or("That file can't be changed here")?;
    let out = original.with_file_name(draft.file_name().ok_or("bad draft")?);
    if std::fs::rename(&draft, &out).is_err() {
        std::fs::copy(&draft, &out).map_err(err)?;
        let _ = std::fs::remove_file(&draft);
    }
    st.picked.lock().unwrap().insert(out.clone());
    Ok(out)
}

#[tauri::command]
pub fn discard_shrunk(draft: PathBuf) -> Res<()> {
    std::fs::remove_file(draft_path(&draft)?).map_err(err)
}

/// Only files inside the shrink drafts folder can be kept or discarded.
fn draft_path(p: &std::path::Path) -> Res<PathBuf> {
    let real = p.canonicalize().map_err(err)?;
    let dir = shrink_dir()?.canonicalize().map_err(err)?;
    real.starts_with(&dir).then_some(real).ok_or_else(|| "Not a shrink draft".into())
}

/// A PDF of the open scan in the cache, for the Print screen. Returns its path.
#[tauri::command]
pub async fn scan_to_print(st: State<'_, AppState>, pages: Option<String>) -> Res<PathBuf> {
    let s = {
        let g = st.session.lock().unwrap();
        let s = g.as_ref().ok_or("No session open")?;
        let picked = platen_core::sheet::pick(pages.as_deref().unwrap_or_default(), s.pages.len()).map_err(err)?;
        Session { name: s.name.clone(), dir: s.dir.clone(), pages: picked.into_iter().map(|i| s.pages[i].clone()).collect(), dirty: false }
    };
    let out = st.print_dir().join(format!("{}.pdf", s.name));
    let path = out.clone();
    blocking(move || s.write_pdf(&path)).await?;
    st.picked.lock().unwrap().insert(out.clone());
    Ok(out)
}

/// The paper's rectangle on a page (fractions), for the crop tool's Auto.
#[tauri::command]
pub async fn paper_bounds(st: State<'_, AppState>, index: usize) -> Res<Option<(f32, f32, f32, f32)>> {
    let dir = session_dir(&st)?;
    let page = st.session.lock().unwrap().as_ref().and_then(|s| s.pages.get(index).cloned()).ok_or("No such page")?;
    blocking(move || adjust::paper_bounds(&dir, &page)).await
}

/// Rename the open scan (its folder and exports carrying the old name).
#[tauri::command]
pub fn rename_session(st: State<'_, AppState>, name: String) -> Res<SessionView> {
    let mut guard = st.session.lock().unwrap();
    let s = guard.as_mut().ok_or("No session open")?;
    s.rename(&name).map_err(err)?;
    Ok(with_history(&st, view(s)))
}

#[tauri::command]
pub fn resume_temporary(st: State<'_, AppState>) -> Option<SessionView> {
    let guard = st.session.lock().unwrap();
    let s = guard.as_ref()?;
    st.temporary_dir().map(|_| with_history(&st, view(s)))
}

#[tauri::command]
pub fn close_session(st: State<'_, AppState>) {
    *st.session.lock().unwrap() = None;
    st.history.lock().unwrap().clear();
    st.end_temporary();
}

#[tauri::command]
pub fn get_settings(st: State<'_, AppState>) -> Settings {
    *st.settings.lock().unwrap()
}

#[tauri::command]
pub fn set_settings(st: State<'_, AppState>, settings: Settings) {
    *st.settings.lock().unwrap() = settings;
    presets::remember(&settings);
}

#[tauri::command]
pub fn presets() -> Vec<Preset> {
    presets::all()
}

#[tauri::command]
pub fn save_preset(st: State<'_, AppState>, name: String, workflow: Option<presets::Workflow>) -> Res<Vec<Preset>> {
    let s = *st.settings.lock().unwrap();
    presets::save_workflow(&name, s, workflow.unwrap_or_default()).map_err(err)
}

#[tauri::command]
pub fn delete_preset(name: String) -> Vec<Preset> {
    presets::delete(&name)
}

#[tauri::command]
pub async fn scan_a4(st: State<'_, AppState>, replace: Option<usize>, at: Option<usize>) -> Res<PageResult> {
    let (sc, set, dir) = (scanner(&st)?, *st.settings.lock().unwrap(), session_dir(&st)?);
    let c = blocking(move || capture::scan_a4(&sc, set, &dir)).await?;
    place(&st, c, replace, at)
}

/// Open saved files in a fresh draft. The originals stay in Saved scans.
#[tauri::command]
pub async fn edit_files(st: State<'_, AppState>, paths: Vec<PathBuf>) -> Res<SessionView> {
    if st.temporary_dir().is_some() { return Err("Close the temporary scan first".into()); }
    let paths = paths.iter().map(|p| crate::thumbs::allowed(&st, p).ok_or_else(|| "That file is unavailable".to_string()))
        .collect::<Res<Vec<_>>>()?;
    let session = blocking(move || {
        let base = format!("{}_{}", device::default_name(), if paths.len() == 1 { "copy" } else { "merged" });
        capture::copy_to_draft(&device::default_root(), &base, &paths)
    }).await?;
    let mut guard = st.session.lock().unwrap();
    st.history.lock().unwrap().clear();
    let v = view(&session);
    *guard = Some(session);
    Ok(v)
}

#[tauri::command]
pub async fn estimate_export(st: State<'_, AppState>, opts: ExportOpts, ranges: String) -> Res<[u64; 3]> {
    let s = {
        let guard = st.session.lock().unwrap();
        let s = guard.as_ref().ok_or("No session open")?;
        Session { name: s.name.clone(), dir: s.dir.clone(), pages: s.pages.clone(), dirty: false }
    };
    blocking(move || s.estimate(opts, &ranges)).await
}

/// Add every page of the picked PDFs and images at `at` (else at the end), as one undo step.
#[tauri::command]
pub async fn import_files(st: State<'_, AppState>, paths: Vec<PathBuf>, at: Option<usize>) -> Res<PageResult> {
    let dir = session_dir(&st)?;
    let added = blocking(move || capture::import(&dir, &paths)).await?;
    let n = added.len();
    let mut index = 0;
    let session = edit(&st, |pages| {
        index = at.unwrap_or(pages.len()).min(pages.len());
        pages.splice(index..index, added);
        Ok(())
    })?;
    let note = if n == 1 { "added from a file".into() } else { format!("added {n} pages from files") };
    Ok(PageResult { session, index, note })
}

#[tauri::command]
pub async fn scan_top(st: State<'_, AppState>) -> Res<TopHalf> {
    let (sc, set, dir) = (scanner(&st)?, *st.settings.lock().unwrap(), session_dir(&st)?);
    blocking(move || capture::scan_top(&sc, set, &dir)).await
}

#[tauri::command]
pub async fn scan_bottom(st: State<'_, AppState>, top: TopHalf, replace: Option<usize>, at: Option<usize>) -> Res<PageResult> {
    let (sc, set, dir) = (scanner(&st)?, *st.settings.lock().unwrap(), session_dir(&st)?);
    let c = blocking(move || capture::scan_bottom(&sc, set, &dir, &top)).await?;
    place(&st, c, replace, at)
}

#[tauri::command]
pub fn passport_layout() -> Layout {
    passport::last_layout()
}

#[tauri::command]
pub async fn passport_scan(st: State<'_, AppState>, layout: Layout, part: Part) -> Res<PathBuf> {
    let (sc, set, dir) = (scanner(&st)?, *st.settings.lock().unwrap(), session_dir(&st)?);
    blocking(move || passport::scan(&sc, set, layout, part, &dir)).await
}

/// Lay out the three passport scans and add the sheets at `at` (else at the end), as one undo step.
#[tauri::command]
pub async fn passport_finish(st: State<'_, AppState>, layout: Layout, parts: [PathBuf; 3], at: Option<usize>) -> Res<PageResult> {
    let (set, dir) = (*st.settings.lock().unwrap(), session_dir(&st)?);
    let sheets = blocking(move || passport::finish(set, layout, &parts, &dir)).await?;
    passport::remember_layout(layout);
    let note = if sheets.len() == 1 { "Passport page added".into() } else { format!("{} passport pages added", sheets.len()) };
    let mut index = 0;
    let session = edit(&st, |pages| {
        index = at.unwrap_or(pages.len()).min(pages.len());
        pages.splice(index..index, sheets.into_iter().map(|c| c.page));
        Ok(())
    })?;
    Ok(PageResult { session, index, note })
}

#[tauri::command]
pub async fn fill_page(st: State<'_, AppState>, index: usize) -> Res<PageResult> {
    let dir = session_dir(&st)?;
    let page = st.session.lock().unwrap().as_ref().and_then(|s| s.pages.get(index).cloned()).ok_or("No such page")?;
    let mode = st.settings.lock().unwrap().fill;
    let c = blocking(move || capture::fill_page(&dir, &page, mode)).await?;
    place(&st, c, Some(index), None)
}

#[tauri::command]
pub async fn edit_page(st: State<'_, AppState>, index: usize, edit: Edit) -> Res<PageResult> {
    let dir = session_dir(&st)?;
    let page = st.session.lock().unwrap().as_ref().and_then(|s| s.pages.get(index).cloned()).ok_or("No such page")?;
    let c = blocking(move || adjust::edit_page(&dir, &page, edit)).await?;
    place(&st, c, Some(index), None)
}

#[tauri::command]
pub async fn mark_page(st: State<'_, AppState>, request: tauri::ipc::Request<'_>) -> Res<PageResult> {
    let tauri::ipc::InvokeBody::Raw(data) = request.body() else { return Err("Missing markup".into()); };
    let index: usize = request.headers().get("index").and_then(|v| v.to_str().ok()?.parse().ok()).ok_or("Missing page")?;
    let dir = session_dir(&st)?;
    let page = st.session.lock().unwrap().as_ref().and_then(|s| s.pages.get(index).cloned()).ok_or("No such page")?;
    let file = page.file.clone();
    if request.headers().get("file").and_then(|v| v.to_str().ok()) != Some(file.as_str()) {
        return Err("That page changed. Reopen markup.".into());
    }
    let png = data.clone();
    let marked = blocking(move || platen_core::pages::annotate(&dir, &page, &png)).await?;
    let session = edit(&st, |pages| {
        let slot = pages.get_mut(index).filter(|p| p.file == file).ok_or("That page changed. Reopen markup.")?;
        *slot = marked;
        Ok(())
    })?;
    Ok(PageResult { session, index, note: "Applied markup".into() })
}

#[tauri::command]
pub async fn change_pages(st: State<'_, AppState>, indices: Vec<usize>, action: platen_core::pages::Action) -> Res<SessionView> {
    let (dir, before) = {
        let g = st.session.lock().unwrap();
        let s = g.as_ref().ok_or("No session open")?;
        (s.dir.clone(), s.pages.clone())
    };
    let mode = st.settings.lock().unwrap().fill;
    let originals: Vec<_> = before.iter().map(|p| p.file.clone()).collect();
    let pages = blocking(move || platen_core::pages::change(&dir, before, indices, action, mode)).await?;
    edit(&st, |current| {
        if !current.iter().map(|p| &p.file).eq(&originals) {
            return Err("The scan changed. Try again.".into());
        }
        *current = pages;
        Ok(())
    })
}

/// OCR languages available for searchable PDFs; empty when Tesseract isn't installed.
#[tauri::command]
pub async fn ocr_languages() -> Res<Vec<String>> {
    blocking(|| Ok(platen_core::ocr::languages())).await
}

#[tauri::command]
pub fn delete_page(st: State<'_, AppState>, index: usize) -> Res<SessionView> {
    edit(&st, |pages| {
        if index >= pages.len() {
            return Err("No such page".into());
        }
        pages.remove(index);
        Ok(())
    })
}

#[tauri::command]
pub fn move_page(st: State<'_, AppState>, from: usize, to: usize) -> Res<SessionView> {
    edit(&st, |pages| {
        if from >= pages.len() || to >= pages.len() {
            return Err("No such page".into());
        }
        let p = pages.remove(from);
        pages.insert(to, p);
        Ok(())
    })
}

#[tauri::command]
pub fn get_export_opts() -> ExportOpts {
    ExportOpts::load()
}

#[tauri::command]
pub async fn export(st: State<'_, AppState>, opts: ExportOpts, pages: Option<String>, remember: Option<bool>) -> Res<Exported> {
    if remember.unwrap_or(true) { opts.save(); }
    let mut s = {
        let g = st.session.lock().unwrap();
        let s = g.as_ref().ok_or("No session open")?;
        if s.pages.is_empty() {
            return Err("Nothing to export yet".into());
        }
        Session { name: s.name.clone(), dir: s.dir.clone(), pages: s.pages.clone(), dirty: true }
    };
    let temporary = st.temporary_dir().is_some();
    let files = blocking(move || {
        let files = s.export_pages(ExportOpts { cleanup: opts.cleanup && !temporary, ..opts }, pages.as_deref().unwrap_or_default())?;
        if !temporary { return Ok(files); }
        let root = device::default_root();
        std::fs::create_dir_all(&root)?;
        let dest = root.join(&s.name);
        let dest = if dest.exists() { root.join(format!("{}_{}", s.name, Session::new_stem())) } else { dest };
        std::fs::create_dir(&dest)?;
        files.into_iter().map(|file| {
            let path = dest.join(file.file_name().ok_or_else(|| anyhow::anyhow!("Invalid export name"))?);
            std::fs::copy(file, &path)?;
            Ok(path)
        }).collect()
    }).await?;
    if opts.open_pdf {
        if let Some(f) = best_pdf(&files) {
            let _ = tauri_plugin_opener::open_path(f, None::<&str>);
        }
    }
    if let Some(dir) = files.first().and_then(|f| f.parent()).filter(|_| opts.open_folder) {
        let _ = tauri_plugin_opener::open_path(dir, None::<&str>);
    }
    if opts.cleanup { close_session(st); }
    Ok(Exported { files, closed: opts.cleanup })
}

/// Print PDF if exported, else share, else colour, else the first file.
fn best_pdf(files: &[PathBuf]) -> Option<&PathBuf> {
    ["_print.pdf", "_share.pdf", "_color.pdf"]
        .iter()
        .find_map(|s| files.iter().find(|f| f.to_string_lossy().ends_with(s)))
        .or(files.first())
}

#[tauri::command]
pub async fn delete_draft(st: State<'_, AppState>, name: String) -> Res<Vec<Draft>> {
    if st.session.lock().unwrap().as_ref().is_some_and(|s| s.name == name) {
        return Err("Close this session before deleting it".into());
    }
    blocking(move || {
        let root = device::default_root();
        device::delete_draft(&root, &name)?;
        Ok(device::drafts(&root))
    }).await
}

#[tauri::command]
pub async fn library() -> Res<Vec<device::Saved>> {
    blocking(|| Ok(device::library(&device::default_root()))).await
}

/// Page count for previewing; images count as one page.
#[tauri::command]
pub async fn file_pages(st: State<'_, AppState>, path: PathBuf) -> Res<usize> {
    let path = crate::thumbs::allowed(&st, &path).ok_or("That file can't be opened here")?;
    if !path.extension().is_some_and(|e| e.eq_ignore_ascii_case("pdf")) {
        return Ok(1);
    }
    blocking(move || platen_core::pdfedit::page_count(&std::fs::read(path)?)).await
}

#[derive(Clone, Serialize)]
pub struct PreviewReady {
    page: usize,
    ok: bool,
}

/// Render every page's preview at width `w` in one pass, into the cache `scanfile://` reads from,
/// reporting each page on `ready` as it lands (cached pages first).
#[tauri::command]
pub async fn pdf_previews(st: State<'_, AppState>, path: PathBuf, w: u32, ready: tauri::ipc::Channel<PreviewReady>) -> Res<()> {
    let path = crate::thumbs::allowed(&st, &path).ok_or("That file can't be opened here")?;
    blocking(move || {
        let cache = |i| crate::thumbs::cache_path(&path, i, w);
        let hit = |i| cache(i).is_some_and(|c| c.exists());
        let pdf = std::fs::read(&path)?;
        platen_core::pdfedit::page_previews(
            &pdf,
            w,
            |i| {
                let h = hit(i);
                if h {
                    let _ = ready.send(PreviewReady { page: i, ok: true });
                }
                h
            },
            |i, bytes| {
                let ok = bytes.zip(cache(i)).is_some_and(|(b, c)| {
                    c.parent().is_some_and(|d| std::fs::create_dir_all(d).is_ok()) && std::fs::write(c, b).is_ok()
                });
                let _ = ready.send(PreviewReady { page: i, ok });
            },
        )
    })
    .await
}

#[derive(Serialize)]
pub struct ShrinkResult {
    /// Draft in the cache until the user keeps it.
    out: PathBuf,
    before: u64,
    after: u64,
    /// False when the target was too small; `out` is then the smallest the PDF gets.
    fits: bool,
    pages: usize,
}

/// Shrink drafts live here until kept or discarded.
fn shrink_dir() -> Res<PathBuf> {
    Ok(platen_core::device::cache_dir().join("shrink"))
}

/// Write `<name>_under<N>MB.pdf` (or `<name>_<N>pages.pdf` with no limit) next to `path`, leaving out `skip`
/// (1-based). `path` may be any PDF the user picked.
#[tauri::command]
pub async fn shrink_pdf(st: State<'_, AppState>, path: PathBuf, max_mb: Option<f32>, skip: Vec<u32>) -> Res<ShrinkResult> {
    if max_mb.is_some_and(|mb| !(0.05..=1000.0).contains(&mb)) {
        return Err("Pick a size between 0.05 and 1000 MB".into());
    }
    st.picked.lock().unwrap().insert(path.clone());
    let dir = shrink_dir()?;
    let out = blocking(move || {
        let input = std::fs::read(&path)?;
        let kept = platen_core::pdfedit::drop_pages(&input, &skip)?;
        let r = platen_core::pdfedit::shrink(&kept, max_mb.map_or(u64::MAX, |mb| (mb * 1_000_000.0) as u64))?;
        let pages = platen_core::pdfedit::page_count(&r.data)?;
        let stem = path.file_stem().unwrap_or_default().to_string_lossy();
        std::fs::create_dir_all(&dir)?;
        let out = dir.join(match max_mb {
            Some(mb) => format!("{stem}_under{mb}MB.pdf"),
            None => format!("{stem}_{pages}pages.pdf"),
        });
        std::fs::write(&out, &r.data)?;
        Ok(ShrinkResult { out, before: input.len() as u64, after: r.data.len() as u64, fits: r.fits, pages })
    })
    .await?;
    st.picked.lock().unwrap().insert(out.out.clone());
    Ok(out)
}

/// Device web UI host: the scanner's host without the port.
pub(crate) fn web_host(st: &AppState) -> Res<String> {
    Ok(scanner(st)?.host().split(':').next().unwrap_or_default().to_string())
}

/// Counters, refills, error history and Wi-Fi status. A typed password is saved to the Keychain once it
/// works; errors `needs-password` / `wrong-password` ask the UI for one.
#[tauri::command]
pub async fn device_details(st: State<'_, AppState>, password: Option<String>) -> Res<Vec<webui::Group>> {
    let host = web_host(&st)?;
    blocking(move || with_password(&host, password, |pw| webui::details(&host, pw))).await
}

/// Runs `f` with the device password: the typed one (saved to the Keychain once it works) or the saved one.
pub(crate) fn with_password<T>(host: &str, password: Option<String>, f: impl FnOnce(&str) -> anyhow::Result<T>) -> anyhow::Result<T> {
    let typed = password.is_some();
    let pw = password.or_else(|| webui::saved_password(host)).ok_or_else(|| anyhow::anyhow!("needs-password"))?;
    match f(&pw) {
        Err(e) if e.is::<webui::WrongPassword>() => Err(anyhow::anyhow!("wrong-password")),
        Ok(v) if typed => webui::save_password(host, &pw).map(|_| v),
        other => other,
    }
}

/// Switch the device's SNMP v1/v2c to read-write through its web UI.
#[tauri::command]
pub async fn enable_snmp_write(st: State<'_, AppState>, password: Option<String>) -> Res<()> {
    let host = web_host(&st)?;
    blocking(move || with_password(&host, password, |pw| pushscan::enable_snmp_write(&host, pw))).await
}

/// Inks at or below the low mark that a head clean would draw from; the UI warns before cleaning.
#[tauri::command]
pub async fn cleaning_low_inks(st: State<'_, AppState>, inks: Inks) -> Res<Vec<Ink>> {
    let s = scanner(&st)?;
    blocking(move || Ok(maintenance::low_inks(&Printer::for_host(s.host()).status()?.ink, inks))).await
}

#[tauri::command]
pub async fn clean_head(st: State<'_, AppState>, inks: Inks, strength: Strength, password: Option<String>) -> Res<()> {
    let host = web_host(&st)?;
    blocking(move || with_password(&host, password, |pw| maintenance::clean(&host, pw, inks, strength))).await
}

#[tauri::command]
pub async fn nozzle_check(st: State<'_, AppState>, password: Option<String>) -> Res<()> {
    let host = web_host(&st)?;
    blocking(move || with_password(&host, password, |pw| maintenance::nozzle_check(&host, pw))).await
}

/// Words on a session page for selecting and copying text; cached per page file (edits make new files).
#[tauri::command]
pub async fn page_text(st: State<'_, AppState>, file: String) -> Res<platen_core::ocr::PageText> {
    if file.contains(['/', '\\']) {
        return Err("bad page name".into());
    }
    let dir = session_dir(&st)?;
    let dpi = st.session.lock().unwrap().as_ref().and_then(|s| s.pages.iter().find(|p| p.file == file).map(|p| p.dpi)).ok_or("page not found")?;
    blocking(move || {
        let cache = dir.join("text").join(format!("{file}.json"));
        if let Some(t) = std::fs::read(&cache).ok().and_then(|b| serde_json::from_slice(&b).ok()) {
            return Ok(t);
        }
        let text = platen_core::ocr::Ocr::find()?.words(&dir.join("pages").join(&file), dpi, &dir.join("text"))?;
        std::fs::write(&cache, serde_json::to_vec(&text)?)?;
        Ok(text)
    })
    .await
}
