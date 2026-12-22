use crate::commands::{self, blocking};
use crate::{AppState, Res, thumbs};
use platen_core::pages::Rect;
use platen_core::{detect, session};
use std::path::PathBuf;
use tauri::State;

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
