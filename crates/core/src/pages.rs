use crate::adjust::{self, Edit};
use crate::capture;
use crate::fill::Fill;
use crate::session::{self, Page, Session};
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

/// One mark on a page, with its area in fractions of the page.
pub enum Mark {
    Redact(Rect),
    Highlight(Rect),
    /// A transparent PNG stretched over the area: text or a signature.
    Ink(Rect, Vec<u8>),
}

/// Like `annotate`, from separate marks, so a phone never holds a second full-size page in memory.
pub fn mark(dir: &Path, page: &Page, marks: &[Mark]) -> Result<Page> {
    let mut img = session::load_rgb(&dir.join("pages").join(&page.file))?;
    let (w, h) = img.dimensions();
    let span = |start: f32, len: f32, full: u32| {
        let px = |v: f32| (v.clamp(0.0, 1.0) * full as f32) as f64;
        (px(start).floor() as u32, (px(start + len).ceil() as u32).min(full))
    };
    for m in marks {
        let (Mark::Redact(r) | Mark::Highlight(r) | Mark::Ink(r, _)) = m;
        ensure!([r.x, r.y, r.w, r.h].iter().all(|v| v.is_finite()) && r.w > 0.0 && r.h > 0.0, "That mark has no area");
        if let Mark::Ink(_, png) = m {
            let ink = image::load_from_memory_with_format(png, image::ImageFormat::Png)?.into_rgba8();
            let px = |v: f32, full: u32| ((v * full as f32).round() as u32).clamp(1, full * 2);
            let ink = image::imageops::resize(&ink, px(r.w, w), px(r.h, h), image::imageops::FilterType::Triangle);
            let (left, top) = ((r.x * w as f32).round() as i64, (r.y * h as f32).round() as i64);
            for (x, y, p) in ink.enumerate_pixels() {
                let (x, y) = (left + x as i64, top + y as i64);
                if (0..w as i64).contains(&x) && (0..h as i64).contains(&y) {
                    blend(img.get_pixel_mut(x as u32, y as u32), p.0);
                }
            }
            continue;
        }
        let colour = if matches!(m, Mark::Redact(_)) { [0, 0, 0, 255] } else { [255, 210, 0, 97] };
        let ((left, right), (top, bottom)) = (span(r.x, r.w, w), span(r.y, r.h, h));
        for y in top..bottom {
            for x in left..right {
                blend(img.get_pixel_mut(x, y), colour);
            }
        }
    }
    save_marked(dir, page, &img)
}

fn blend(p: &mut image::Rgb<u8>, ink: [u8; 4]) {
    let alpha = ink[3] as u32;
    for c in 0..3 {
        p[c] = ((alpha * ink[c] as u32 + (255 - alpha) * p[c] as u32 + 127) / 255) as u8;
    }
}

fn save_marked(dir: &Path, page: &Page, img: &image::RgbImage) -> Result<Page> {
    let file = format!("{}_marked.jpg", Session::new_stem());
    std::fs::write(dir.join("pages").join(&file), session::encode_rgb(img, 95)?)?;
    Ok(Page { file, color: None, ..page.clone() })
}

/// Bake the overlay into new pixels. No original or colour fallback travels with the result.
pub fn annotate(dir: &Path, page: &Page, overlay: &[u8]) -> Result<Page> {
    let mut img = session::load_rgb(&dir.join("pages").join(&page.file))?;
    let layer = image::load_from_memory_with_format(overlay, image::ImageFormat::Png)?.into_rgba8();
    ensure!(layer.dimensions() == img.dimensions(), "The page changed. Reopen markup.");
    for (p, ink) in img.pixels_mut().zip(layer.pixels()) {
        blend(p, ink.0);
    }
    save_marked(dir, page, &img)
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
    use crate::session::Kind;

    #[test]
    fn opaque_marks_remove_pixels_and_colour_links_from_the_export() {
        let dir = crate::copy::scratch().unwrap();
        let mut scan = Session::open(dir.clone()).unwrap();
        let src = image::RgbImage::from_pixel(100, 80, image::Rgb([255, 0, 0]));
        let page = Page { file: "test.jpg".into(), w: 100, h: 80, dpi: 300, secs: 0., color: Some("original.jpg".into()), kind: Kind::A4 };
        let original = session::encode_rgb(&src, 95).unwrap();
        std::fs::write(scan.page_path(&page), &original).unwrap();
        let layer = image::RgbaImage::from_fn(100, 80, |x, _| image::Rgba([0, 0, 0, if x < 60 { 255 } else { 0 }]));
        let mut bytes = std::io::Cursor::new(vec![]);
        layer.write_to(&mut bytes, image::ImageFormat::Png).unwrap();
        let result = annotate(&dir, &page, bytes.get_ref()).unwrap();
        assert!(result.color.is_none());
        let img = session::load_rgb(&scan.page_path(&result)).unwrap();
        assert!(img.get_pixel(25, 40)[0] < 4 && img.get_pixel(80, 40)[0] > 248);
        scan.pages.push(result);
        let pdf = dir.join("out.pdf");
        scan.write_pdf(&pdf).unwrap();
        assert!(!std::fs::read(pdf).unwrap().windows(original.len()).any(|b| b == original));
        assert_eq!(std::fs::read(scan.page_path(&page)).unwrap(), original);
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn separate_marks_cover_whole_pixels_and_stay_on_the_page() {
        let dir = crate::copy::scratch().unwrap();
        let page = Page { file: "test.png".into(), w: 100, h: 80, dpi: 300, secs: 0., color: Some("original.jpg".into()), kind: Kind::A4 };
        image::RgbImage::from_pixel(100, 80, image::Rgb([255; 3])).save(dir.join("pages/test.png")).unwrap();
        let mut png = std::io::Cursor::new(vec![]);
        image::RgbaImage::from_pixel(4, 4, image::Rgba([0, 0, 255, 255])).write_to(&mut png, image::ImageFormat::Png).unwrap();
        let area = |x, y, w, h| Rect { x, y, w, h };
        let out = mark(&dir, &page, &[
            Mark::Redact(area(0.105, 0.105, 0.29, 0.29)),
            Mark::Highlight(area(0.6, 0.0, 0.2, 0.2)),
            Mark::Ink(area(0.9, 0.9, 0.5, 0.5), png.into_inner()),
        ]).unwrap();
        assert!(out.color.is_none());
        let img = session::load_rgb(&dir.join("pages").join(&out.file)).unwrap();
        for (x, y) in [(10, 8), (39, 31), (25, 20)] {
            assert!(img.get_pixel(x, y)[0] < 12, "{x},{y} shows {:?}", img.get_pixel(x, y));
        }
        assert!(img.get_pixel(50, 60)[0] > 245);
        assert!(img.get_pixel(70, 8)[2] < 180 && img.get_pixel(70, 8)[0] > 240);
        assert!(img.get_pixel(96, 76)[2] > 200 && img.get_pixel(96, 76)[0] < 60);
        assert!(mark(&dir, &page, &[Mark::Redact(area(0.1, 0.1, 0.0, 0.2))]).is_err());
        std::fs::remove_dir_all(dir).unwrap();
    }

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
