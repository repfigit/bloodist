use serde::{Deserialize, Serialize};

pub const APP_VERSION: &str = "0.5.0";
pub const REPO_URL: &str = "https://github.com/repfigit/bloodist";
pub const STAR_PROMPT_PERIOD_SECS: i64 = 14 * 24 * 60 * 60;

fn default_theme() -> String {
    "system".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppConfig {
    pub server_url: String,
    #[serde(default)]
    pub api_key: String,
    #[serde(default = "default_theme")]
    pub theme: String,
    #[serde(default)]
    pub star_prompt_first_seen: i64,
    #[serde(default)]
    pub star_prompt_last_shown: i64,
    #[serde(default)]
    pub star_prompt_never: bool,
}

impl Default for AppConfig {
    fn default() -> Self {
        Self {
            server_url: std::env::var("TODO_SERVER_URL")
                .unwrap_or_else(|_| "http://127.0.0.1:8095".to_string()),
            api_key: std::env::var("TODO_API_KEY").unwrap_or_default(),
            theme: default_theme(),
            star_prompt_first_seen: 0,
            star_prompt_last_shown: 0,
            star_prompt_never: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ProjectItem {
    pub id: i64,
    pub name: String,
    #[serde(default = "default_color")]
    pub color: String,
    #[serde(default)]
    pub is_inbox: bool,
    #[serde(default)]
    pub is_favorite: bool,
    #[serde(default)]
    pub sort_order: i64,
    #[serde(default)]
    pub open_count: i64,
}

fn default_color() -> String {
    "charcoal".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct LabelItem {
    pub id: i64,
    pub name: String,
    #[serde(default = "default_color")]
    pub color: String,
    #[serde(default)]
    pub is_favorite: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct TaskItem {
    pub id: i64,
    pub project_id: i64,
    #[serde(default)]
    pub section_id: i64,
    #[serde(default)]
    pub parent_id: i64,
    pub content: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_prio")]
    pub priority: i64,
    #[serde(default = "default_pcode")]
    pub priority_code: String,
    #[serde(default)]
    pub due_date: String,
    #[serde(default)]
    pub due_time: String,
    #[serde(default)]
    pub duration_mins: i64,
    #[serde(default)]
    pub due_string: String,
    #[serde(default)]
    pub is_recurring: bool,
    #[serde(default)]
    pub deadline: String,
    #[serde(default)]
    pub completed: bool,
    #[serde(default)]
    pub completed_at: i64,
    #[serde(default)]
    pub sort_order: i64,
    #[serde(default)]
    pub labels: Vec<String>,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
}

fn default_prio() -> i64 {
    1
}
fn default_pcode() -> String {
    "P4".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CommentItem {
    pub id: i64,
    pub task_id: i64,
    pub content: String,
    #[serde(default)]
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct SectionItem {
    pub id: i64,
    pub project_id: i64,
    pub name: String,
    #[serde(default)]
    pub sort_order: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct FilterItem {
    pub id: i64,
    pub name: String,
    pub query: String,
    #[serde(default = "default_color")]
    pub color: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct SyncSnapshot {
    #[serde(default)]
    pub today: String,
    #[serde(default)]
    pub sync_rev: i64,
    #[serde(default)]
    pub projects: Vec<ProjectItem>,
    #[serde(default)]
    pub sections: Vec<SectionItem>,
    #[serde(default)]
    pub labels: Vec<LabelItem>,
    #[serde(default)]
    pub filters: Vec<FilterItem>,
    #[serde(default)]
    pub tasks: Vec<TaskItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HealthResponse {
    pub ok: bool,
    #[serde(default)]
    pub app: String,
    #[serde(default)]
    pub db: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppVersionResponse {
    #[serde(default)]
    pub windows_version: String,
    #[serde(default)]
    pub windows_url: String,
    #[serde(default)]
    pub windows_sha256: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PendingOp {
    pub method: String,
    pub path: String,
    pub body_json: String,
    #[serde(default)]
    pub local_task_id: i64,
    #[serde(default)]
    pub origin: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct LocalCache {
    pub snapshot: SyncSnapshot,
    #[serde(default)]
    pub pending_ops: Vec<PendingOp>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NavTarget {
    Inbox,
    Today,
    Upcoming,
    AllOpen,
    Completed,
    Project(i64),
    Label(String),
}

pub fn priority_code(p: i64) -> &'static str {
    match p {
        4 => "P1",
        3 => "P2",
        2 => "P3",
        _ => "P4",
    }
}

pub const NAMED_COLORS: &[(&str, &str, [u8; 3])] = &[
    ("charcoal", "Gray", [128, 128, 128]),
    ("red", "Red", [219, 64, 53]),
    ("orange", "Orange", [255, 153, 51]),
    ("yellow", "Yellow", [250, 208, 0]),
    ("green", "Green", [41, 148, 56]),
    ("teal", "Teal", [21, 143, 173]),
    ("blue", "Blue", [64, 115, 255]),
    ("grape", "Purple", [136, 77, 255]),
    ("magenta", "Pink", [224, 81, 148]),
];

pub fn color_rgb(name: &str) -> [u8; 3] {
    for (k, _, rgb) in NAMED_COLORS {
        if *k == name {
            return *rgb;
        }
    }
    match name {
        "berry_red" => [184, 37, 95],
        "sky_blue" => [20, 170, 245],
        "light_blue" => [150, 195, 235],
        "violet" => [175, 56, 235],
        "salmon" => [255, 141, 133],
        _ => [128, 128, 128],
    }
}
