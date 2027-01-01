#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod api;
mod models;
mod store;

use api::ApiClient;
use chrono::{Datelike, Days, Local, NaiveDate};
use eframe::egui::{self, Color32, CornerRadius, RichText, Stroke, Vec2};
use models::*;
use serde_json::json;
use std::collections::{BTreeMap, HashSet};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};
use store::DiskStore;

const ACCENT: Color32 = Color32::from_rgb(0xDE, 0x4C, 0x4A);
const OK_GREEN: Color32 = Color32::from_rgb(0x22, 0xC5, 0x5E);
const OVERDUE_RED: Color32 = Color32::from_rgb(0xF8, 0x71, 0x71);
const LABEL_TINT: Color32 = Color32::from_rgb(0xC4, 0xB5, 0xFD);

fn prio_color(p: i64) -> Color32 {
    match p {
        4 => Color32::from_rgb(0xEF, 0x44, 0x44),
        3 => Color32::from_rgb(0xF5, 0x9E, 0x0B),
        2 => Color32::from_rgb(0x3B, 0x82, 0xF6),
        _ => Color32::from_rgb(0x64, 0x74, 0x8B),
    }
}

fn today_local_iso() -> String {
    Local::now().date_naive().format("%Y-%m-%d").to_string()
}

fn add_days_iso(base_iso: &str, offset: i64) -> String {
    let base = NaiveDate::parse_from_str(base_iso, "%Y-%m-%d")
        .unwrap_or_else(|_| Local::now().date_naive());
    let next = if offset >= 0 {
        base.checked_add_days(Days::new(offset as u64)).unwrap_or(base)
    } else {
        base.checked_sub_days(Days::new((-offset) as u64)).unwrap_or(base)
    };
    next.format("%Y-%m-%d").to_string()
}

struct SharedState {
    config: AppConfig,
    cache: LocalCache,
    identity_gen: u64,
    sse_live: bool,
    syncing: bool,
    resync_needed: bool,
    offline_msg: Option<String>,
    available_update: Option<(String, String)>,
    comments: Vec<CommentItem>,
}

struct TaskEditor {
    task_id: Option<i64>, // None = New Task
    content: String,
    description: String,
    project_id: i64,
    priority: i64,
    due_date: String,
    due_time: String,
    duration_mins: String,
    deadline: String,
    recurrence_preset: String,
    recurrence: String,
    labels_text: String,
    inline_new_proj: String,
    new_subtask: String,
    new_comment: String,
    cal_target: Option<CalTarget>,
    cal_year: i32,
    cal_month: u32,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum CalTarget {
    Due,
    Deadline,
}

struct TodoWindowsApp {
    shared: Arc<Mutex<SharedState>>,
    disk: Arc<DiskStore>,
    api: ApiClient,
    egui_ctx: egui::Context,
    nav: NavTarget,
    search: String,
    qa_text: String,
    qa_prio: i64,
    toast: Option<(String, Instant)>,
    scroll_top_next: bool,

    // Modals
    editor: Option<TaskEditor>,
    show_settings: bool,
    settings_url: String,
    settings_key: String,
    settings_feedback: String,

    show_manage_projects: bool,
    new_proj_name: String,
    new_proj_color: String,
    edit_proj_id: Option<i64>,
    edit_proj_name: String,
    edit_proj_color: String,

    show_manage_labels: bool,
    new_lbl_name: String,
    new_lbl_color: String,
    edit_lbl_id: Option<i64>,
    edit_lbl_name: String,
    edit_lbl_color: String,
}

fn apply_egui_theme(ctx: &egui::Context, mode: &str) {
    let pref = match mode.trim().to_ascii_lowercase().as_str() {
        "light" => egui::ThemePreference::Light,
        "dark" => egui::ThemePreference::Dark,
        _ => egui::ThemePreference::System,
    };
    ctx.set_theme(pref);
}

impl TodoWindowsApp {
    fn new(cc: &eframe::CreationContext<'_>) -> Self {
        let disk = Arc::new(DiskStore::new());
        let mut config = disk.load_config();
        apply_egui_theme(&cc.egui_ctx, &config.theme);
        let now_secs = chrono::Utc::now().timestamp();
        if config.star_prompt_first_seen == 0 {
            config.star_prompt_first_seen = now_secs;
            disk.save_config(&config);
        }
        let mut cache = disk.load_cache();
        if cache.snapshot.today.is_empty() {
            cache.snapshot.today = today_local_iso();
        }
        if cache.snapshot.projects.is_empty() {
            cache.snapshot.projects.push(ProjectItem {
                id: 1,
                name: "Inbox".to_string(),
                color: "blue".to_string(),
                is_inbox: true,
                is_favorite: false,
                sort_order: 0,
                open_count: 0,
            });
        }

        let settings_url = config.server_url.clone();
        let settings_key = config.api_key.clone();

        let shared = Arc::new(Mutex::new(SharedState {
            config,
            cache,
            identity_gen: 0,
            sse_live: false,
            syncing: false,
            resync_needed: false,
            offline_msg: None,
            available_update: None,
            comments: Vec::new(),
        }));

        let api = ApiClient::new();
        let app = Self {
            shared: shared.clone(),
            disk: disk.clone(),
            api: api.clone(),
            egui_ctx: cc.egui_ctx.clone(),
            nav: NavTarget::Today,
            search: String::new(),
            qa_text: String::new(),
            qa_prio: 1,
            toast: None,
            scroll_top_next: false,
            editor: None,
            show_settings: false,
            settings_url,
            settings_key,
            settings_feedback: String::new(),
            show_manage_projects: false,
            new_proj_name: String::new(),
            new_proj_color: "blue".to_string(),
            edit_proj_id: None,
            edit_proj_name: String::new(),
            edit_proj_color: "blue".to_string(),
            show_manage_labels: false,
            new_lbl_name: String::new(),
            new_lbl_color: "blue".to_string(),
            edit_lbl_id: None,
            edit_lbl_name: String::new(),
            edit_lbl_color: "charcoal".to_string(),
        };

        app.trigger_sync();
        app.check_update_bg();
        app.spawn_sse_thread();
        app
    }

    fn spawn_sse_thread(&self) {
        let shared = self.shared.clone();
        let disk = self.disk.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        thread::spawn(move || loop {
            let cfg = shared.lock().unwrap().config.clone();
            api.stream_sse_once(
                &cfg,
                |live| {
                    shared.lock().unwrap().sse_live = live;
                    ctx.request_repaint();
                },
                || {
                    run_sync_bg(shared.clone(), disk.clone(), api.clone(), ctx.clone());
                },
            );
            thread::sleep(Duration::from_secs(3));
        });
    }

    fn trigger_sync(&self) {
        run_sync_bg(
            self.shared.clone(),
            self.disk.clone(),
            self.api.clone(),
            self.egui_ctx.clone(),
        );
    }

    fn check_update_bg(&self) {
        let shared = self.shared.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        thread::spawn(move || {
            let cfg = shared.lock().unwrap().config.clone();
            if let Ok(info) = api.app_version(&cfg) {
                let ver = info.windows_version.trim().to_string();
                let url = if info.windows_url.is_empty() {
                    "/download/windows/Todo.exe".to_string()
                } else {
                    info.windows_url
                };
                if !ver.is_empty() && ver != APP_VERSION {
                    shared.lock().unwrap().available_update = Some((ver, url));
                    ctx.request_repaint();
                }
            }
        });
    }

    fn self_update_windows(&mut self) {
        let upd = self.shared.lock().unwrap().available_update.clone();
        let Some((ver, url_path)) = upd else { return };
        let cfg = self.shared.lock().unwrap().config.clone();
        let api = self.api.clone();
        let shared = self.shared.clone();
        let ctx = self.egui_ctx.clone();
        self.set_toast(format!("Downloading v{}...", ver));
        thread::spawn(move || {
            let expected_sha = api
                .app_version(&cfg)
                .map(|v| v.windows_sha256.trim().to_ascii_lowercase())
                .unwrap_or_default();
            if expected_sha.len() != 64 || !expected_sha.bytes().all(|b| b.is_ascii_hexdigit()) {
                if let Ok(mut st) = shared.lock() {
                    st.offline_msg = Some("Update aborted: missing windows_sha256 digest".to_string());
                }
                ctx.request_repaint();
                return;
            }
            if let Ok(bytes) = api.download_bytes(&cfg, &url_path) {
                let actual_sha = sha256_hex(&bytes);
                if actual_sha != expected_sha {
                    if let Ok(mut st) = shared.lock() {
                        st.offline_msg = Some("Update aborted: SHA-256 digest mismatch".to_string());
                    }
                    ctx.request_repaint();
                    return;
                }
                if let Ok(cur_exe) = std::env::current_exe() {
                    let new_exe = cur_exe.with_extension("exe.new");
                    if std::fs::write(&new_exe, &bytes).is_ok() {
                        #[cfg(target_os = "windows")]
                        {
                            // Launch helper cmd to replace running exe once we exit and restart
                            let script = format!(
                                "timeout /t 1 /nobreak >nul & move /y \"{}\" \"{}\" & start \"\" \"{}\"",
                                new_exe.display(),
                                cur_exe.display(),
                                cur_exe.display()
                            );
                            let _ = std::process::Command::new("cmd")
                                .args(["/C", &script])
                                .spawn();
                            std::process::exit(0);
                        }
                    }
                }
            }
            ctx.request_repaint();
        });
    }

    fn set_toast(&mut self, msg: String) {
        self.toast = Some((msg, Instant::now()));
    }

