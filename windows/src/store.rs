use crate::models::{AppConfig, LocalCache};
use directories::ProjectDirs;
use std::fs;
use std::path::PathBuf;

pub struct DiskStore {
    config_path: PathBuf,
    cache_path: PathBuf,
}

impl DiskStore {
    pub fn new() -> Self {
        let base = if let Some(appdata) = std::env::var_os("APPDATA") {
            PathBuf::from(appdata).join("TodoApp")
        } else if let Some(pd) = ProjectDirs::from("com", "todoapp", "TodoApp") {
            pd.data_local_dir().to_path_buf()
        } else {
            PathBuf::from(".")
        };
        let _ = fs::create_dir_all(&base);
        Self {
            config_path: base.join("config.json"),
            cache_path: base.join("offline_cache.json"),
        }
    }

    pub fn load_config(&self) -> AppConfig {
        fs::read_to_string(&self.config_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default()
    }

    pub fn save_config(&self, cfg: &AppConfig) {
        if let Ok(raw) = serde_json::to_string_pretty(cfg) {
            let _ = fs::write(&self.config_path, raw);
        }
    }

    pub fn load_cache(&self) -> LocalCache {
        fs::read_to_string(&self.cache_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default()
    }

    pub fn save_cache(&self, cache: &LocalCache) {
        if let Ok(raw) = serde_json::to_string(cache) {
            let tmp = self.cache_path.with_extension("tmp");
            if fs::write(&tmp, raw).is_ok() {
                let _ = fs::rename(&tmp, &self.cache_path);
            }
        }
    }
}
