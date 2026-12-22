//! Print and copy commands. Copies scan into a scratch folder, then print like any file.
use crate::commands::{blocking, scanner};
use crate::{AppState, Res, err};
use platen_core::capture::TopHalf;
use platen_core::copy::{self, Area};
use platen_core::ipp::{PrintCaps, Printer};
use platen_core::printjob::{Plan, PrintJob};
use serde::Serialize;
use std::path::PathBuf;
use tauri::ipc::Response;
use tauri::{AppHandle, Emitter, State};

/// Sheet previews render at this resolution.
const PREVIEW_DPI: u32 = 40;

#[derive(Serialize, Clone)]
struct Progress {
    done: usize,
    total: usize,
}

fn printer(st: &AppState) -> Res<Printer> {
    Ok(Printer::for_host(scanner(st)?.host()))
}

/// Remember files the user picked so previews may read them.
fn allow(st: &AppState, files: &[PathBuf]) {
    st.picked.lock().unwrap().extend(files.iter().cloned());
}

/// Write a file dropped onto the window (the webview sees bytes, not paths) to a temp folder.
/// The body is the file; the `name` header is its URI-encoded file name.
#[tauri::command]
pub fn stage_file(st: State<'_, AppState>, request: tauri::ipc::Request<'_>) -> Res<PathBuf> {
    let tauri::ipc::InvokeBody::Raw(bytes) = request.body() else {
        return Err("expected file bytes".into());
    };
    let name = request.headers().get("name").and_then(|v| v.to_str().ok()).map(decode).unwrap_or_default();
    let name = std::path::Path::new(&name).file_name().ok_or("dropped file has no name")?.to_owned();
    let nanos = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_err(err)?.as_nanos();
    let dir = st.temporary_dir().unwrap_or_else(std::env::temp_dir).join("platen-dropped").join(nanos.to_string());
    std::fs::create_dir_all(&dir).map_err(err)?;
    let path = dir.join(name);
    std::fs::write(&path, bytes).map_err(err)?;
    allow(&st, std::slice::from_ref(&path));
    Ok(path)
}

