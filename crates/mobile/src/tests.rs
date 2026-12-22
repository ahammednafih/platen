use super::*;
use platen_core::ipp;
use std::sync::{MutexGuard, OnceLock};

struct NoPdf;

impl PdfRenderer for NoPdf {
    fn render(&self, _: String, _: u32, _: u32) -> Result<RenderedPage> {
        Err(fail("no PDFs in these tests"))
    }
}

/// The core keeps its folders in a global, so the tests share one app and take turns.
fn app() -> (Arc<Platen>, PathBuf, MutexGuard<'static, ()>) {
    static APP: OnceLock<(Arc<Platen>, PathBuf)> = OnceLock::new();
    static TURN: Mutex<()> = Mutex::new(());
    let turn = TURN.lock().unwrap_or_else(|e| e.into_inner());
    let (platen, root) = APP.get_or_init(|| {
        let root = std::env::temp_dir().join(format!("platen-mobile-{}", Session::new_stem()));
        let dir = |name: &str| root.join(name).to_string_lossy().into_owned();
        (Platen::new(dir("config"), dir("cache"), dir("scans"), Arc::new(NoPdf)), root)
    });
    (platen.clone(), root.clone(), turn)
}

fn image(root: &Path, name: &str, w: u32, h: u32, tone: u8) -> String {
    let path = root.join(name);
    image::RgbImage::from_pixel(w, h, image::Rgb([tone; 3])).save(&path).unwrap();
    path.to_string_lossy().into_owned()
}

fn scan(p: &Platen, root: &Path, name: &str, pages: u32) -> SessionView {
    p.open_session(Some(name.into()), false).unwrap();
    let files = (0..pages).map(|i| image(root, &format!("{name}-{i}.png"), 160, 90, 40 + i as u8 * 40)).collect();
    p.import_files(files, None).unwrap().session
}

#[test]
fn changes_several_pages_in_one_undo_step() {
    let (p, root, _turn) = app();
    let before = scan(&p, &root, "batch", 3);
    let turned = p.change_pages(vec![2, 0], PageAction::Apply { edit: Edit::RotateRight }).unwrap();
    assert_eq!(turned.pages.iter().map(|p| p.w).collect::<Vec<_>>(), [90, 160, 90]);
    let split = p.change_pages(vec![1], PageAction::Split { vertical: true, at: 0.25 }).unwrap();
    assert_eq!(split.pages.iter().map(|p| p.w).collect::<Vec<_>>(), [90, 40, 120, 90]);
    assert!(p.change_pages(vec![9], PageAction::Delete).is_err());
    p.undo().unwrap();
    let back = p.undo().unwrap();
    assert!(back.pages.iter().map(|p| &p.file).eq(before.pages.iter().map(|p| &p.file)));
    assert!(back.can_redo);
    p.close_session();
}

#[test]
fn redaction_leaves_nothing_behind_in_the_page_or_a_new_export() {
    let (p, root, _turn) = app();
    let page = scan(&p, &root, "redact", 1).pages[0].clone();
    p.edit_page(0, Edit::Gray).unwrap();
    let gray = p.session().unwrap().pages[0].clone();
    assert!(gray.color.is_some());
    let area = Bounds { x: 0.0, y: 0.0, w: 1.0, h: 1.0 };
    assert!(p.mark_page(0, page.file, vec![Mark::Redact { area }]).is_err());
    let marked = p.mark_page(0, gray.file, vec![Mark::Redact { area }]).unwrap().session.pages[0].clone();
    assert!(marked.color.is_none());
    assert!(session::load_rgb(Path::new(&marked.path)).unwrap().pixels().all(|p| p[0] < 6));
    assert!(p.edit_page(0, Edit::Colour).is_err());
    p.close_session();
}

#[test]
fn flags_repeats_and_extracts_items() {
    let (p, root, _turn) = app();
    let s = scan(&p, &root, "review", 2);
    p.import_files(vec![image(&root, "again.png", 160, 90, 40), image(&root, "blank.png", 160, 90, 255)], None).unwrap();
    let flags: Vec<_> = p.review_pages().unwrap().into_iter().map(|f| (f.index, f.same_as)).collect();
    assert_eq!(flags, [(2, Some(0)), (3, None)]);
    let half = |x| Bounds { x, y: 0.0, w: 0.5, h: 1.0 };
    let cut = p.change_pages(vec![1], PageAction::Extract { items: vec![half(0.0), half(0.5)] }).unwrap();
    assert_eq!(cut.pages.iter().map(|p| p.w).collect::<Vec<_>>(), [160, 80, 80, 160, 160]);
    assert_eq!(cut.pages[0].file, s.pages[0].file);
    p.close_session();
}

