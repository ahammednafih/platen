use crate::AppState;
use platen_core::{device, session::Session};
use std::path::PathBuf;

pub use platen_core::temporary::{Temporary, recover, root};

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
