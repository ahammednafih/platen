use crate::adjust::{self, Edit};
use crate::capture;
use crate::fill::Fill;
use crate::session::Page;
use anyhow::{Result, ensure};
use serde::Deserialize;
use std::path::Path;

#[derive(Debug)]
pub(crate) struct Unchanged(pub &'static str);

impl std::fmt::Display for Unchanged {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(self.0)
    }
}

impl std::error::Error for Unchanged {}

#[derive(Deserialize)]
pub enum Action {
    Apply(Edit),
    Fill,
    Delete,
    Split { vertical: bool, at: f32 },
    Extract(Vec<Rect>),
}

#[derive(Clone, Copy, Debug, serde::Serialize, Deserialize)]
pub struct Rect {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

impl Rect {
    pub fn crop(self) -> Edit {
        Edit::CropTo { x: self.x, y: self.y, w: self.w, h: self.h }
    }
}

pub fn change(dir: &Path, mut pages: Vec<Page>, mut indices: Vec<usize>, action: Action, fill: Fill) -> Result<Vec<Page>> {
    indices.sort_unstable();
    indices.dedup();
    ensure!(!indices.is_empty() && indices.last().is_some_and(|&i| i < pages.len()), "Select pages in this scan");
    let mut changed = false;
    for &i in indices.iter().rev() {
        let page = &pages[i];
        let apply = |e| adjust::edit_page(dir, page, e).map(|c| c.page);
        let replacements = match &action {
            Action::Delete => Vec::new(),
            Action::Split { vertical, at } => {
                let cut = *at;
                ensure!((0.05..=0.95).contains(&cut), "Choose a split between 5% and 95%");
                let part = |a, b| if *vertical {
                    Edit::CropTo { x: a, y: 0.0, w: b - a, h: 1.0 }
                } else {
                    Edit::CropTo { x: 0.0, y: a, w: 1.0, h: b - a }
                };
                vec![apply(part(0.0, cut))?, apply(part(cut, 1.0))?]
            }
            Action::Extract(boxes) => {
                ensure!(indices.len() == 1 && (1..=32).contains(&boxes.len()), "Choose 1–32 items from one scan");
                boxes.iter().map(|r| apply(r.crop())).collect::<Result<Vec<_>>>()?
            }
            action => {
                let result = match action {
                    Action::Fill => capture::fill_page(dir, page, fill).map(|c| c.page),
                    Action::Apply(Edit::Despeckle { .. }) => apply(Edit::Despeckle { dpi: page.dpi }),
                    Action::Apply(e) => apply(*e),
                    _ => unreachable!(),
                };
                match result {
                    Err(e) if indices.len() > 1 && e.is::<Unchanged>() => continue,
                    r => vec![r?],
                }
            }
        };
        pages.splice(i..=i, replacements);
        changed = true;
    }
    ensure!(changed, "No selected pages needed this change");
    Ok(pages)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::session::{self, Kind, Session};

    #[test]
    fn changes_in_document_order_and_preserves_originals() {
        let dir = crate::copy::scratch().unwrap();
        let before: Vec<_> = (0..3).map(|i| {
            let file = format!("{i}.jpg");
            let image = image::RgbImage::new(160, 90);
            std::fs::write(dir.join("pages").join(&file), session::encode_rgb(&image, 95).unwrap()).unwrap();
            Page { file, w: 160, h: 90, dpi: 300, secs: 0.0, color: None, kind: Kind::A4 }
        }).collect();
        let run = |action| change(&dir, before.clone(), vec![2, 0, 0], action, Fill::Off).unwrap();
        let split = run(Action::Split { vertical: true, at: 0.25 });
        assert_eq!(split.iter().map(|p| p.w).collect::<Vec<_>>(), [40, 120, 160, 40, 120]);
        assert_eq!(split.iter().map(|p| &p.file).collect::<std::collections::HashSet<_>>().len(), 5);
        assert_eq!(run(Action::Delete)[0].file, before[1].file);
        let rotated = run(Action::Apply(Edit::RotateRight));
        assert_eq!(rotated.iter().map(|p| p.w).collect::<Vec<_>>(), [90, 160, 90]);
        let mut history = crate::history::History::default();
        history.record(before);
        let restored = history.undo(rotated).unwrap();
        let s = Session::open(dir.clone()).unwrap();
        assert!(restored.iter().all(|p| s.page_path(p).exists()));
        std::fs::remove_dir_all(dir).unwrap();
    }
}