#[test]
fn lays_out_card_sides_and_adds_the_sheet_as_one_step() {
    let (p, root, _turn) = app();
    p.open_session(Some("sheet".into()), false).unwrap();
    let upright = image(&root, "front.png", 540, 856, 60);
    let mut glass = image::RgbImage::from_pixel(1063, 709, image::Rgb([255; 3]));
    image::imageops::replace(&mut glass, &image::RgbImage::from_pixel(1011, 638, image::Rgb([90; 3])), 26, 35);
    let back = root.join("back.png");
    glass.save(&back).unwrap();
    let front = p.card_side(upright, 300).unwrap();
    assert_eq!((front.item.turns, front.item.crop.w, front.hint.is_none()), (1, 1.0, true));
    let back = p.card_side(back.to_string_lossy().into_owned(), 300).unwrap();
    assert!(back.hint.is_none() && (back.item.crop.w - 0.95).abs() < 0.02, "{:?}", (back.hint, back.item.crop.w));
    let blank = p.card_side(image(&root, "empty.png", 1063, 709, 255), 300).unwrap();
    assert!(blank.hint.is_some() && blank.item.crop.w < 1.0);

    let sheet = SheetLayout {
        format: SheetFormat::Card, items: vec![front.item, back.item], columns: 2, repeat: 1,
        gap: 8.0, margin: 10.0, center: true, marks: false, width: 35.0, height: 45.0,
    };
    assert!(!p.sheet_preview(sheet.clone()).unwrap().is_empty());
    assert!(p.sheet_preview(SheetLayout { repeat: 9, ..sheet.clone() }).is_err());
    let added = p.add_sheet(sheet.clone(), None).unwrap().session;
    assert_eq!((added.pages[0].w, added.pages[0].h, added.pages[0].dpi), (2480, 3508, 300));
    assert!(p.undo().unwrap().pages.is_empty());
    assert!(p.sheet_pdf(sheet.clone(), "../out".into()).is_err());
    assert!(p.sheet_pdf(sheet, "ID card".into()).unwrap().ends_with("ID card.pdf"));
    p.close_session();
}

#[test]
fn keeps_the_workflow_with_a_preset_and_the_usual_export_choices() {
    let (p, root, _turn) = app();
    scan(&p, &root, "workflow", 2);
    let workflow = Workflow { output: Output::Pdf500, clean: true };
    let saved = p.save_preset("Small".into(), workflow).unwrap();
    assert_eq!(saved.last().unwrap().workflow, workflow);
    p.delete_preset("Small".into());

    let usual = p.export_opts();
    let small = ExportOpts { color: false, share: true, print: false, images: false, cleanup: false, max_mb: Some(0.5) };
    let sizes = p.estimate_export(small.clone(), "1".into()).unwrap();
    assert!(sizes[0] == 0 && sizes[1] > 0 && sizes[2] == 0, "{sizes:?}");
    assert!(p.estimate_export(small.clone(), "9".into()).is_err());
    let out = p.export(small, "1".into(), false).unwrap();
    assert_eq!(out.files.len(), 1);
    assert_eq!((p.export_opts().color, p.export_opts().max_mb), (usual.color, usual.max_mb));
    p.close_session();
}

#[test]
fn edits_saved_files_as_a_new_draft_and_leaves_them_alone() {
    let (p, root, _turn) = app();
    let files = vec![image(&root, "saved-b.png", 90, 120, 200), image(&root, "saved-a.png", 160, 90, 40)];
    let before = std::fs::read(&files[0]).unwrap();
    let first = p.edit_files(files.clone(), "saved".into()).unwrap();
    assert_eq!((first.name.as_str(), first.pages[0].w, first.pages[1].w), ("saved_merged", 90, 160));
    p.edit_page(0, Edit::RotateRight).unwrap();
    assert_eq!(std::fs::read(&files[0]).unwrap(), before);
    let shown = p.drafts().into_iter().find(|d| d.name == "saved_merged").unwrap().preview.unwrap();
    assert_eq!(shown, p.session().unwrap().pages[0].path);
    assert_eq!(p.edit_files(files, "saved".into()).unwrap().name, "saved_merged_2");
    assert!(p.edit_files(vec!["/missing.png".into()], "saved".into()).is_err());
    assert!(!p.drafts().iter().any(|d| d.name == "saved_copy"));
    p.close_session();
}

#[test]
fn remembers_print_options_for_each_printer() {
    let (_p, _root, _turn) = app();
    let opts = ipp::PrintOpts { copies: 3, color: false, media: "na_letter_8.5x11in".into(), scaling: "fit".into(), quality: ipp::Quality::High, media_type: None, borderless: false };
    let mut d = printjob::Defaults { opts, clean: true };
    d.save("10.0.0.5:80").unwrap();
    d.clean = false;
    d.save("10.0.0.6:80").unwrap();
    let first: PrintDefaults = printjob::Defaults::load("10.0.0.5:80").unwrap().into();
    assert!(first.clean && !first.color && first.media == "na_letter_8.5x11in");
    assert!(!printjob::Defaults::load("10.0.0.6:80").unwrap().clean);
    assert!(printjob::Defaults::load("10.0.0.7:80").is_none());
}

#[test]
fn a_temporary_scan_leaves_only_its_exports() {
    let (p, root, _turn) = app();
    p.open_session(Some("private".into()), true).unwrap();
    let v = p.import_files(vec![image(&root, "private.png", 160, 90, 40)], None).unwrap().session;
    assert!(v.temporary && !p.drafts().iter().any(|d| d.name == "private"));
    assert!(p.open_session(Some("other".into()), false).is_err());
    assert!(p.edit_files(vec![image(&root, "saved-c.png", 90, 120, 200)], "saved".into()).is_err());
    let pdf = p.scan_to_pdf(String::new()).unwrap();
    let opts = ExportOpts { color: true, share: false, print: false, images: false, cleanup: true, max_mb: None };
    let out = p.export(opts, String::new(), false).unwrap();
    assert!(out.closed && out.files.iter().all(|f| Path::new(f).exists()));
    let kept = root.join("kept.pdf");
    std::fs::copy(&out.files[0], &kept).unwrap();
    p.close_session();
    assert!(!Path::new(&pdf).exists() && !Path::new(&v.dir).parent().unwrap().exists() && kept.exists());
    assert!(!scan(&p, &root, "after", 1).temporary);
    p.close_session();
}