    fn inbox_id(snap: &SyncSnapshot) -> i64 {
        snap.projects
            .iter()
            .find(|p| p.is_inbox)
            .or_else(|| snap.projects.first())
            .map(|p| p.id)
            .unwrap_or(1)
    }

    fn today_str(snap: &SyncSnapshot) -> String {
        if snap.today.is_empty() {
            today_local_iso()
        } else {
            snap.today.clone()
        }
    }

    fn project_name(snap: &SyncSnapshot, pid: i64) -> String {
        snap.projects
            .iter()
            .find(|p| p.id == pid)
            .map(|p| p.name.clone())
            .unwrap_or_else(|| "Inbox".to_string())
    }

    fn open_new_task_modal(&mut self) {
        let (today, inbox_id) = {
            let st = self.shared.lock().unwrap();
            (Self::today_str(&st.cache.snapshot), Self::inbox_id(&st.cache.snapshot))
        };
        let (proj_id, due, labels) = match &self.nav {
            NavTarget::Project(pid) => (*pid, String::new(), String::new()),
            NavTarget::Today => (inbox_id, today.clone(), String::new()),
            NavTarget::Label(l) => (inbox_id, String::new(), l.clone()),
            _ => (inbox_id, String::new(), String::new()),
        };
        let d = NaiveDate::parse_from_str(&today, "%Y-%m-%d")
            .unwrap_or_else(|_| Local::now().date_naive());
        self.editor = Some(TaskEditor {
            task_id: None,
            content: String::new(),
            description: String::new(),
            project_id: proj_id,
            priority: 1,
            due_date: due,
            due_time: String::new(),
            duration_mins: String::new(),
            deadline: String::new(),
            recurrence_preset: String::new(),
            recurrence: String::new(),
            labels_text: labels,
            inline_new_proj: String::new(),
            new_subtask: String::new(),
            new_comment: String::new(),
            cal_target: None,
            cal_year: d.year(),
            cal_month: d.month(),
        });
    }

    fn open_edit_task_modal(&mut self, task: &TaskItem) {
        let r = if task.is_recurring {
            task.due_string.clone()
        } else {
            String::new()
        };
        let known = [
            "",
            "every day",
            "every weekday",
            "every week",
            "every 2 weeks",
            "every month",
            "every year",
        ];
        let preset = if known.contains(&r.as_str()) {
            r.clone()
        } else {
            "__custom".to_string()
        };
        let d = NaiveDate::parse_from_str(&task.due_date, "%Y-%m-%d")
            .unwrap_or_else(|_| Local::now().date_naive());
        self.shared.lock().unwrap().comments.clear();
        self.fetch_comments_bg(task.id);
        self.editor = Some(TaskEditor {
            task_id: Some(task.id),
            content: task.content.clone(),
            description: task.description.clone(),
            project_id: task.project_id,
            priority: task.priority,
            due_date: task.due_date.clone(),
            due_time: task.due_time.clone(),
            duration_mins: if task.duration_mins > 0 { task.duration_mins.to_string() } else { String::new() },
            deadline: task.deadline.clone(),
            recurrence_preset: preset,
            recurrence: r,
            labels_text: task.labels.join(", "),
            inline_new_proj: String::new(),
            new_subtask: String::new(),
            new_comment: String::new(),
            cal_target: None,
            cal_year: d.year(),
            cal_month: d.month(),
        });
    }

    fn fetch_comments_bg(&self, task_id: i64) {
        if task_id <= 0 {
            return;
        }
        let shared = self.shared.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        thread::spawn(move || {
            let cfg = shared.lock().unwrap().config.clone();
            if let Ok(list) = api.fetch_comments(&cfg, task_id) {
                shared.lock().unwrap().comments = list;
                ctx.request_repaint();
            }
        });
    }

    fn create_task(&mut self, payload: serde_json::Value) {
        let now_ms = Local::now().timestamp_millis();
        let temp_id = -now_ms;
        let content = payload["content"].as_str().unwrap_or("").to_string();
        let prio = payload["priority"].as_i64().unwrap_or(1);
        let due_date = payload["due_date"].as_str().unwrap_or("").to_string();
        let labels: Vec<String> = payload["labels"]
            .as_array()
            .map(|a| a.iter().filter_map(|v| v.as_str().map(String::from)).collect())
            .unwrap_or_default();

        let (proj_id, pname) = {
            let mut st = self.shared.lock().unwrap();
            let pid = payload["project_id"]
                .as_i64()
                .unwrap_or_else(|| Self::inbox_id(&st.cache.snapshot));
            let optimistic = TaskItem {
                id: temp_id,
                project_id: pid,
                section_id: 0,
                parent_id: payload["parent_id"].as_i64().unwrap_or(0),
                content: content.clone(),
                description: payload["description"].as_str().unwrap_or("").to_string(),
                priority: prio,
                priority_code: priority_code(prio).to_string(),
                due_date: due_date.clone(),
                due_time: payload["due_time"].as_str().unwrap_or("").to_string(),
                duration_mins: payload["duration_mins"].as_i64().unwrap_or(0),
                due_string: payload["due_string"].as_str().unwrap_or("").to_string(),
                is_recurring: payload["is_recurring"].as_bool().unwrap_or(false),
                deadline: payload["deadline"].as_str().unwrap_or("").to_string(),
                completed: false,
                completed_at: 0,
                sort_order: -now_ms,
                labels,
                created_at: now_ms,
                updated_at: now_ms,
            };
            st.cache.snapshot.tasks.insert(0, optimistic);
            self.disk.save_cache(&st.cache);
            let pn = Self::project_name(&st.cache.snapshot, pid);
            (pid, pn)
        };
        let _ = proj_id;
        self.scroll_top_next = true;
        let due_note = if due_date.is_empty() {
            String::new()
        } else {
            format!(" ({})", due_date)
        };
        self.set_toast(format!("Added \"{}\" -> #{}{}", content, pname, due_note));

        let body = payload.to_string();
        let shared = self.shared.clone();
        let disk = self.disk.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        thread::spawn(move || {
            let cfg = shared.lock().unwrap().config.clone();
            match api.request_raw(&cfg, "POST", "/api/tasks", &body) {
                Ok(_) => run_sync_bg(shared, disk, api, ctx),
                Err(_) => {
                    let mut st = shared.lock().unwrap();
                    st.cache.pending_ops.push(PendingOp {
                        method: "POST".to_string(),
                        path: "/api/tasks".to_string(),
                        body_json: body,
                        local_task_id: temp_id,
                        origin: cfg.server_url.trim().trim_end_matches('/').to_string(),
                    });
                    disk.save_cache(&st.cache);
                    ctx.request_repaint();
                }
            }
        });
    }

    fn update_task(&mut self, task_id: i64, patch: serde_json::Value) {
        {
            let mut st = self.shared.lock().unwrap();
            if let Some(t) = st.cache.snapshot.tasks.iter_mut().find(|t| t.id == task_id) {
                if let Some(v) = patch["content"].as_str() {
                    t.content = v.to_string();
                }
                if let Some(v) = patch["description"].as_str() {
                    t.description = v.to_string();
                }
                if let Some(v) = patch["project_id"].as_i64() {
                    t.project_id = v;
                }
                if let Some(v) = patch["priority"].as_i64() {
                    t.priority = v;
                    t.priority_code = priority_code(v).to_string();
                }
                if let Some(v) = patch["due_date"].as_str() {
                    t.due_date = v.to_string();
                }
                if let Some(v) = patch["deadline"].as_str() {
                    t.deadline = v.to_string();
                }
                if let Some(v) = patch["due_string"].as_str() {
                    t.due_string = v.to_string();
                }
                if let Some(v) = patch["is_recurring"].as_bool() {
                    t.is_recurring = v;
                }
                if let Some(arr) = patch["labels"].as_array() {
                    t.labels = arr
                        .iter()
                        .filter_map(|x| x.as_str().map(String::from))
                        .collect();
                }
            }
            self.disk.save_cache(&st.cache);
        }

        if task_id < 0 {
            return;
        }
        let body = patch.to_string();
        let path = format!("/api/tasks/{}", task_id);
        let shared = self.shared.clone();
        let disk = self.disk.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        thread::spawn(move || {
            let cfg = shared.lock().unwrap().config.clone();
            match api.request_raw(&cfg, "PATCH", &path, &body) {
                Ok(_) => run_sync_bg(shared, disk, api, ctx),
                Err(_) => {
                    let mut st = shared.lock().unwrap();
                    st.cache.pending_ops.push(PendingOp {
                        method: "PATCH".to_string(),
                        path,
                        body_json: body,
                        local_task_id: 0,
                        origin: cfg.server_url.trim().trim_end_matches('/').to_string(),
                    });
                    disk.save_cache(&st.cache);
                    ctx.request_repaint();
                }
            }
        });
    }

