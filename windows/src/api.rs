use crate::models::{AppConfig, AppVersionResponse, CommentItem, HealthResponse, SyncSnapshot};
use std::io::{BufRead, BufReader};
use std::time::Duration;

#[derive(Clone)]
pub struct ApiClient {
    agent: ureq::Agent,
    sse_agent: ureq::Agent,
}

impl ApiClient {
    pub fn new() -> Self {
        let agent = ureq::AgentBuilder::new()
            .timeout_connect(Duration::from_secs(8))
            .timeout_read(Duration::from_secs(15))
            .timeout_write(Duration::from_secs(15))
            .build();
        let sse_agent = ureq::AgentBuilder::new()
            .timeout_connect(Duration::from_secs(10))
            .timeout_read(Duration::from_secs(60))
            .build();
        Self { agent, sse_agent }
    }

    fn url(cfg: &AppConfig, path: &str) -> String {
        format!("{}{}", cfg.server_url.trim().trim_end_matches('/'), path)
    }

    fn apply_auth(req: ureq::Request, cfg: &AppConfig) -> ureq::Request {
        let k = cfg.api_key.trim();
        if k.is_empty() {
            req
        } else {
            req.set("Authorization", &format!("Bearer {}", k))
        }
    }

    pub fn request_raw(&self, cfg: &AppConfig, method: &str, path: &str, body_json: &str) -> Result<String, String> {
        let u = Self::url(cfg, path);
        let mut req = Self::apply_auth(self.agent.request(method, &u), cfg)
            .set("Cache-Control", "no-cache");
        let resp = if !body_json.is_empty() {
            req = req.set("Content-Type", "application/json");
            req.send_string(body_json)
        } else {
            req.call()
        };
        match resp {
            Ok(r) => r.into_string().map_err(|e| e.to_string()),
            Err(ureq::Error::Status(code, r)) => {
                let txt = r.into_string().unwrap_or_default();
                Err(format!("HTTP {}: {}", code, txt))
            }
            Err(e) => Err(e.to_string()),
        }
    }

    pub fn health(&self, cfg: &AppConfig) -> Result<HealthResponse, String> {
        let raw = self.request_raw(cfg, "GET", "/health", "")?;
        serde_json::from_str(&raw).map_err(|e| e.to_string())
    }

    pub fn app_version(&self, cfg: &AppConfig) -> Result<AppVersionResponse, String> {
        let raw = self.request_raw(cfg, "GET", "/api/app-version", "")?;
        serde_json::from_str(&raw).map_err(|e| e.to_string())
    }

    pub fn fetch_sync(&self, cfg: &AppConfig) -> Result<SyncSnapshot, String> {
        let raw = self.request_raw(cfg, "GET", "/api/sync", "")?;
        serde_json::from_str(&raw).map_err(|e| e.to_string())
    }

    pub fn fetch_comments(&self, cfg: &AppConfig, task_id: i64) -> Result<Vec<CommentItem>, String> {
        let raw = self.request_raw(cfg, "GET", &format!("/api/tasks/{}/comments", task_id), "")?;
        serde_json::from_str(&raw).map_err(|e| e.to_string())
    }

    pub fn download_bytes(&self, cfg: &AppConfig, path: &str) -> Result<Vec<u8>, String> {
        let u = Self::url(cfg, path);
        let req = Self::apply_auth(self.agent.get(&u), cfg);
        match req.call() {
            Ok(r) => {
                let mut out = Vec::new();
                r.into_reader()
                    .read_to_end(&mut out)
                    .map_err(|e| e.to_string())?;
                Ok(out)
            }
            Err(e) => Err(e.to_string()),
        }
    }

    pub fn stream_sse_once<FStatus, FSync>(
        &self,
        cfg: &AppConfig,
        mut on_status: FStatus,
        mut on_sync: FSync,
    ) where
        FStatus: FnMut(bool),
        FSync: FnMut(),
    {
        let k = cfg.api_key.trim();
        let path = if k.is_empty() {
            "/api/events".to_string()
        } else {
            format!("/api/events?token={}", k)
        };
        let u = Self::url(cfg, &path);
        let req = Self::apply_auth(self.sse_agent.get(&u), cfg);
        match req.call() {
            Ok(resp) => {
                on_status(true);
                let mut reader = BufReader::new(resp.into_reader());
                let mut cur_event = String::new();
                let mut line = String::new();
                loop {
                    line.clear();
                    match reader.read_line(&mut line) {
                        Ok(0) => break,
                        Ok(_) => {
                            let trimmed = line.trim();
                            if let Some(ev) = trimmed.strip_prefix("event:") {
                                cur_event = ev.trim().to_string();
                            } else if trimmed.starts_with("data:") {
                                if cur_event == "sync" {
                                    on_sync();
                                }
                            } else if trimmed.is_empty() {
                                cur_event.clear();
                            }
                        }
                        Err(_) => break,
                    }
                }
                on_status(false);
            }
            Err(_) => {
                on_status(false);
            }
        }
    }
}
