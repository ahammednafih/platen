use crate::adjust;
use crate::pages::Rect;
use crate::session::{self, Page};
use anyhow::Result;
use image::{Rgb, RgbImage, imageops};
use serde::Serialize;
use std::path::Path;

fn small(img: &RgbImage) -> RgbImage {
    let factor = (img.width().max(img.height()) as f32 / 800.0).max(1.0);
    imageops::thumbnail(img, (img.width() as f32 / factor).ceil() as u32, (img.height() as f32 / factor).ceil() as u32)
}

pub fn items(img: &RgbImage) -> Vec<Rect> {
    let s = small(img);
    let (w, h) = s.dimensions();
    let mut edge: Vec<&Rgb<u8>> = Vec::new();
    for x in 0..w {
        edge.extend([s.get_pixel(x, 0), s.get_pixel(x, h - 1)]);
    }
    for y in 0..h {
        edge.extend([s.get_pixel(0, y), s.get_pixel(w - 1, y)]);
    }
    edge.sort_unstable_by_key(|p| p.0.iter().map(|v| *v as u16).sum::<u16>());
    let bg = edge[edge.len() / 2];
    let (nx, ny) = (w.div_ceil(4), h.div_ceil(4));
    let mut cells = vec![0u8; (nx * ny) as usize];
    for (x, y, p) in s.enumerate_pixels() {
        if (0..3).any(|i| p[i].abs_diff(bg[i]) > 27) {
            cells[((y / 4) * nx + x / 4) as usize] += 1;
        }
    }
    let mut out = Vec::new();
    for start in 0..nx * ny {
        if cells[start as usize] < 3 { continue; }
        let mut stack = vec![start];
        let (mut l, mut t, mut r, mut b) = (nx, ny, 0, 0);
        let mut count = 0;
        while let Some(pos) = stack.pop() {
            if std::mem::take(&mut cells[pos as usize]) < 3 { continue; }
            count += 1;
            let (x, y) = (pos % nx, pos / nx);
            (l, t, r, b) = (l.min(x), t.min(y), r.max(x + 1), b.max(y + 1));
            for j in y.saturating_sub(1)..=(y + 1).min(ny - 1) {
                for i in x.saturating_sub(1)..=(x + 1).min(nx - 1) {
                    if cells[(j * nx + i) as usize] >= 3 { stack.push(j * nx + i); }
                }
            }
        }
        if r - l < 5 || b - t < 5 || (r - l) * (b - t) < nx * ny / 100 || count * 6 < (r - l) * (b - t) { continue; }
        let (x, y) = (l as f32 * 4. / w as f32, t as f32 * 4. / h as f32);
        out.push(Rect { x, y, w: (r as f32 * 4. / w as f32).min(1.) - x, h: (b as f32 * 4. / h as f32).min(1.) - y });
    }
    out.truncate(32);
    out
}

pub fn card(img: &RgbImage) -> (f32, Option<Rect>) {
    let mut s = small(img);
    let angle = -adjust::skew(&s);
    if angle.abs() > 0.05 {
        s = adjust::rotate(&s, angle, Rgb([255; 3]));
    }
    let bounds = items(&s).into_iter().filter(|r| {
        let ratio = r.w * s.width() as f32 / (r.h * s.height() as f32);
        (1.38..=1.8).contains(&ratio) || (0.55..=0.73).contains(&ratio)
    }).max_by(|a,b| (a.w * a.h).total_cmp(&(b.w * b.h)));
    (angle, bounds)
}

#[derive(Serialize)]
pub struct Flags {
    pub blank: Vec<usize>,
    pub duplicates: Vec<(usize, usize)>,
}

pub fn review(dir: &Path, pages: &[Page]) -> Result<Flags> {
    let mut flags = Flags { blank: vec![], duplicates: vec![] };
    let mut seen = std::collections::HashMap::new();
    for (i, page) in pages.iter().enumerate() {
        let img = small(&session::load_rgb(&dir.join("pages").join(&page.file))?);
        let gray = imageops::grayscale(&img);
        if gray.pixels().filter(|p| p[0] < 200).count() * 1000 < gray.len() {
            flags.blank.push(i);
        } else {
            let key = (page.mm(), imageops::thumbnail(&gray, 64, 64).into_raw());
            if let Some(&first) = seen.get(&key) {
                flags.duplicates.push((i, first));
            } else {
                seen.insert(key, i);
            }
        }
    }
    Ok(flags)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flags_blank_and_matching_pages_without_changing_the_scan() {
        use crate::session::Kind;
        let dir = crate::copy::scratch().unwrap();
        let mut pages = vec![];
        for (i, b) in [255, 120, 120, 160].into_iter().enumerate() {
            let file = format!("{i}.jpg");
            let img = RgbImage::from_pixel(200, 120, Rgb([b; 3]));
            img.save(dir.join("pages").join(&file)).unwrap();
            pages.push(Page { file, kind: Kind::A4, dpi: 300, w: 200, h: 120, secs: 0., color: None });
        }
        let flags = review(&dir, &pages).unwrap();
        assert_eq!(flags.blank, [0]);
        assert_eq!(flags.duplicates, [(2, 1)]);
        assert!(pages.iter().all(|p| dir.join("pages").join(&p.file).exists()));
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn separates_items_and_ignores_dust_on_light_or_dark_glass() {
        for bg in [0, 255] {
            let mut img = RgbImage::from_pixel(800, 600, Rgb([bg; 3]));
            assert!(items(&img).is_empty());
            for x in [40, 440] {
                imageops::replace(&mut img, &RgbImage::from_pixel(320, 200, Rgb([100; 3])), x, 80);
            }
            img.put_pixel(330, 490, Rgb([100; 3]));
            let boxes = items(&img);
            assert_eq!(boxes.len(), 2);
            assert!((boxes[0].w - 0.4).abs() < 0.001);
            assert!((boxes[1].x - 0.55).abs() < 0.001);
        }
    }
}
