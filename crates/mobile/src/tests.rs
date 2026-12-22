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