/// Undo `encodeURIComponent`.
fn decode(s: &str) -> String {
    let b = s.as_bytes();
    let (mut out, mut i) = (Vec::with_capacity(b.len()), 0);
    while i < b.len() {
        let hex = (b[i] == b'%').then(|| s.get(i + 1..i + 3)).flatten().and_then(|h| u8::from_str_radix(h, 16).ok());
        match hex {
            Some(v) => {
                out.push(v);
                i += 3;
            }
            None => {
                out.push(b[i]);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn defaults_path(host: &str) -> PathBuf {
    let id = host.replace(|c: char| !c.is_ascii_alphanumeric(), "_");
    platen_core::device::config_dir().join(format!("print-{id}.json"))
}

#[tauri::command]
pub fn print_defaults(st: State<'_, AppState>) -> Res<Option<serde_json::Value>> {
    let path = defaults_path(scanner(&st)?.host());
    Ok(std::fs::read(path).ok().and_then(|data| serde_json::from_slice(&data).ok()))
}

#[tauri::command]
pub async fn print_caps(st: State<'_, AppState>) -> Res<PrintCaps> {
    let p = printer(&st)?;
    blocking(move || p.caps()).await
}

#[tauri::command]
pub async fn print_plan(st: State<'_, AppState>, job: PrintJob) -> Res<Plan> {
    allow(&st, &job.files);
    blocking(move || job.plan()).await
}

/// JPEG of the `slot`-th sheet the job would send.
#[tauri::command]
pub async fn print_preview(job: PrintJob, slot: usize, dpi: Option<u32>) -> Res<Response> {
    let dpi = dpi.map_or(PREVIEW_DPI, |d| d.clamp(PREVIEW_DPI, 150));
    blocking(move || {
        let plan = job.plan()?;
        let sheet = *plan.order.get(slot).ok_or_else(|| anyhow::anyhow!("no such sheet"))?;
        Ok(Response::new(job.sheet(&plan, sheet, dpi)?))
    })
    .await
}

/// Send the job, emitting `print-progress` after each sheet. Returns the number of jobs sent.
#[tauri::command]
pub async fn print(app: AppHandle, st: State<'_, AppState>, job: PrintJob, skip: Option<usize>) -> Res<usize> {
    let p = printer(&st)?;
    let defaults = defaults_path(scanner(&st)?.host());
    let stop = start(&st);
    let res = blocking(move || {
        let jobs = job.run_from(&p, "scan", &stop, skip.unwrap_or(0), |done, total| {
            let _ = app.emit("print-progress", Progress { done, total });
        })?;
        let mut prefs = serde_json::json!(job.opts);
        prefs["clean"] = job.clean.into();
        let _ = std::fs::create_dir_all(platen_core::device::config_dir());
        let _ = std::fs::write(defaults, prefs.to_string());
        Ok(jobs.len())
    })
    .await;
    stopped(&st, res)
}

/// Clear the stop flag for a new copy/print and hand the worker a handle to it.
fn start(st: &AppState) -> std::sync::Arc<std::sync::atomic::AtomicBool> {
    st.stop.store(false, std::sync::atomic::Ordering::Relaxed);
    st.stop.clone()
}

/// After Stop, report "stopped" rather than whatever error the cut-off request produced.
fn stopped<T>(st: &AppState, res: Res<T>) -> Res<T> {
    match res {
        Err(_) if st.stop.load(std::sync::atomic::Ordering::Relaxed) => Err("stopped".into()),
        other => other,
    }
}

/// The print worker knows which job IDs it owns. A copy may still be scanning.
#[tauri::command]
pub async fn stop_job(st: State<'_, AppState>, scanning: bool) -> Res<()> {
    st.stop.store(true, std::sync::atomic::Ordering::Relaxed);
    if scanning {
        let sc = scanner(&st)?;
        blocking(move || { sc.cancel_scan(); Ok(()) }).await?;
    }
    Ok(())
}

fn copy_dir(st: &AppState) -> Res<PathBuf> {
    let mut g = st.copy_dir.lock().unwrap();
    if g.is_none() {
        *g = Some(if let Some(root) = st.temporary_dir() {
            let dir = root.join("copy").join(platen_core::session::Session::new_stem());
            std::fs::create_dir_all(dir.join("pages")).map_err(err)?;
            std::fs::create_dir_all(dir.join("raw")).map_err(err)?;
            dir
        } else { copy::scratch().map_err(err)? });
    }
    Ok(g.clone().unwrap())
}

/// Throw away scans from the last copy.
#[tauri::command]
pub fn copy_reset(st: State<'_, AppState>) {
    if let Some(d) = st.copy_dir.lock().unwrap().take() {
        let _ = std::fs::remove_dir_all(d);
    }
}

#[tauri::command]
pub async fn copy_scan(st: State<'_, AppState>, area: Area, color: bool) -> Res<PathBuf> {
    let (sc, dir) = (scanner(&st)?, copy_dir(&st)?);
    start(&st);
    let path = stopped(&st, blocking(move || copy::scan(&sc, area, color, &dir)).await)?;
    allow(&st, std::slice::from_ref(&path));
    Ok(path)
}

#[tauri::command]
pub async fn copy_long_top(st: State<'_, AppState>, color: bool) -> Res<TopHalf> {
    let (sc, dir) = (scanner(&st)?, copy_dir(&st)?);
    let top = blocking(move || copy::long_top(&sc, color, &dir)).await?;
    allow(&st, std::slice::from_ref(&top.path));
    Ok(top)
}

#[tauri::command]
pub async fn copy_long_bottom(st: State<'_, AppState>, top: TopHalf, color: bool) -> Res<PathBuf> {
    let (sc, dir) = (scanner(&st)?, copy_dir(&st)?);
    let path = blocking(move || copy::long_bottom(&sc, color, &dir, &top)).await?;
    allow(&st, std::slice::from_ref(&path));
    Ok(path)
}

#[tauri::command]
pub async fn copy_id_card(st: State<'_, AppState>, front: PathBuf, back: PathBuf) -> Res<PathBuf> {
    let dir = copy_dir(&st)?;
    let path = blocking(move || copy::id_card(&front, &back, &dir)).await?;
    allow(&st, std::slice::from_ref(&path));
    Ok(path)
}

#[tauri::command]
pub async fn copy_tone(st: State<'_, AppState>, files: Vec<PathBuf>, density: i32, background: u8) -> Res<Vec<PathBuf>> {
    let dir = copy_dir(&st)?;
    let out: Vec<PathBuf> = blocking(move || files.iter().map(|f| copy::tone(f, density, background, &dir)).collect::<anyhow::Result<Vec<_>>>()).await?;
    allow(&st, &out);
    Ok(out)
}
