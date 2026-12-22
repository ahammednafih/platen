//! Passport copies: the front cover and the photo and address pages, scanned one at a time from the
//! glass corner and laid out on A4.
use crate::capture::{self, Captured, Settings};
use crate::escl::{self, ColorMode, ScanOpts, Scanner};
use crate::session::{self, Kind, Page, Session};
use anyhow::Result;
use image::{RgbImage, imageops};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::time::Instant;

/// One closed passport page (88 × 125 mm) with room for placing it by hand.
const PAGE_MM: (f32, f32) = (90.0, 128.0);
const SPREAD_MM: (f32, f32) = (2.0 * PAGE_MM.0, PAGE_MM.1);
const GAP_MM: f32 = 5.0;

#[derive(Clone, Copy, Debug, Default, PartialEq, Serialize, Deserialize)]
pub enum Layout {
    /// Cover, photo page and address page on one A4 sheet at actual size.
    #[default]
    OnePage,
    /// Cover above the open photo spread, then the open address spread on a second sheet.
    TwoPages,
    /// Cover and both open spreads on one sheet, scaled down to fit.
    Shrunk,
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
pub enum Part {
    Cover,
    Photo,
    Address,
}

impl Layout {
    fn region(self, part: Part) -> (u32, u32) {
        let (w, h) = if part == Part::Cover || self == Layout::OnePage { PAGE_MM } else { SPREAD_MM };
        (px(w, 300), px(h, 300))
    }
}

fn px(mm: f32, dpi: u32) -> u32 {
    (mm * dpi as f32 / 25.4).round() as u32
}

pub fn scan(scanner: &Scanner, s: Settings, layout: Layout, part: Part, dir: &Path) -> Result<PathBuf> {
    let (width, height) = layout.region(part);
    let path = dir.join("raw").join(format!("{}_{part:?}.jpg", Session::new_stem()).to_lowercase());
    std::fs::write(&path, scanner.scan(ScanOpts { dpi: s.dpi, mode: s.mode, width, height })?)?;
    Ok(path)
}

/// The finished sheets from the cover, photo and address scans, saved as session pages.
pub fn finish(s: Settings, layout: Layout, parts: &[PathBuf; 3], dir: &Path) -> Result<Vec<Captured>> {
    let t0 = Instant::now();
    let load = |i: usize, part| Ok::<_, anyhow::Error>(at_dpi(session::load_rgb(&parts[i])?, layout, part, s.dpi));
    let (cover, photo, address) = (load(0, Part::Cover)?, load(1, Part::Photo)?, load(2, Part::Address)?);
    let sheets = compose(layout, &cover, &photo, &address, s.dpi);
    let n = sheets.len();
    let mut out = Vec::new();
    for (i, sheet) in sheets.into_iter().enumerate() {
        let jpeg = match s.mode {
            ColorMode::BlackWhite => session::encode_gray(&capture::black_and_white(&sheet), 90)?,
            _ => session::encode_rgb(&sheet, 92)?,
        };
        let file = format!("{}.jpg", Session::new_stem());
        std::fs::write(dir.join("pages").join(&file), jpeg)?;
        let page = Page { file, kind: Kind::A4, dpi: s.dpi, w: sheet.width(), h: sheet.height(), secs: 0.0, color: None };
        let note = if n == 1 { "Passport page".into() } else { format!("Passport page {} of {n}", i + 1) };
        out.push(Captured { page, note });
    }
    if let Some(first) = out.first_mut() {
        first.page.secs = t0.elapsed().as_secs_f32();
    }
    Ok(out)
}

/// Resolution can change between the scans, so bring a part to the size it should have at `dpi`.
fn at_dpi(img: RgbImage, layout: Layout, part: Part, dpi: u32) -> RgbImage {
    let (w, h) = layout.region(part);
    let (w, h) = (w * dpi / 300, h * dpi / 300);
    if img.width().abs_diff(w) * 20 <= w {
        return img;
    }
    imageops::resize(&img, w, h, imageops::FilterType::Triangle)
}

pub fn compose(layout: Layout, cover: &RgbImage, photo: &RgbImage, address: &RgbImage, dpi: u32) -> Vec<RgbImage> {
    let a4 = || RgbImage::from_pixel(escl::A4_W * dpi / 300, escl::A4_H * dpi / 300, image::Rgb([255, 255, 255]));
    let at = |mm: f32| px(mm, dpi) as i64;
    match layout {
        Layout::OnePage => {
            let mut sheet = a4();
            imageops::replace(&mut sheet, cover, 0, 0);
            imageops::replace(&mut sheet, photo, at(PAGE_MM.0 + GAP_MM), 0);
            imageops::replace(&mut sheet, address, 0, at(PAGE_MM.1 + GAP_MM));
            vec![sheet]
        }
        Layout::TwoPages => {
            let (mut first, mut second) = (a4(), a4());
            imageops::replace(&mut first, cover, 0, 0);
            imageops::replace(&mut first, photo, 0, at(PAGE_MM.1 + GAP_MM));
            imageops::replace(&mut second, address, 0, 0);
            vec![first, second]
        }
        Layout::Shrunk => {
            let mut sheet = a4();
            let k = sheet.height() as f32 / (3.0 * px(PAGE_MM.1, dpi) as f32 + 2.0 * px(GAP_MM, dpi) as f32);
            let mut y = 0i64;
            for img in [cover, photo, address] {
                let (w, h) = ((img.width() as f32 * k) as u32, (img.height() as f32 * k) as u32);
                imageops::replace(&mut sheet, &imageops::resize(img, w.max(1), h.max(1), imageops::FilterType::Triangle), 0, y);
                y += h as i64 + (px(GAP_MM, dpi) as f32 * k) as i64;
            }
            vec![sheet]
        }
    }
}

pub fn last_layout() -> Layout {
    std::fs::read(crate::device::config_dir().join("passport.json"))
        .ok()
        .and_then(|b| serde_json::from_slice(&b).ok())
        .unwrap_or_default()
}

pub fn remember_layout(layout: Layout) {
    let dir = crate::device::config_dir();
    let _ = std::fs::create_dir_all(&dir);
    let _ = std::fs::write(dir.join("passport.json"), serde_json::to_vec(&layout).unwrap_or_default());
}

#[cfg(test)]
mod tests {
    use super::*;