    fn toggle_complete(&mut self, task: &TaskItem) {
        let tid = task.id;
        let action = if task.completed { "reopen" } else { "complete" };
        {
            let mut st = self.shared.lock().unwrap();
            if tid < 0 {
                // Preserve offline-created task and patch its queued POST /api/tasks payload with completed state
                let next_completed = !task.completed;
                if let Some(t) = st.cache.snapshot.tasks.iter_mut().find(|t| t.id == tid) {
                    if !t.is_recurring {
                        t.completed = next_completed;
                    }
                }
                if let Some(op) = st
                    .cache
                    .pending_ops
                    .iter_mut()
                    .find(|op| op.local_task_id == tid && op.method == "POST" && op.path == "/api/tasks")
                {
                    if let Ok(mut v) = serde_json::from_str::<serde_json::Value>(&op.body_json) {
                        v["completed"] = json!(next_completed);
                        op.body_json = v.to_string();
                    }
                }
                self.disk.save_cache(&st.cache);
                return;
            }
            if let Some(t) = st.cache.snapshot.tasks.iter_mut().find(|t| t.id == tid) {
                if !t.is_recurring {
                    t.completed = !t.completed;
                }
            }
            self.disk.save_cache(&st.cache);
        }
        let path = format!("/api/tasks/{}/{}", tid, action);
        let shared = self.shared.clone();
        let disk = self.disk.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        thread::spawn(move || {
            let cfg = shared.lock().unwrap().config.clone();
            match api.request_raw(&cfg, "POST", &path, "{}") {
                Ok(_) => run_sync_bg(shared, disk, api, ctx),
                Err(_) => {
                    let mut st = shared.lock().unwrap();
                    st.cache.pending_ops.push(PendingOp {
                        method: "POST".to_string(),
                        path,
                        body_json: "{}".to_string(),
                        local_task_id: 0,
                        origin: cfg.server_url.trim().trim_end_matches('/').to_string(),
                    });
                    disk.save_cache(&st.cache);
                    ctx.request_repaint();
                }
            }
        });
    }

    fn delete_task(&mut self, task_id: i64) {
        {
            let mut st = self.shared.lock().unwrap();
            st.cache.snapshot.tasks.retain(|t| t.id != task_id);
            if task_id < 0 {
                st.cache.pending_ops.retain(|op| op.local_task_id != task_id);
                self.disk.save_cache(&st.cache);
                return;
            }
            self.disk.save_cache(&st.cache);
        }
        let path = format!("/api/tasks/{}", task_id);
        let shared = self.shared.clone();
        let disk = self.disk.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        thread::spawn(move || {
            let cfg = shared.lock().unwrap().config.clone();
            match api.request_raw(&cfg, "DELETE", &path, "") {
                Ok(_) => run_sync_bg(shared, disk, api, ctx),
                Err(e) if e.contains("HTTP 401") || e.contains("HTTP 403") => {
                    if let Ok(mut st) = shared.lock() {
                        st.offline_msg = Some(format!("Delete denied ({})", e));
                    }
                    run_sync_bg(shared, disk, api, ctx);
                }
                Err(_) => {
                    let mut st = shared.lock().unwrap();
                    st.cache.pending_ops.push(PendingOp {
                        method: "DELETE".to_string(),
                        path,
                        body_json: String::new(),
                        local_task_id: 0,
                        origin: cfg.server_url.trim().trim_end_matches('/').to_string(),
                    });
                    disk.save_cache(&st.cache);
                    ctx.request_repaint();
                }
            }
        });
    }

    fn create_project_sync_or_offline(&mut self, name: String, color: String) -> i64 {
        let body = json!({ "name": name, "color": color }).to_string();
        let cfg = self.shared.lock().unwrap().config.clone();
        if let Ok(raw) = self.api.request_raw(&cfg, "POST", "/api/projects", &body) {
            if let Ok(p) = serde_json::from_str::<ProjectItem>(&raw) {
                let id = p.id;
                let mut st = self.shared.lock().unwrap();
                st.cache.snapshot.projects.push(p);
                self.disk.save_cache(&st.cache);
                drop(st);
                self.trigger_sync();
                return id;
            }
        }
        let temp_id = -Local::now().timestamp_millis();
        let mut st = self.shared.lock().unwrap();
        st.cache.snapshot.projects.push(ProjectItem {
            id: temp_id,
            name,
            color,
            is_inbox: false,
            is_favorite: false,
            sort_order: -temp_id,
            open_count: 0,
        });
        st.cache.pending_ops.push(PendingOp {
            method: "POST".to_string(),
            path: "/api/projects".to_string(),
            body_json: body,
            local_task_id: 0,
            origin: cfg.server_url.trim().trim_end_matches('/').to_string(),
        });
        self.disk.save_cache(&st.cache);
        temp_id
    }

    fn simple_mutation(&self, method: &str, path: String, body: String) {
        let shared = self.shared.clone();
        let disk = self.disk.clone();
        let api = self.api.clone();
        let ctx = self.egui_ctx.clone();
        let m = method.to_string();
        thread::spawn(move || {
            let cfg = shared.lock().unwrap().config.clone();
            match api.request_raw(&cfg, &m, &path, &body) {
                Ok(_) => run_sync_bg(shared, disk, api, ctx),
                Err(e) if e.contains("HTTP 401") || e.contains("HTTP 403") => {
                    if let Ok(mut st) = shared.lock() {
                        st.offline_msg = Some(format!("Action denied ({})", e));
                    }
                    run_sync_bg(shared, disk, api, ctx);
                }
                Err(_) => {
                    let mut st = shared.lock().unwrap();
                    st.cache.pending_ops.push(PendingOp {
                        method: m,
                        path,
                        body_json: body,
                        local_task_id: 0,
                        origin: cfg.server_url.trim().trim_end_matches('/').to_string(),
                    });
                    disk.save_cache(&st.cache);
                    ctx.request_repaint();
                }
            }
        });
    }

    fn render_task_row(
        &mut self,
        ui: &mut egui::Ui,
        task: &TaskItem,
        today: &str,
        proj_name: Option<String>,
        sub_done: usize,
        sub_total: usize,
    ) {
        let is_dark = ui.visuals().dark_mode;
        let frame = egui::Frame::NONE
            .fill(if is_dark { Color32::from_rgb(0x1B, 0x1F, 0x2B) } else { Color32::from_rgb(0xFF, 0xFF, 0xFF) })
            .stroke(Stroke::new(1.0_f32, if is_dark { Color32::from_rgb(0x2A, 0x31, 0x42) } else { Color32::from_rgb(0xD9, 0xE0, 0xEC) }))
            .corner_radius(CornerRadius::same(9))
            .inner_margin(egui::Margin::symmetric(11, 9));

        frame.show(ui, |ui| {
            ui.horizontal(|ui| {
                // Complete circle button
                let ring_col = if task.completed { OK_GREEN } else { prio_color(task.priority) };
                let chk_txt = if task.completed { "✓" } else { "○" };
                if ui
                    .add(
                        egui::Button::new(RichText::new(chk_txt).color(ring_col).size(16.0))
                            .frame(false),
                    )
                    .clicked()
                {
                    self.toggle_complete(task);
                }

                // Body (click to edit)
                ui.vertical(|ui| {
                    let mut title = RichText::new(&task.content).size(14.5);
                    if task.completed {
                        title = title.strikethrough().color(Color32::GRAY);
                    }
                    if ui.add(egui::Button::new(title).frame(false)).clicked() {
                        self.open_edit_task_modal(task);
                    }
                    if !task.description.is_empty() {
                        ui.label(RichText::new(&task.description).small().color(Color32::from_gray(155)));
                    }
                    ui.horizontal_wrapped(|ui| {
                        ui.spacing_mut().item_spacing.x = 8.0;
                        if !task.due_date.is_empty() {
                            let is_over = !task.completed && task.due_date.as_str() < today;
                            let is_tod = task.due_date.as_str() == today;
                            let col = if is_over {
                                OVERDUE_RED
                            } else if is_tod {
                                OK_GREEN
                            } else {
                                Color32::from_gray(165)
                            };
                            let prefix = if task.is_recurring { "↻ " } else { "" };
                            let label = if is_tod { "Today" } else { &task.due_date };
                            let tm = if task.due_time.is_empty() { String::new() } else { format!(" {}", task.due_time) };
                            let dur = if task.duration_mins > 0 { format!(" · {}m", task.duration_mins) } else { String::new() };
                            ui.label(RichText::new(format!("{}{}{}{}", prefix, label, tm, dur)).small().color(col));
                        }
                        if !task.deadline.is_empty() {
                            ui.label(
                                RichText::new(format!("Deadline {}", task.deadline))
                                    .small()
                                    .color(prio_color(3)),
                            );
                        }
                        if sub_total > 0 {
                            ui.label(
                                RichText::new(format!("Subtasks {}/{}", sub_done, sub_total))
                                    .small()
                                    .color(Color32::from_gray(160)),
                            );
                        }
                        for l in &task.labels {
                            ui.label(RichText::new(format!("@{}", l)).small().color(LABEL_TINT));
                        }
                        if let Some(pn) = &proj_name {
                            ui.label(RichText::new(format!("# {}", pn)).small().color(Color32::from_gray(150)));
                        }
                    });
                });

                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if ui
                        .add(egui::Button::new(RichText::new("✕").color(OVERDUE_RED)).small())
                        .on_hover_text("Delete task")
                        .clicked()
                    {
                        self.delete_task(task.id);
                    }
                    if !task.completed {
                        if ui.small_button("+1w").clicked() {
                            let d = add_days_iso(today, 7);
                            self.update_task(task.id, json!({ "due_date": d }));
                        }
                        if ui.small_button("+1d").clicked() {
                            let d = add_days_iso(today, 1);
                            self.update_task(task.id, json!({ "due_date": d }));
                        }
                        if ui.small_button("Today").clicked() {
                            self.update_task(task.id, json!({ "due_date": today }));
                        }
                    }
                });
            });
        });
    }
}

