use crate::adjust;
use crate::pages::Rect;
use crate::session;
use crate::sheet::Paper;
use anyhow::{Result, ensure};
use image::{Rgb, RgbImage, imageops};
use serde::Deserialize;
use std::path::PathBuf;

#[derive(Clone, Copy, Debug, Deserialize, PartialEq)]
pub enum Format {
    Card,
    Photo,
    Pages,
}

#[derive(Clone, Debug, Deserialize)]
pub struct Item {
    pub path: PathBuf,
    pub crop: Rect,
    pub turns: u8,
    pub angle: f32,
}

#[derive(Clone, Debug, Deserialize)]
pub struct Layout {
    pub format: Format,
    pub items: Vec<Item>,
    pub columns: u32,
    pub repeat: u32,
    pub gap: f32,
    pub margin: f32,
    pub center: bool,
    pub marks: bool,
    pub width: f32,
    pub height: f32,
}

impl Layout {
    pub fn compose(&self, dpi: u32) -> Result<RgbImage> {
        ensure!((1..=16).contains(&self.items.len()) && (1..=32).contains(&self.repeat), "Choose 1–16 pages");
        let total = self.items.len() as u32 * self.repeat;
        let cols = self.columns;
        ensure!((1..=8).contains(&cols) && total <= 64, "Too many items for one sheet");
        ensure!((0.0..=40.0).contains(&self.gap) && (4.0..=60.0).contains(&self.margin), "Check the margins and spacing");
        let rows = total.div_ceil(cols);
        let cols = cols.min(total);
        let gap = self.gap;
        let cell = |length, n| (length - 2.0 * self.margin - (n - 1) as f32 * gap) / n as f32;
        let (cw, ch) = match self.format {
            Format::Card => (85.6, 54.0),
            Format::Photo => (self.width, self.height),
            Format::Pages => (cell(210.0, cols), cell(297.0, rows)),
        };
        let remaining = |length, n, size| length - n as f32 * size - (n - 1) as f32 * gap;
        let (dx, dy) = (remaining(210.0, cols, cw), remaining(297.0, rows, ch));
        ensure!(cw >= 5.0 && ch >= 5.0 && dx + 0.001 >= self.margin * 2.0 && dy + 0.001 >= self.margin * 2.0,
            "This layout won’t fit on A4. Reduce the spacing, margins or number of copies.");
        let px = |mm: f32| (mm * dpi as f32 / 25.4).round() as u32;
        let (w, h) = Paper::A4.px(dpi);
        let mut sheet = RgbImage::from_pixel(w, h, Rgb([255; 3]));
        for (i, item) in self.items.iter().enumerate() {
            let image = item.render(px(cw), px(ch), self.format == Format::Photo)?;
            for k in 0..self.repeat {
                let slot = k * self.items.len() as u32 + i as u32;
                let x = px(dx / 2.0 + (slot % cols) as f32 * (cw + gap)) + (px(cw) - image.width()) / 2;
                let top = if self.center { dy / 2.0 } else { self.margin };
                let y = px(top + (slot / cols) as f32 * (ch + gap)) + (px(ch) - image.height()) / 2;
                imageops::replace(&mut sheet, &image, i64::from(x), i64::from(y));
                if self.marks {
                    let len = px(2.0f32.min(gap / 2.0));
                    for offset in 1..=len {
                        for cx in [x, x + image.width() - 1] {
                            for cy in [y - offset, y + image.height() - 1 + offset] {
                                sheet.put_pixel(cx, cy, Rgb([105; 3]));
                            }
                        }
                        for cy in [y, y + image.height() - 1] {
                            for cx in [x - offset, x + image.width() - 1 + offset] {
                                sheet.put_pixel(cx, cy, Rgb([105; 3]));
                            }
                        }
                    }
                }
            }
        }
        Ok(sheet)
    }
}

impl Item {
    fn render(&self, w: u32, h: u32, photo: bool) -> Result<RgbImage> {
        let mut img = session::load_rgb(&self.path)?;
        if self.angle != 0.0 {
            img = adjust::rotate(&img, self.angle.clamp(-15.0, 15.0), Rgb([255; 3]));
        }
        if self.crop.w < 1.0 || self.crop.h < 1.0 {
            img = adjust::apply(img, self.crop.crop())?.0;
        }
        img = match self.turns % 4 {
            1 => imageops::rotate90(&img),
            2 => imageops::rotate180(&img),
            3 => imageops::rotate270(&img),
            _ => img,
        };
        if photo {
            Ok(image::DynamicImage::ImageRgb8(img).resize_to_fill(w, h, imageops::FilterType::Triangle).into_rgb8())
        } else {
            let scale = (w as f32 / img.width() as f32).min(h as f32 / img.height() as f32);
            let width = ((img.width() as f32 * scale).round() as u32).clamp(1, w);
            let height = ((img.height() as f32 * scale).round() as u32).clamp(1, h);
            Ok(imageops::resize(&img, width, height, imageops::FilterType::Triangle))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample(dir: &std::path::Path) -> Layout {
        let items = [32, 96].into_iter().map(|tone| {
            let path = dir.join(format!("side-{tone}.png"));
            RgbImage::from_pixel(856, 540, Rgb([tone; 3])).save(&path).unwrap();
            Item { path, crop: Rect { x: 0., y: 0., w: 1., h: 1. }, turns: 0, angle: 0. }
        }).collect();
        Layout { format: Format::Card, items, columns: 2, repeat: 1, gap: 8., margin: 10., center: true, marks: false, width: 35., height: 45. }
    }

    #[test]
    fn card_layout_preserves_size_spacing_and_order() {
        let dir = crate::copy::scratch().unwrap();
        let mut layout = sample(&dir);
        let image = layout.compose(127).unwrap();
        assert_eq!(image.dimensions(), (1050, 1485));
        let line = image.rows().nth(742).unwrap().map(|p| p[0]).collect::<Vec<_>>();
        assert_eq!(&line[77..505], &[32; 428]);
        assert_eq!(&line[505..545], &[255; 40]);
        assert_eq!(&line[545..973], &[96; 428]);
        layout.columns = 1;
        layout.items.swap(0, 1);
        let image = layout.compose(127).unwrap();
        assert_eq!(image.get_pixel(525, 600)[0], 96);
        assert_eq!(image.get_pixel(525, 900)[0], 32);
        layout.columns = 2;
        layout.repeat = 4;
        assert!(layout.compose(60).is_ok());
        layout.repeat = 5;
        assert!(layout.compose(60).is_err());
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn photo_grid_fills_the_selected_size_and_leaves_cut_marks() {
        let dir = crate::copy::scratch().unwrap();
        let mut layout = sample(&dir);
        layout.format = Format::Photo;
        layout.marks = true;
        layout.center = false;
        let image = layout.compose(127).unwrap();
        assert_eq!(image.get_pixel(330, 49)[0], 105);
        assert_eq!(image.get_pixel(330, 50)[0], 32);
        assert_eq!(image.get_pixel(504, 274)[0], 32);
        layout.margin = 1.;
        assert!(layout.compose(60).is_err());
        std::fs::remove_dir_all(dir).unwrap();
    }
}
