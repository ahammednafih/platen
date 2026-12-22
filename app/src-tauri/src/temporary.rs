use crate::AppState;
use anyhow::Result;
use platen_core::{device, session::Session};
use std::fs::{self, File};
use std::path::{Path, PathBuf};

pub struct Temporary {
    pub dir: PathBuf,
    _lock: File,
}

pub fn root() -> PathBuf {
    device::cache_dir().join("temporary-scans")
}

impl Temporary {
    pub fn new(parent: &Path) -> Result<Self> {
        fs::create_dir_all(parent)?;
        let dir = parent.join(Session::new_stem());
        fs::create_dir(&dir)?;
        let lock = File::create_new(dir.join(".active"))?;
        lock.try_lock()?;
        Ok(Self { dir, _lock: lock })
    }
}

impl Drop for Temporary {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.dir);
    }
}

// A second running copy of the app can own a draft under the same cache root.
pub fn recover(parent: &Path) {
    let Ok(entries) = fs::read_dir(parent) else { return; };
    for e in entries.flatten() {
        if !e.file_type().is_ok_and(|t| t.is_dir()) || !e.file_name().to_string_lossy().bytes().all(|b| b.is_ascii_digit()) { continue; }
        let Ok(file) = File::options().write(true).open(e.path().join(".active")) else { continue; };
        if file.try_lock().is_ok() { let _ = fs::remove_dir_all(e.path()); }
    }
}

impl AppState {
    pub fn temporary_dir(&self) -> Option<PathBuf> {
        self.temporary.lock().unwrap().as_ref().map(|t| t.dir.clone())
    }

    pub fn print_dir(&self) -> PathBuf {
        self.temporary_dir().unwrap_or_else(device::cache_dir).join("print").join(Session::new_stem())
    }

    pub fn end_temporary(&self) {
        if let Some(tmp) = self.temporary.lock().unwrap().take() {
            self.picked.lock().unwrap().retain(|path| !path.starts_with(&tmp.dir));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recovers_abandoned_scans_and_leaves_live_ones_alone() {
        let root = std::env::temp_dir().join(format!("temporary-{}", Session::new_stem()));
        let active = Temporary::new(&root).unwrap();
        let abandoned = root.join("123");
        fs::create_dir(&abandoned).unwrap();
        File::create(abandoned.join(".active")).unwrap();
        let saved = root.join("saved.pdf");
        fs::write(&saved, b"export").unwrap();
        recover(&root);
        assert!(active.dir.exists());
        assert!(!abandoned.exists());
        let path = active.dir.clone();
        drop(active);
        assert!(!path.exists());
        assert!(saved.exists());
        fs::remove_dir_all(root).unwrap();
    }
}