    fn part(layout: Layout, part: Part, c: u8) -> RgbImage {
        let (w, h) = layout.region(part);
        RgbImage::from_pixel(w, h, image::Rgb([c, c, c]))
    }

    fn parts(layout: Layout) -> [RgbImage; 3] {
        [part(layout, Part::Cover, 10), part(layout, Part::Photo, 20), part(layout, Part::Address, 30)]
    }

    #[test]
    fn one_page_fits_cover_photo_and_address_at_actual_size() {
        let [c, p, a] = parts(Layout::OnePage);
        let sheets = compose(Layout::OnePage, &c, &p, &a, 300);
        assert_eq!(sheets.len(), 1);
        let s = &sheets[0];
        assert_eq!((s.width(), s.height()), (escl::A4_W, escl::A4_H));
        assert_eq!(s.get_pixel(px(45.0, 300), px(60.0, 300))[0], 10);
        assert_eq!(s.get_pixel(px(140.0, 300), px(60.0, 300))[0], 20);
        assert_eq!(s.get_pixel(px(45.0, 300), px(200.0, 300))[0], 30);
        assert_eq!(s.get_pixel(px(140.0, 300), px(200.0, 300))[0], 255);
    }

    #[test]
    fn a_part_scanned_at_another_resolution_keeps_its_size_on_paper() {
        let (w, h) = Layout::OnePage.region(Part::Photo);
        let double = RgbImage::from_pixel(w * 2, h * 2, image::Rgb([20, 20, 20]));
        let fixed = at_dpi(double, Layout::OnePage, Part::Photo, 300);
        assert_eq!((fixed.width(), fixed.height()), (w, h));
        let near = RgbImage::from_pixel(w - 7, h - 3, image::Rgb([20, 20, 20]));
        let kept = at_dpi(near, Layout::OnePage, Part::Photo, 300);
        assert_eq!((kept.width(), kept.height()), (w - 7, h - 3));
    }

    #[test]
    fn two_pages_keep_whole_spreads_at_actual_size() {
        let [c, p, a] = parts(Layout::TwoPages);
        let sheets = compose(Layout::TwoPages, &c, &p, &a, 300);
        assert_eq!(sheets.len(), 2);
        assert_eq!(sheets[0].get_pixel(px(45.0, 300), px(60.0, 300))[0], 10);
        assert_eq!(sheets[0].get_pixel(px(170.0, 300), px(200.0, 300))[0], 20);
        assert_eq!(sheets[1].get_pixel(px(170.0, 300), px(60.0, 300))[0], 30);
    }

    #[test]
    fn shrunk_puts_all_three_on_one_sheet() {
        let [c, p, a] = parts(Layout::Shrunk);
        let sheets = compose(Layout::Shrunk, &c, &p, &a, 300);
        assert_eq!(sheets.len(), 1);
        let s = &sheets[0];
        assert_eq!(s.get_pixel(20, 20)[0], 10);
        assert_eq!(s.get_pixel(20, s.height() / 2)[0], 20);
        assert_eq!(s.get_pixel(20, s.height() - 20)[0], 30);
    }
}