fn run_sync_bg(
    shared: Arc<Mutex<SharedState>>,
    disk: Arc<DiskStore>,
    api: ApiClient,
    ctx: egui::Context,
) {
    {
        let mut st = shared.lock().unwrap();
        if st.syncing {
            st.resync_needed = true;
            return;
        }
        st.syncing = true;
    }
    ctx.request_repaint();

    thread::spawn(move || loop {
        let (cfg, gen, pending) = {
            let mut st = shared.lock().unwrap();
            st.resync_needed = false;
            (st.config.clone(), st.identity_gen, st.cache.pending_ops.clone())
        };
        let cur_origin = cfg.server_url.trim().trim_end_matches('/').to_string();

        let mut flush_err: Option<String> = None;
        let mut completed_indices: Vec<usize> = Vec::new();
        let mut quarantine_indices: Vec<usize> = Vec::new();
        for (idx, op) in pending.iter().enumerate() {
            if op.origin != cur_origin || cur_origin.is_empty() {
                continue;
            }
            if shared.lock().unwrap().identity_gen != gen {
                break;
            }
            match api.request_raw(&cfg, &op.method, &op.path, &op.body_json) {
                Ok(_) => completed_indices.push(idx),
                Err(e) if e.contains("HTTP 404") => completed_indices.push(idx),
                Err(e) if op.method == "DELETE" && (e.contains("HTTP 401") || e.contains("HTTP 403")) => {
                    quarantine_indices.push(idx);
                }
                Err(e) => {
                    flush_err = Some(e);
                    break;
                }
            }
        }
        if !completed_indices.is_empty() || !quarantine_indices.is_empty() {
            let mut st = shared.lock().unwrap();
            if st.identity_gen == gen {
                for &idx in &quarantine_indices {
                    if idx < st.cache.pending_ops.len() {
                        st.cache.pending_ops[idx].origin = "quarantined:403".to_string();
                    }
                }
                for &idx in completed_indices.iter().rev() {
                    if idx < st.cache.pending_ops.len() {
                        st.cache.pending_ops.remove(idx);
                    }
                }
                disk.save_cache(&st.cache);
            }
        }

        if let Some(err) = flush_err {
            let mut st = shared.lock().unwrap();
            if st.identity_gen == gen {
                st.offline_msg = Some(format!("Offline ({})", err));
            }
            st.syncing = false;
            ctx.request_repaint();
            return;
        }

        match api.fetch_sync(&cfg) {
            Ok(snap) => {
                let mut st = shared.lock().unwrap();
                if st.identity_gen == gen {
                    st.cache.snapshot = snap;
                    st.offline_msg = None;
                    disk.save_cache(&st.cache);
                }
            }
            Err(err) => {
                let mut st = shared.lock().unwrap();
                st.offline_msg = Some(format!("Offline ({})", err));
                st.syncing = false;
                ctx.request_repaint();
                return;
            }
        }

        let again = {
            let mut st = shared.lock().unwrap();
            if st.resync_needed {
                true
            } else {
                st.syncing = false;
                false
            }
        };
        ctx.request_repaint();
        if !again {
            break;
        }
    });
}

