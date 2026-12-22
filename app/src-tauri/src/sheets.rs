use crate::commands::{self, PageResult, blocking};
use crate::{AppState, Res, thumbs};
use platen_core::layout::Layout;
use platen_core::pages::Rect;
use platen_core::session::{self, Kind, Page, Session};
use platen_core::{capture::Captured, detect, pdf};
use std::path::PathBuf;
use tauri::State;
use tauri::ipc::Response;
use tauri_plugin_dialog::DialogExt;

fn checked(st: &AppState, mut layout: Layout) -> Res<Layout> {
    for part in &mut layout.items {
        part.path = thumbs::allowed(st, &part.path).ok_or("That page is no longer available")?;
    }
    Ok(layout)
}

#[tauri::command]
pub async fn inspect_card(st: State<'_, AppState>, path: PathBuf) -> Res<(u32, u32, f32, Option<Rect>)> {
    let path = thumbs::allowed(&st, &path).ok_or("That side is no longer available")?;
    blocking(move || {
        let image = session::load_rgb(&path)?;
        let (angle, bounds) = detect::card(&image);
        Ok((image.width(), image.height(), angle, bounds))
    }).await
}

#[tauri::command]
pub async fn detect_items(st: State<'_, AppState>, path: PathBuf) -> Res<Vec<Rect>> {
    let path = thumbs::allowed(&st, &path).ok_or("That page is no longer available")?;
    blocking(move || Ok(detect::items(&session::load_rgb(&path)?))).await
}

#[tauri::command]
pub async fn review_pages(st: State<'_, AppState>) -> Res<detect::Flags> {
    let dir = commands::session_dir(&st)?;
    let pages = st.session.lock().unwrap().as_ref().ok_or("No open scan")?.pages.clone();
    blocking(move || detect::review(&dir, &pages)).await
}

#[tauri::command]
pub async fn layout_preview(st: State<'_, AppState>, layout: Layout) -> Res<Response> {
    let layout = checked(&st, layout)?;
    blocking(move || Ok(Response::new(session::encode_rgb(&layout.compose(90)?, 92)?))).await
}

#[tauri::command]
pub async fn add_layout(st: State<'_, AppState>, layout: Layout, at: Option<usize>) -> Res<PageResult> {
    let layout = checked(&st, layout)?;
    let dir = commands::session_dir(&st)?;
    let dest = dir.join("pages");
    let page = blocking(move || {
        let sheet = layout.compose(300)?;
        let file = format!("{}_sheet.jpg", Session::new_stem());
        std::fs::write(dest.join(&file), session::encode_rgb(&sheet, 95)?)?;
        Ok(Page { file, kind: Kind::A4, w: sheet.width(), h: sheet.height(), dpi: 300, secs: 0.0, color: None })
    }).await?;
    if dir != commands::session_dir(&st)? {
        return Err("The open scan changed".into());
    }
    commands::place(&st, Captured { page, note: "Added A4 sheet".into() }, None, at)
}

#[tauri::command]
pub async fn layout_pdf(app: tauri::AppHandle, st: State<'_, AppState>, layout: Layout, save: bool) -> Res<Option<PathBuf>> {
    let layout = checked(&st, layout)?;
    let print_dir = st.print_dir();
    let out = blocking(move || {
        let path = if save {
            let Some(file) = app.dialog().file().add_filter("PDF", &["pdf"]).set_file_name("Sheet.pdf").blocking_save_file() else {
                return Ok(None);
            };
            let path = file.into_path()?;
            anyhow::ensure!(!path.starts_with(crate::temporary::root()), "Save outside the temporary folder");
            anyhow::ensure!(path.extension().is_some_and(|e| e.eq_ignore_ascii_case("pdf")), "Save the sheet as a PDF");
            path
        } else {
            let dir = print_dir;
            std::fs::create_dir_all(&dir)?;
            dir.join("Sheet.pdf")
        };
        let data = session::encode_rgb(&layout.compose(300)?, 95)?;
        pdf::write(&path, &[pdf::JpegPage { data, dpi: 300.0 }])?;
        Ok(Some(path))
    }).await?;
    if let Some(path) = &out {
        st.picked.lock().unwrap().insert(path.clone());
    }
    Ok(out)
}
