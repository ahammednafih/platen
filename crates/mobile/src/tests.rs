use super::*;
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
    p.open_session(Some(name.into())).unwrap();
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