fn draw_calendar_picker(ui: &mut egui::Ui, year: &mut i32, month: &mut u32, selected_iso: &mut String) -> bool {
    let mut picked = false;
    let month_names = [
        "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    ];
    ui.group(|ui| {
        ui.horizontal(|ui| {
            if ui.small_button("<").clicked() {
                if *month == 1 {
                    *month = 12;
                    *year -= 1;
                } else {
                    *month -= 1;
                }
            }
            ui.label(
                RichText::new(format!("{} {}", month_names[(*month as usize - 1) % 12], *year))
                    .strong(),
            );
            if ui.small_button(">").clicked() {
                if *month == 12 {
                    *month = 1;
                    *year += 1;
                } else {
                    *month += 1;
                }
            }
        });

        let first = NaiveDate::from_ymd_opt(*year, *month, 1).unwrap_or_else(|| Local::now().date_naive());
        let start_wd = first.weekday().num_days_from_sunday() as usize;
        let days_in_month = (1..=31)
            .rev()
            .find(|&d| NaiveDate::from_ymd_opt(*year, *month, d).is_some())
            .unwrap_or(30);

        egui::Grid::new("cal_grid").spacing(Vec2::new(4.0, 4.0)).show(ui, |ui| {
            for wd in ["Su", "Mo", "Tu", "We", "Th", "Fr", "Sa"] {
                ui.label(RichText::new(wd).small().color(Color32::GRAY));
            }
            ui.end_row();

            for _ in 0..start_wd {
                ui.label("");
            }
            let mut col = start_wd;
            for day in 1..=days_in_month {
                let iso = format!("{:04}-{:02}-{:02}", *year, *month, day);
                let is_sel = *selected_iso == iso;
                let btn = egui::Button::new(RichText::new(format!("{:2}", day)).small())
                    .fill(if is_sel { ACCENT } else { Color32::TRANSPARENT });
                if ui.add(btn).clicked() {
                    *selected_iso = iso;
                    picked = true;
                }
                col += 1;
                if col == 7 {
                    ui.end_row();
                    col = 0;
                }
            }
        });
    });
    picked
}

impl eframe::App for TodoWindowsApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        // Expire toast after 3.2s
        if let Some((_, ts)) = &self.toast {
            if ts.elapsed() > Duration::from_millis(3200) {
                self.toast = None;
            } else {
                ctx.request_repaint_after(Duration::from_millis(250));
            }
        }

        let (snap, sse_live, syncing, pending_n, offline_msg, avail_upd, comments) = {
            let st = self.shared.lock().unwrap();
            (
                st.cache.snapshot.clone(),
                st.sse_live,
                st.syncing,
                st.cache.pending_ops.len(),
                st.offline_msg.clone(),
                st.available_update.clone(),
                st.comments.clone(),
            )
        };
        let today = Self::today_str(&snap);
        let inbox_id = Self::inbox_id(&snap);
        let open_top: Vec<&TaskItem> = snap
            .tasks
            .iter()
            .filter(|t| !t.completed && t.parent_id == 0)
            .collect();
        let comp_top_n = snap
            .tasks
            .iter()
            .filter(|t| t.completed && t.parent_id == 0)
            .count();

        let inbox_n = open_top.iter().filter(|t| t.project_id == inbox_id).count();
        let overdue_n = open_top
            .iter()
            .filter(|t| !t.due_date.is_empty() && t.due_date.as_str() < today.as_str())
            .count();
        let today_n = open_top
            .iter()
            .filter(|t| !t.due_date.is_empty() && t.due_date.as_str() <= today.as_str())
            .count();
        let upcoming_n = open_top
            .iter()
            .filter(|t| !t.due_date.is_empty() && t.due_date.as_str() >= today.as_str())
            .count();

        // ---- Left Sidebar ----
        egui::SidePanel::left("sidebar")
            .default_width(240.0)
            .resizable(true)
            .show(ctx, |ui| {
                ui.add_space(6.0);
                ui.horizontal(|ui| {
                    ui.label(RichText::new("Bloodist").size(19.0).strong());
                    ui.label(
                        RichText::new("●")
                            .color(if sse_live { OK_GREEN } else { Color32::GRAY }),
                    )
                    .on_hover_text(if sse_live { "Live SSE connected" } else { "Offline / reconnecting" });
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui.button("⚙").on_hover_text("Settings").clicked() {
                            let cfg = self.shared.lock().unwrap().config.clone();
                            self.settings_url = cfg.server_url;
                            self.settings_key = cfg.api_key;
                            self.settings_feedback.clear();
                            self.show_settings = true;
                        }
                    });
                });

                ui.add_space(8.0);
                if ui
                    .add_sized(
                        [ui.available_width(), 32.0],
                        egui::Button::new(RichText::new("+ Add Task").strong().color(Color32::WHITE))
                            .fill(ACCENT)
                            .corner_radius(CornerRadius::same(7)),
                    )
                    .clicked()
                {
                    self.open_new_task_modal();
                }

                ui.add_space(8.0);
                egui::ScrollArea::vertical().show(ui, |ui| {
                    let nav_items: Vec<(&str, usize, NavTarget, bool)> = vec![
                        ("Inbox", inbox_n, NavTarget::Inbox, false),
                        ("Today", today_n, NavTarget::Today, overdue_n > 0),
                        ("Upcoming", upcoming_n, NavTarget::Upcoming, false),
                        ("All Open", open_top.len(), NavTarget::AllOpen, false),
                        ("Completed", comp_top_n, NavTarget::Completed, false),
                    ];
                    for (name, cnt, target, warn) in nav_items {
                        let sel = self.nav == target;
                        ui.horizontal(|ui| {
                            if ui.selectable_label(sel, name).clicked() {
                                self.nav = target;
                            }
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if cnt > 0 {
                                    ui.label(
                                        RichText::new(cnt.to_string())
                                            .small()
                                            .color(if warn { OVERDUE_RED } else { Color32::GRAY }),
                                    );
                                }
                            });
                        });
                    }

                    ui.add_space(12.0);
                    ui.horizontal(|ui| {
                        ui.label(RichText::new("PROJECTS").small().color(Color32::GRAY));
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui.small_button("⚙").on_hover_text("Manage projects").clicked() {
                                self.show_manage_projects = true;
                            }
                        });
                    });
                    for p in snap.projects.iter().filter(|p| !p.is_inbox) {
                        let cnt = open_top.iter().filter(|t| t.project_id == p.id).count();
                        let [r, g, b] = color_rgb(&p.color);
                        let sel = self.nav == NavTarget::Project(p.id);
                        ui.horizontal(|ui| {
                            ui.label(RichText::new("●").small().color(Color32::from_rgb(r, g, b)));
                            if ui.selectable_label(sel, &p.name).clicked() {
                                self.nav = NavTarget::Project(p.id);
                            }
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if cnt > 0 {
                                    ui.label(RichText::new(cnt.to_string()).small().color(Color32::GRAY));
                                }
                            });
                        });
                    }

                    ui.add_space(12.0);
                    ui.horizontal(|ui| {
                        ui.label(RichText::new("LABELS").small().color(Color32::GRAY));
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui.small_button("⚙").on_hover_text("Manage labels").clicked() {
                                self.show_manage_labels = true;
                            }
                        });
                    });
                    for l in &snap.labels {
                        let cnt = open_top
                            .iter()
                            .filter(|t| t.labels.iter().any(|x| x.eq_ignore_ascii_case(&l.name)))
                            .count();
                        let [r, g, b] = color_rgb(&l.color);
                        let sel = self.nav == NavTarget::Label(l.name.clone());
                        ui.horizontal(|ui| {
                            ui.label(RichText::new("●").small().color(Color32::from_rgb(r, g, b)));
                            if ui.selectable_label(sel, format!("@{}", l.name)).clicked() {
                                self.nav = NavTarget::Label(l.name.clone());
                            }
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if cnt > 0 {
                                    ui.label(RichText::new(cnt.to_string()).small().color(Color32::GRAY));
                                }
                            });
                        });
                    }
                });
            });

        // ---- Main Panel ----
        egui::CentralPanel::default().show(ctx, |ui| {
            // Update banner
            if let Some((ver, _)) = &avail_upd {
                egui::Frame::NONE
                    .fill(Color32::from_rgba_unmultiplied(34, 197, 94, 38))
                    .inner_margin(egui::Margin::symmetric(12, 6))
                    .show(ui, |ui| {
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(format!(
                                    "Update v{} available (current v{})",
                                    ver, APP_VERSION
                                ))
                                .color(OK_GREEN),
                            );
                            if ui.button("Update & Restart").clicked() {
                                self.self_update_windows();
                            }
                        });
                    });
            }

            // Periodic Star-on-GitHub banner (every 14 days after first run, with Don't ask again)
            let show_star = {
                let st = self.shared.lock().unwrap();
                let c = &st.config;
                if c.star_prompt_never || c.star_prompt_first_seen <= 0 {
                    false
                } else {
                    let ref_ts = if c.star_prompt_last_shown > 0 {
                        c.star_prompt_last_shown
                    } else {
                        c.star_prompt_first_seen
                    };
                    (chrono::Utc::now().timestamp() - ref_ts) >= STAR_PROMPT_PERIOD_SECS
                }
            };
            if show_star {
                egui::Frame::NONE
                    .fill(Color32::from_rgba_unmultiplied(245, 158, 11, 28))
                    .inner_margin(egui::Margin::symmetric(12, 6))
                    .show(ui, |ui| {
                        ui.horizontal_wrapped(|ui| {
                            ui.label(
                                RichText::new("★ Enjoying Bloodist? Star it on GitHub to support the project.")
                                    .color(Color32::from_rgb(0xFC, 0xD3, 0x4D))
                                    .small(),
                            );
                            if ui.small_button("★ Star on GitHub").clicked() {
                                ctx.open_url(egui::OpenUrl::new_tab(REPO_URL));
                                let mut st = self.shared.lock().unwrap();
                                st.config.star_prompt_never = true;
                                self.disk.save_config(&st.config);
                            }
                            if ui.small_button("Later").clicked() {
                                let mut st = self.shared.lock().unwrap();
                                st.config.star_prompt_last_shown = chrono::Utc::now().timestamp();
                                self.disk.save_config(&st.config);
                            }
                            if ui.small_button("Don't ask again").clicked() {
                                let mut st = self.shared.lock().unwrap();
                                st.config.star_prompt_never = true;
                                self.disk.save_config(&st.config);
                            }
                        });
                    });
            }

            // Offline / pending banner
            if offline_msg.is_some() || pending_n > 0 {
                egui::Frame::NONE
                    .fill(Color32::from_rgba_unmultiplied(248, 113, 113, 35))
                    .inner_margin(egui::Margin::symmetric(12, 6))
                    .show(ui, |ui| {
                        ui.horizontal(|ui| {
                            let mut parts = Vec::new();
                            if let Some(m) = &offline_msg {
                                parts.push(m.clone());
                            }
                            if pending_n > 0 {
                                parts.push(format!("{} pending offline change(s)", pending_n));
                            }
                            ui.label(RichText::new(parts.join(" · ")).color(OVERDUE_RED).small());
                            if ui.small_button("Retry Sync").clicked() {
                                self.trigger_sync();
                            }
                        });
                    });
            }

            // Header bar
            ui.add_space(4.0);
            ui.horizontal(|ui| {
                let heading = match &self.nav {
                    NavTarget::Inbox => "Inbox".to_string(),
                    NavTarget::Today => "Today".to_string(),
                    NavTarget::Upcoming => "Upcoming".to_string(),
                    NavTarget::AllOpen => "All Open".to_string(),
                    NavTarget::Completed => "Completed".to_string(),
                    NavTarget::Project(pid) => Self::project_name(&snap, *pid),
                    NavTarget::Label(l) => format!("@{}", l),
                };
                ui.heading(heading);
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if ui
                        .button(if syncing { "Syncing…" } else { "↻ Sync" })
                        .clicked()
                    {
                        self.trigger_sync();
                    }
                    if ui.button("↶ Undo").clicked() {
                        let api = self.api.clone();
                        let cfg = self.shared.lock().unwrap().config.clone();
                        let shared = self.shared.clone();
                        let disk = self.disk.clone();
                        let ctx = self.egui_ctx.clone();
                        thread::spawn(move || {
                            match api.request_raw(&cfg, "POST", "/api/undo", "{}") {
                                Ok(_) => {
                                    if let Ok(snap) = api.fetch_sync(&cfg) {
                                        let mut s = shared.lock().unwrap();
                                        s.cache.snapshot = snap;
                                        disk.save_cache(&s.cache);
                                        s.offline_msg = None;
                                    }
                                }
                                Err(e) => {
                                    if let Ok(mut s) = shared.lock() {
                                        s.offline_msg = Some(format!("Undo: {}", e));
                                    }
                                }
                            }
                            ctx.request_repaint();
                        });
                    }
                    ui.add(
                        egui::TextEdit::singleline(&mut self.search)
                            .hint_text("Search tasks…")
                            .desired_width(200.0),
                    );
                });
            });

            // Quick-add bar
            ui.add_space(6.0);
            ui.horizontal(|ui| {
                let resp = ui.add(
                    egui::TextEdit::singleline(&mut self.qa_text)
                        .hint_text("Quick add: e.g. Pay rent tomorrow p1 #Finances @bills every month")
                        .desired_width((ui.available_width() - 140.0).max(160.0)),
                );
                egui::ComboBox::from_id_salt("qa_prio")
                    .selected_text(priority_code(self.qa_prio))
                    .width(52.0)
                    .show_ui(ui, |ui| {
                        ui.selectable_value(&mut self.qa_prio, 1, "P4");
                        ui.selectable_value(&mut self.qa_prio, 2, "P3");
                        ui.selectable_value(&mut self.qa_prio, 3, "P2");
                        ui.selectable_value(&mut self.qa_prio, 4, "P1");
                    });
                let submit = (resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)))
                    || ui
                        .add(
                            egui::Button::new(RichText::new("Add").color(Color32::WHITE))
                                .fill(ACCENT),
                        )
                        .clicked();
                if submit && !self.qa_text.trim().is_empty() {
                    let content = self.qa_text.trim().to_string();
                    self.qa_text.clear();
                    let mut payload = json!({ "content": content, "quick_add": true });
                    if self.qa_prio != 1 {
                        payload["priority"] = json!(self.qa_prio);
                    }
                    match &self.nav {
                        NavTarget::Project(pid) => payload["project_id"] = json!(pid),
                        NavTarget::Today => payload["due_date"] = json!(today),
                        NavTarget::Label(l) => payload["labels"] = json!([l]),
                        _ => {}
                    }
                    self.qa_prio = 1;
                    self.create_task(payload);
                }
            });

            if let Some((msg, _)) = &self.toast {
                ui.add_space(4.0);
                egui::Frame::NONE
                    .fill(Color32::from_rgba_unmultiplied(34, 197, 94, 34))
                    .corner_radius(CornerRadius::same(6))
                    .inner_margin(egui::Margin::symmetric(10, 5))
                    .show(ui, |ui| {
                        ui.label(RichText::new(msg).color(OK_GREEN).small());
                    });
            }

            ui.separator();

            // Filter tasks
            let q = self.search.trim().to_lowercase();
            let visible: Vec<TaskItem> = snap
                .tasks
                .iter()
                .filter(|t| {
                    if t.parent_id != 0 {
                        return false;
                    }
                    if !q.is_empty() {
                        let hay = format!("{} {} {}", t.content, t.description, t.labels.join(" "))
                            .to_lowercase();
                        if !hay.contains(&q) {
                            return false;
                        }
                    }
                    match &self.nav {
                        NavTarget::Completed => t.completed,
                        NavTarget::Inbox => !t.completed && t.project_id == inbox_id,
                        NavTarget::Today => {
                            !t.completed && !t.due_date.is_empty() && t.due_date.as_str() <= today.as_str()
                        }
                        NavTarget::Upcoming => {
                            !t.completed && !t.due_date.is_empty() && t.due_date.as_str() >= today.as_str()
                        }
                        NavTarget::AllOpen => !t.completed,
                        NavTarget::Project(pid) => !t.completed && t.project_id == *pid,
                        NavTarget::Label(l) => {
                            !t.completed && t.labels.iter().any(|x| x.eq_ignore_ascii_case(l))
                        }
                    }
                })
                .cloned()
                .collect();

            let mut scroll = egui::ScrollArea::vertical().auto_shrink([false, false]);
            if self.scroll_top_next {
                scroll = scroll.vertical_scroll_offset(0.0);
                self.scroll_top_next = false;
            }

            scroll.show(ui, |ui| {
                if visible.is_empty() {
                    ui.add_space(40.0);
                    ui.centered_and_justified(|ui| {
                        ui.label(RichText::new("All clear here. Click + Add Task to get started.").color(Color32::GRAY));
                    });
                    return;
                }

                let sub_counts = |tid: i64| -> (usize, usize) {
                    let subs: Vec<&TaskItem> = snap.tasks.iter().filter(|x| x.parent_id == tid).collect();
                    let done = subs.iter().filter(|x| x.completed).count();
                    (done, subs.len())
                };

                if self.nav == NavTarget::Today {
                    let due_today: Vec<&TaskItem> = visible
                        .iter()
                        .filter(|t| t.due_date.as_str() == today.as_str())
                        .collect();
                    let mut overdue: Vec<&TaskItem> = visible
                        .iter()
                        .filter(|t| t.due_date.as_str() < today.as_str())
                        .collect();
                    overdue.sort_by(|a, b| a.due_date.cmp(&b.due_date));

                    if !due_today.is_empty() {
                        ui.label(
                            RichText::new(format!("Today · {} ({})", today, due_today.len()))
                                .strong()
                                .color(OK_GREEN),
                        );
                        ui.add_space(4.0);
                        for t in due_today {
                            let (sd, st) = sub_counts(t.id);
                            let pn = Some(Self::project_name(&snap, t.project_id));
                            self.render_task_row(ui, t, &today, pn, sd, st);
                            ui.add_space(5.0);
                        }
                    }

                    if !overdue.is_empty() {
                        ui.add_space(8.0);
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(format!("Overdue ({})", overdue.len()))
                                    .strong()
                                    .color(OVERDUE_RED),
                            );
                            if ui.small_button("Reschedule all to Today").clicked() {
                                for t in &overdue {
                                    self.update_task(t.id, json!({ "due_date": today }));
                                }
                            }
                        });
                        ui.add_space(4.0);
                        for t in overdue {
                            let (sd, st) = sub_counts(t.id);
                            let pn = Some(Self::project_name(&snap, t.project_id));
                            self.render_task_row(ui, t, &today, pn, sd, st);
                            ui.add_space(5.0);
                        }
                    }
                } else if self.nav == NavTarget::Upcoming {
                    let mut grouped: BTreeMap<String, Vec<&TaskItem>> = BTreeMap::new();
                    for t in &visible {
                        grouped.entry(t.due_date.clone()).or_default().push(t);
                    }
                    for (dt, list) in grouped {
                        let lbl = if dt == today {
                            format!("Today · {} ({})", dt, list.len())
                        } else {
                            format!("{} ({})", dt, list.len())
                        };
                        ui.add_space(6.0);
                        ui.label(RichText::new(lbl).strong().color(Color32::from_gray(180)));
                        ui.add_space(3.0);
                        for t in list {
                            let (sd, st) = sub_counts(t.id);
                            let pn = Some(Self::project_name(&snap, t.project_id));
                            self.render_task_row(ui, t, &today, pn, sd, st);
                            ui.add_space(5.0);
                        }
                    }
                } else {
                    for t in &visible {
                        let (sd, st) = sub_counts(t.id);
                        let pn = if matches!(self.nav, NavTarget::Project(_)) {
                            None
                        } else {
                            Some(Self::project_name(&snap, t.project_id))
                        };
                        self.render_task_row(ui, t, &today, pn, sd, st);
                        ui.add_space(5.0);
                    }
                }
            });
        });

        // ---- New / Edit Task Modal ----
        let mut close_editor = false;
        let mut submit_new: Option<serde_json::Value> = None;
        let mut submit_edit: Option<(i64, serde_json::Value)> = None;
        let mut delete_from_editor: Option<i64> = None;
        let mut create_inline_proj: Option<String> = None;
        let mut add_subtask: Option<(i64, i64, String)> = None;
        let mut toggle_subtask: Option<TaskItem> = None;
        let mut add_comment: Option<(i64, String)> = None;

        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            if self.editor.is_some() {
                self.editor = None;
            } else if self.show_manage_projects {
                self.show_manage_projects = false;
            } else if self.show_manage_labels {
                self.show_manage_labels = false;
            } else if self.show_settings {
                self.show_settings = false;
            }
        }

        if let Some(ed) = self.editor.as_mut() {
            let is_new = ed.task_id.is_none();
            let mut open = true;
            egui::Window::new(if is_new { "New Task" } else { "Edit Task" })
                .open(&mut open)
                .default_width(500.0)
                .resizable(true)
                .show(ctx, |ui| {
                    egui::ScrollArea::vertical().max_height(560.0).show(ui, |ui| {
                        ui.label("Task");
                        ui.add(
                            egui::TextEdit::singleline(&mut ed.content)
                                .hint_text("e.g. Pay rent tomorrow p1 #Finances @bills")
                                .desired_width(f32::INFINITY),
                        );
                        ui.add_space(6.0);
                        ui.label("Description");
                        ui.add(
                            egui::TextEdit::multiline(&mut ed.description)
                                .desired_rows(2)
                                .desired_width(f32::INFINITY),
                        );

                        ui.add_space(8.0);
                        ui.label("Project");
                        ui.horizontal(|ui| {
                            let cur_pname = Self::project_name(&snap, ed.project_id);
                            egui::ComboBox::from_id_salt("ed_proj")
                                .selected_text(cur_pname)
                                .show_ui(ui, |ui| {
                                    for p in &snap.projects {
                                        ui.selectable_value(&mut ed.project_id, p.id, &p.name);
                                    }
                                });
                            ui.add(
                                egui::TextEdit::singleline(&mut ed.inline_new_proj)
                                    .hint_text("New project…")
                                    .desired_width(130.0),
                            );
                            if ui.button("+ New").clicked() && !ed.inline_new_proj.trim().is_empty() {
                                create_inline_proj = Some(ed.inline_new_proj.trim().to_string());
                                ed.inline_new_proj.clear();
                            }
                        });

                        ui.add_space(8.0);
                        ui.horizontal(|ui| {
                            ui.label("Priority:");
                            for (val, lbl) in [(4, "P1"), (3, "P2"), (2, "P3"), (1, "P4")] {
                                ui.selectable_value(&mut ed.priority, val, RichText::new(lbl).color(prio_color(val)));
                            }
                        });

                        ui.add_space(8.0);
                        ui.label("Due Date");
                        ui.horizontal(|ui| {
                            ui.add(egui::TextEdit::singleline(&mut ed.due_date).hint_text("YYYY-MM-DD").desired_width(110.0));
                            ui.add(egui::TextEdit::singleline(&mut ed.due_time).hint_text("HH:MM").desired_width(64.0));
                            ui.add(egui::TextEdit::singleline(&mut ed.duration_mins).hint_text("Mins").desired_width(52.0));
                            if ui.button("📅").on_hover_text("Calendar picker").clicked() {
                                ed.cal_target = if ed.cal_target == Some(CalTarget::Due) {
                                    None
                                } else {
                                    Some(CalTarget::Due)
                                };
                            }
                            if ui.small_button("Today").clicked() {
                                ed.due_date = today.clone();
                            }
                            if ui.small_button("+1d").clicked() {
                                ed.due_date = add_days_iso(&today, 1);
                            }
                            if ui.small_button("+1w").clicked() {
                                ed.due_date = add_days_iso(&today, 7);
                            }
                            if ui.small_button("✕").clicked() {
                                ed.due_date.clear();
                            }
                        });
                        if ed.cal_target == Some(CalTarget::Due) {
                            if draw_calendar_picker(ui, &mut ed.cal_year, &mut ed.cal_month, &mut ed.due_date) {
                                ed.cal_target = None;
                            }
                        }

                        ui.add_space(6.0);
                        ui.label("Deadline");
                        ui.horizontal(|ui| {
                            ui.add(egui::TextEdit::singleline(&mut ed.deadline).hint_text("YYYY-MM-DD").desired_width(120.0));
                            if ui.button("📅").on_hover_text("Calendar picker").clicked() {
                                ed.cal_target = if ed.cal_target == Some(CalTarget::Deadline) {
                                    None
                                } else {
                                    Some(CalTarget::Deadline)
                                };
                            }
                            if ui.small_button("✕").clicked() {
                                ed.deadline.clear();
                            }
                        });
                        if ed.cal_target == Some(CalTarget::Deadline) {
                            if draw_calendar_picker(ui, &mut ed.cal_year, &mut ed.cal_month, &mut ed.deadline) {
                                ed.cal_target = None;
                            }
                        }

                        ui.add_space(8.0);
                        ui.label("Recurrence");
                        ui.horizontal(|ui| {
                            let presets = [
                                ("", "None"),
                                ("every day", "Every day"),
                                ("every weekday", "Weekdays"),
                                ("every week", "Every week"),
                                ("every 2 weeks", "Every 2 wks"),
                                ("every month", "Every month"),
                                ("every year", "Every year"),
                                ("__custom", "Custom…"),
                            ];
                            let cur_lbl = presets
                                .iter()
                                .find(|(k, _)| *k == ed.recurrence_preset.as_str())
                                .map(|(_, l)| *l)
                                .unwrap_or("Custom…");
                            egui::ComboBox::from_id_salt("ed_recur")
                                .selected_text(cur_lbl)
                                .show_ui(ui, |ui| {
                                    for (k, l) in presets {
                                        if ui.selectable_value(&mut ed.recurrence_preset, k.to_string(), l).clicked()
                                            && k != "__custom"
                                        {
                                            ed.recurrence = k.to_string();
                                        }
                                    }
                                });
                            ui.add(
                                egui::TextEdit::singleline(&mut ed.recurrence)
                                    .hint_text("e.g. every 1st Mar")
                                    .desired_width(180.0),
                            );
                        });

                        ui.add_space(8.0);
                        ui.label("Labels (comma separated)");
                        ui.add(
                            egui::TextEdit::singleline(&mut ed.labels_text)
                                .hint_text("work, errands")
                                .desired_width(f32::INFINITY),
                        );
                        if !snap.labels.is_empty() {
                            let cur_set: HashSet<String> = ed
                                .labels_text
                                .split(',')
                                .map(|s| s.trim().to_string())
                                .filter(|s| !s.is_empty())
                                .collect();
                            ui.horizontal_wrapped(|ui| {
                                for l in &snap.labels {
                                    let active = cur_set.contains(&l.name);
                                    if ui.selectable_label(active, format!("@{}", l.name)).clicked() {
                                        let mut next = cur_set.clone();
                                        if active {
                                            next.remove(&l.name);
                                        } else {
                                            next.insert(l.name.clone());
                                        }
                                        let mut sorted: Vec<String> = next.into_iter().collect();
                                        sorted.sort();
                                        ed.labels_text = sorted.join(", ");
                                    }
                                }
                            });
                        }

                        if let Some(tid) = ed.task_id {
                            ui.add_space(10.0);
                            ui.separator();
                            ui.label(RichText::new("Subtasks").strong());
                            for sub in snap.tasks.iter().filter(|x| x.parent_id == tid) {
                                ui.horizontal(|ui| {
                                    if ui.small_button(if sub.completed { "✓" } else { "○" }).clicked() {
                                        toggle_subtask = Some(sub.clone());
                                    }
                                    ui.label(&sub.content);
                                });
                            }
                            ui.horizontal(|ui| {
                                ui.add(egui::TextEdit::singleline(&mut ed.new_subtask).hint_text("Add subtask…"));
                                if ui.button("Add").clicked() && !ed.new_subtask.trim().is_empty() {
                                    add_subtask = Some((tid, ed.project_id, ed.new_subtask.trim().to_string()));
                                    ed.new_subtask.clear();
                                }
                            });

                            ui.add_space(8.0);
                            ui.label(RichText::new("Comments").strong());
                            for c in &comments {
                                ui.label(RichText::new(format!("• {}", c.content)).small());
                            }
                            ui.horizontal(|ui| {
                                ui.add(egui::TextEdit::singleline(&mut ed.new_comment).hint_text("Add comment…"));
                                if ui.button("Post").clicked() && !ed.new_comment.trim().is_empty() {
                                    add_comment = Some((tid, ed.new_comment.trim().to_string()));
                                    ed.new_comment.clear();
                                }
                            });
                        }

                        ui.add_space(12.0);
                        ui.separator();
                        ui.horizontal(|ui| {
                            if let Some(tid) = ed.task_id {
                                if ui
                                    .button(RichText::new("Delete Task").color(OVERDUE_RED))
                                    .clicked()
                                {
                                    delete_from_editor = Some(tid);
                                    close_editor = true;
                                }
                            }
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if ui
                                    .add(
                                        egui::Button::new(
                                            RichText::new(if is_new { "Create" } else { "Save" })
                                                .color(Color32::WHITE),
                                        )
                                        .fill(ACCENT),
                                    )
                                    .clicked()
                                    && !ed.content.trim().is_empty()
                                {
                                    let rec = ed.recurrence.trim().to_string();
                                    let lbls: Vec<String> = ed
                                        .labels_text
                                        .split(',')
                                        .map(|s| s.trim().to_string())
                                        .filter(|s| !s.is_empty())
                                        .collect();
                                    if let Some(tid) = ed.task_id {
                                        submit_edit = Some((
                                            tid,
                                            json!({
                                                "content": ed.content.trim(),
                                                "description": ed.description.trim(),
                                                "project_id": ed.project_id,
                                                "priority": ed.priority,
                                                "due_date": ed.due_date.trim(),
                                                "due_time": ed.due_time.trim(),
                                                "duration_mins": ed.duration_mins.trim().parse::<i64>().unwrap_or(0),
                                                "deadline": ed.deadline.trim(),
                                                "due_string": rec,
                                                "is_recurring": !rec.is_empty(),
                                                "labels": lbls,
                                            }),
                                        ));
                                    } else {
                                        let mut p = json!({
                                            "content": ed.content.trim(),
                                            "description": ed.description.trim(),
                                            "project_id": ed.project_id,
                                            "deadline": ed.deadline.trim(),
                                            "labels": lbls,
                                            "quick_add": true,
                                        });
                                        if ed.priority != 1 {
                                            p["priority"] = json!(ed.priority);
                                        }
                                        if !ed.due_date.trim().is_empty() {
                                            p["due_date"] = json!(ed.due_date.trim());
                                        }
                                        if !ed.due_time.trim().is_empty() {
                                            p["due_time"] = json!(ed.due_time.trim());
                                        }
                                        if let Ok(dm) = ed.duration_mins.trim().parse::<i64>() {
                                            if dm > 0 {
                                                p["duration_mins"] = json!(dm);
                                            }
                                        }
                                        if !rec.is_empty() {
                                            p["due_string"] = json!(rec);
                                            p["is_recurring"] = json!(true);
                                        }
                                        submit_new = Some(p);
                                    }
                                    close_editor = true;
                                }
                                if ui.button("Cancel").clicked() {
                                    close_editor = true;
                                }
                            });
                        });
                    });
                });
            if !open {
                close_editor = true;
            }
        }

        if let Some(name) = create_inline_proj {
            let new_id = self.create_project_sync_or_offline(name, "blue".to_string());
            if let Some(ed) = self.editor.as_mut() {
                ed.project_id = new_id;
            }
        }
        if let Some(p) = submit_new {
            self.create_task(p);
        }
        if let Some((tid, patch)) = submit_edit {
            self.update_task(tid, patch);
        }
        if let Some(tid) = delete_from_editor {
            self.delete_task(tid);
        }
        if let Some(sub) = toggle_subtask {
            self.toggle_complete(&sub);
        }
        if let Some((pid, proj_id, text)) = add_subtask {
            self.create_task(json!({
                "content": text,
                "project_id": proj_id,
                "parent_id": pid,
                "quick_add": false,
            }));
        }
        if let Some((tid, text)) = add_comment {
            self.simple_mutation(
                "POST",
                format!("/api/tasks/{}/comments", tid),
                json!({ "content": text }).to_string(),
            );
            self.fetch_comments_bg(tid);
        }
        if close_editor {
            self.editor = None;
        }

        // ---- Manage Projects Modal ----
        if self.show_manage_projects {
            let mut open = true;
            egui::Window::new("Manage Projects")
                .open(&mut open)
                .default_width(440.0)
                .show(ctx, |ui| {
                    ui.label(
                        RichText::new("Deleting a project moves its tasks into Inbox (tasks are never deleted).")
                            .small()
                            .color(Color32::GRAY),
                    );
                    ui.horizontal(|ui| {
                        ui.add(egui::TextEdit::singleline(&mut self.new_proj_name).hint_text("New project…"));
                        egui::ComboBox::from_id_salt("new_p_col")
                            .selected_text(&self.new_proj_color)
                            .width(80.0)
                            .show_ui(ui, |ui| {
                                for (k, l, _) in NAMED_COLORS {
                                    ui.selectable_value(&mut self.new_proj_color, k.to_string(), *l);
                                }
                            });
                        if ui.button("Add").clicked() && !self.new_proj_name.trim().is_empty() {
                            let n = self.new_proj_name.trim().to_string();
                            let c = self.new_proj_color.clone();
                            self.new_proj_name.clear();
                            self.create_project_sync_or_offline(n, c);
                        }
                    });
                    ui.separator();
                    for p in snap.projects.iter().filter(|p| !p.is_inbox) {
                        if self.edit_proj_id == Some(p.id) {
                            ui.horizontal(|ui| {
                                ui.text_edit_singleline(&mut self.edit_proj_name);
                                egui::ComboBox::from_id_salt(("epc", p.id))
                                    .selected_text(&self.edit_proj_color)
                                    .width(75.0)
                                    .show_ui(ui, |ui| {
                                        for (k, l, _) in NAMED_COLORS {
                                            ui.selectable_value(&mut self.edit_proj_color, k.to_string(), *l);
                                        }
                                    });
                                if ui.small_button("Save").clicked() && !self.edit_proj_name.trim().is_empty() {
                                    self.simple_mutation(
                                        "PATCH",
                                        format!("/api/projects/{}", p.id),
                                        json!({ "name": self.edit_proj_name.trim(), "color": self.edit_proj_color }).to_string(),
                                    );
                                    self.edit_proj_id = None;
                                }
                                if ui.small_button("Cancel").clicked() {
                                    self.edit_proj_id = None;
                                }
                            });
                        } else {
                            ui.horizontal(|ui| {
                                let [r, g, b] = color_rgb(&p.color);
                                ui.label(RichText::new("●").color(Color32::from_rgb(r, g, b)));
                                ui.label(&p.name);
                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                    if ui.small_button(RichText::new("Delete").color(OVERDUE_RED)).clicked() {
                                        if self.nav == NavTarget::Project(p.id) {
                                            self.nav = NavTarget::Inbox;
                                        }
                                        self.simple_mutation("DELETE", format!("/api/projects/{}", p.id), String::new());
                                    }
                                    if ui.small_button("Edit").clicked() {
                                        self.edit_proj_id = Some(p.id);
                                        self.edit_proj_name = p.name.clone();
                                        self.edit_proj_color = p.color.clone();
                                    }
                                });
                            });
                        }
                    }
                });
            if !open {
                self.show_manage_projects = false;
            }
        }

        // ---- Manage Labels Modal ----
        if self.show_manage_labels {
            let mut open = true;
            egui::Window::new("Manage Labels")
                .open(&mut open)
                .default_width(440.0)
                .show(ctx, |ui| {
                    ui.horizontal(|ui| {
                        ui.add(egui::TextEdit::singleline(&mut self.new_lbl_name).hint_text("New label…"));
                        egui::ComboBox::from_id_salt("new_l_col")
                            .selected_text(&self.new_lbl_color)
                            .width(80.0)
                            .show_ui(ui, |ui| {
                                for (k, l, _) in NAMED_COLORS {
                                    ui.selectable_value(&mut self.new_lbl_color, k.to_string(), *l);
                                }
                            });
                        if ui.button("Add").clicked() && !self.new_lbl_name.trim().is_empty() {
                            let n = self.new_lbl_name.trim().to_string();
                            let c = self.new_lbl_color.clone();
                            self.new_lbl_name.clear();
                            self.simple_mutation(
                                "POST",
                                "/api/labels".to_string(),
                                json!({ "name": n, "color": c }).to_string(),
                            );
                        }
                    });
                    ui.separator();
                    for l in &snap.labels {
                        if self.edit_lbl_id == Some(l.id) {
                            ui.horizontal(|ui| {
                                ui.text_edit_singleline(&mut self.edit_lbl_name);
                                egui::ComboBox::from_id_salt(("elc", l.id))
                                    .selected_text(&self.edit_lbl_color)
                                    .width(75.0)
                                    .show_ui(ui, |ui| {
                                        for (k, lbl, _) in NAMED_COLORS {
                                            ui.selectable_value(&mut self.edit_lbl_color, k.to_string(), *lbl);
                                        }
                                    });
                                if ui.small_button("Save").clicked() && !self.edit_lbl_name.trim().is_empty() {
                                    self.simple_mutation(
                                        "PATCH",
                                        format!("/api/labels/{}", l.id),
                                        json!({ "name": self.edit_lbl_name.trim(), "color": self.edit_lbl_color }).to_string(),
                                    );
                                    self.edit_lbl_id = None;
                                }
                                if ui.small_button("Cancel").clicked() {
                                    self.edit_lbl_id = None;
                                }
                            });
                        } else {
                            ui.horizontal(|ui| {
                                let [r, g, b] = color_rgb(&l.color);
                                ui.label(RichText::new("●").color(Color32::from_rgb(r, g, b)));
                                ui.label(format!("@{}", l.name));
                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                    if ui.small_button(RichText::new("Delete").color(OVERDUE_RED)).clicked() {
                                        if self.nav == NavTarget::Label(l.name.clone()) {
                                            self.nav = NavTarget::Inbox;
                                        }
                                        self.simple_mutation("DELETE", format!("/api/labels/{}", l.id), String::new());
                                    }
                                    if ui.small_button("Edit").clicked() {
                                        self.edit_lbl_id = Some(l.id);
                                        self.edit_lbl_name = l.name.clone();
                                        self.edit_lbl_color = l.color.clone();
                                    }
                                });
                            });
                        }
                    }
                });
            if !open {
                self.show_manage_labels = false;
            }
        }

        // ---- Settings Modal ----
        if self.show_settings {
            let mut open = true;
            egui::Window::new(format!("Settings · v{}", APP_VERSION))
                .open(&mut open)
                .default_width(420.0)
                .show(ctx, |ui| {
                    ui.label("Server URL");
                    ui.add(
                        egui::TextEdit::singleline(&mut self.settings_url)
                            .hint_text("https://todo.example.com")
                            .desired_width(f32::INFINITY),
                    );
                    ui.add_space(6.0);
                    ui.label("API Key (optional)");
                    ui.add(
                        egui::TextEdit::singleline(&mut self.settings_key)
                            .password(true)
                            .desired_width(f32::INFINITY),
                    );
                    ui.add_space(6.0);
                    ui.horizontal(|ui| {
                        ui.label("Theme:");
                        let cur_theme = self.shared.lock().unwrap().config.theme.clone();
                        for (val, lbl) in [("system", "System"), ("light", "Light"), ("dark", "Dark")] {
                            if ui.selectable_label(cur_theme == val, lbl).clicked() {
                                let mut st = self.shared.lock().unwrap();
                                st.config.theme = val.to_string();
                                self.disk.save_config(&st.config);
                                apply_egui_theme(ctx, val);
                            }
                        }
                    });
                    if ui.button("Copy Calendar .ics Feed URL").clicked() {
                        let cfg = self.shared.lock().unwrap().config.clone();
                        match self.api.request_raw(&cfg, "GET", "/api/calendar/token", "") {
                            Ok(raw) => {
                                if let Ok(v) = serde_json::from_str::<serde_json::Value>(&raw) {
                                    if let Some(u) = v["url"].as_str() {
                                        let full = format!("{}{}", cfg.server_url.trim().trim_end_matches('/'), u);
                                        ctx.copy_text(full.clone());
                                        self.settings_feedback = format!("Copied: {}", full);
                                    }
                                }
                            }
                            Err(e) => self.settings_feedback = format!("Calendar feed error: {}", e),
                        }
                    }
                    ui.add_space(8.0);
                    ui.horizontal(|ui| {
                        if ui.button("Save & Test").clicked() {
                            let prev = self.shared.lock().unwrap().config.clone();
                            let new_url = self.settings_url.trim().trim_end_matches('/').to_string();
                            let new_key = self.settings_key.trim().to_string();
                            let server_changed = new_url != prev.server_url;
                            let cfg = AppConfig {
                                server_url: new_url,
                                api_key: new_key,
                                ..prev
                            };
                            self.disk.save_config(&cfg);
                            {
            let mut st = self.shared.lock().unwrap();
            st.config = cfg.clone();
            if server_changed {
                st.identity_gen = st.identity_gen.wrapping_add(1);
                // Keep other servers' pending_ops quarantined by origin; only clear active display snapshot
                st.cache.snapshot.tasks.clear();
                st.cache.snapshot.projects.clear();
                st.cache.snapshot.labels.clear();
                self.disk.save_cache(&st.cache);
            }
                            }
                            match self.api.health(&cfg) {
                                Ok(h) => {
                                    self.settings_feedback = format!("Connected ({} · {})", h.app, h.db);
                                    self.trigger_sync();
                                }
                                Err(e) => {
                                    self.settings_feedback = format!("Saved, unreachable: {}", e);
                                }
                            }
                        }
                        if ui.button("Check Update").clicked() {
                            self.check_update_bg();
                            self.settings_feedback = "Checked server for updates.".to_string();
                        }
                    });
                    if !self.settings_feedback.is_empty() {
                        ui.add_space(4.0);
                        ui.label(RichText::new(&self.settings_feedback).small().color(Color32::from_gray(170)));
                    }
                });
            if !open {
                self.show_settings = false;
            }
        }
    }
}

fn sha256_hex(data: &[u8]) -> String {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ];
    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ];
    let mut msg = data.to_vec();
    let bit_len = (data.len() as u64) * 8;
    msg.push(0x80);
    while (msg.len() % 64) != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());
    for chunk in msg.chunks_exact(64) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([chunk[i * 4], chunk[i * 4 + 1], chunk[i * 4 + 2], chunk[i * 4 + 3]]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16].wrapping_add(s0).wrapping_add(w[i - 7]).wrapping_add(s1);
        }
        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let t1 = hh.wrapping_add(s1).wrapping_add(ch).wrapping_add(K[i]).wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let t2 = s0.wrapping_add(maj);
            hh = g; g = f; f = e; e = d.wrapping_add(t1);
            d = c; c = b; b = a; a = t1.wrapping_add(t2);
        }
        for (dst, v) in h.iter_mut().zip([a, b, c, d, e, f, g, hh]) {
            *dst = dst.wrapping_add(v);
        }
    }
    h.iter().map(|v| format!("{:08x}", v)).collect()
}

fn main() -> eframe::Result<()> {
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_inner_size([1060.0, 720.0])
            .with_min_inner_size([720.0, 500.0])
            .with_title("Bloodist"),
        ..Default::default()
    };
    eframe::run_native(
        "Bloodist",
        options,
        Box::new(|cc| Ok(Box::new(TodoWindowsApp::new(cc)))),
    )
}
