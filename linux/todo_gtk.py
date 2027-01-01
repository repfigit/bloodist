#!/usr/bin/python3
"""Native Linux GTK4 + Libadwaita desktop app for Todo (Todoist replacement).
Connects to the self-hosted Blood Todo server with offline-first SQLite cache,
FIFO mutation outbox, automatic reconnect sync, and live SSE updates.
"""

import hashlib
import json
import os
import sqlite3
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, timedelta

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gdk, Gio, GLib, Gtk  # noqa: E402


APP_ID = "com.todoapp.linux"
APP_VERSION = "0.5.0"
REPO_URL = "https://github.com/repfigit/bloodist"
STAR_PROMPT_PERIOD_SECS = 14 * 24 * 60 * 60
CONFIG_DIR = os.path.expanduser("~/.config/todo-app")
DATA_DIR = os.path.expanduser("~/.local/share/todo-app")
CONFIG_PATH = os.path.join(CONFIG_DIR, "config.json")
OFFLINE_DB = os.path.join(DATA_DIR, "offline.db")

COLOR_MAP = {
    "berry_red": "#b8255f",
    "red": "#db4035",
    "orange": "#ff9933",
    "yellow": "#fad000",
    "olive_green": "#afb83b",
    "lime_green": "#7ecc49",
    "green": "#299438",
    "mint_green": "#6accbc",
    "teal": "#158fad",
    "sky_blue": "#14aaf5",
    "light_blue": "#96c3eb",
    "blue": "#4073ff",
    "grape": "#884dff",
    "violet": "#af38eb",
    "lavender": "#eb96eb",
    "magenta": "#e05194",
    "salmon": "#ff8d85",
    "charcoal": "#808080",
    "grey": "#9ca3af",
}

LABEL_COLORS = [
    ("charcoal", "Gray"),
    ("red", "Red"),
    ("orange", "Orange"),
    ("yellow", "Yellow"),
    ("green", "Green"),
    ("teal", "Teal"),
    ("blue", "Blue"),
    ("grape", "Purple"),
    ("magenta", "Pink"),
]


def load_config() -> dict:
    os.makedirs(CONFIG_DIR, exist_ok=True)
    default_url = os.environ.get("TODO_SERVER_URL") or "http://127.0.0.1:8095"
    default = {"server_url": default_url, "api_key": ""}
    if not os.path.exists(CONFIG_PATH):
        return default
    try:
        with open(CONFIG_PATH, "r", encoding="utf-8") as f:
            data = json.load(f)
        default.update(data)
    except Exception:
        pass
    return default


def save_config(cfg: dict) -> None:
    os.makedirs(CONFIG_DIR, exist_ok=True)
    with open(CONFIG_PATH, "w", encoding="utf-8") as f:
        json.dump(cfg, f, indent=2)


def add_days_iso(base_iso: str, days: int) -> str:
    try:
        d = date.fromisoformat(base_iso)
    except Exception:
        d = date.today()
    return (d + timedelta(days=days)).isoformat()


class OfflineDB:
    def __init__(self, path: str):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        self.path = path
        self.lock = threading.Lock()
        with self._conn() as con:
            con.executescript(
                """
                CREATE TABLE IF NOT EXISTS snapshot_kv (
                    k TEXT PRIMARY KEY,
                    v TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS pending_ops (
                    op_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    method TEXT NOT NULL,
                    path TEXT NOT NULL,
                    body_json TEXT NOT NULL,
                    local_task_id INTEGER NOT NULL DEFAULT 0,
                    origin TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL
                );
                """
            )
            cols = {r[1] for r in con.execute("PRAGMA table_info(pending_ops)").fetchall()}
            if "origin" not in cols:
                con.execute("ALTER TABLE pending_ops ADD COLUMN origin TEXT NOT NULL DEFAULT ''")

    def _conn(self) -> sqlite3.Connection:
        return sqlite3.connect(self.path, timeout=15)

    def load_snapshot(self) -> dict:
        with self.lock, self._conn() as con:
            row = con.execute("SELECT v FROM snapshot_kv WHERE k = 'snap'").fetchone()
            if row:
                try:
                    return json.loads(row[0])
                except Exception:
                    pass
        return {
            "today": date.today().isoformat(),
            "projects": [{"id": 1, "name": "Inbox", "color": "blue", "is_inbox": True, "open_count": 0}],
            "labels": [],
            "tasks": [],
        }

    def save_snapshot(self, snap: dict) -> None:
        with self.lock, self._conn() as con:
            con.execute(
                "INSERT OR REPLACE INTO snapshot_kv(k, v) VALUES('snap', ?)",
                (json.dumps(snap),),
            )

    def enqueue(self, method: str, path: str, body: dict | None, local_task_id: int = 0, origin: str = "") -> None:
        body_json = json.dumps(body) if body is not None else ""
        with self.lock, self._conn() as con:
            con.execute(
                "INSERT INTO pending_ops(method, path, body_json, local_task_id, origin, created_at) VALUES(?, ?, ?, ?, ?, ?)",
                (method, path, body_json, local_task_id, origin, int(time.time() * 1000)),
            )

    def pending_ops(self, origin: str | None = None) -> list:
        with self.lock, self._conn() as con:
            if origin is not None:
                return con.execute(
                    "SELECT op_id, method, path, body_json, local_task_id FROM pending_ops WHERE origin = ? AND origin != '' ORDER BY op_id ASC",
                    (origin,),
                ).fetchall()
            return con.execute(
                "SELECT op_id, method, path, body_json, local_task_id FROM pending_ops ORDER BY op_id ASC"
            ).fetchall()

    def pending_count(self) -> int:
        with self.lock, self._conn() as con:
            return con.execute("SELECT COUNT(*) FROM pending_ops").fetchone()[0]

    def remove_op(self, op_id: int) -> None:
        with self.lock, self._conn() as con:
            con.execute("DELETE FROM pending_ops WHERE op_id = ?", (op_id,))

    def remove_ops_for_local_task(self, local_id: int) -> None:
        with self.lock, self._conn() as con:
            con.execute("DELETE FROM pending_ops WHERE local_task_id = ?", (local_id,))

    def update_local_create(self, local_id: int, body: dict) -> None:
        with self.lock, self._conn() as con:
            con.execute(
                "UPDATE pending_ops SET body_json = ? WHERE local_task_id = ? AND method = 'POST'",
                (json.dumps(body), local_id),
            )


def _safe_http_opener() -> urllib.request.OpenerDirector:
    class _SafeRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, req, fp, code, msg, headers, newurl):
            old_p = urllib.parse.urlparse(req.full_url)
            new_p = urllib.parse.urlparse(newurl)
            if old_p.scheme == "https" and new_p.scheme != "https":
                raise urllib.error.HTTPError(newurl, code, "Blocked HTTPS-to-HTTP redirect", headers, fp)
            new_req = super().redirect_request(req, fp, code, msg, headers, newurl)
            if new_req is not None and (old_p.scheme, old_p.netloc) != (new_p.scheme, new_p.netloc):
                new_req.remove_header("Authorization")
            return new_req
    return urllib.request.build_opener(_SafeRedirect())


class TodoClient:
    def __init__(self, cfg: dict):
        self.cfg = cfg
        self._opener = _safe_http_opener()

    def _url(self, path: str) -> str:
        return self.cfg["server_url"].strip().rstrip("/") + path

    def _headers(self, has_body: bool = False) -> dict:
        h = {}
        if has_body:
            h["Content-Type"] = "application/json"
        key = self.cfg.get("api_key", "").strip()
        if key:
            h["Authorization"] = f"Bearer {key}"
        return h

    def request(self, method: str, path: str, body: dict | str | None = None, timeout: int = 10):
        data = None
        if isinstance(body, str) and body:
            data = body.encode("utf-8")
        elif isinstance(body, dict):
            data = json.dumps(body).encode("utf-8")
        req = urllib.request.Request(
            self._url(path),
            data=data,
            headers=self._headers(data is not None),
            method=method,
        )
        with self._opener.open(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return json.loads(raw) if raw.strip() else None


def self_update_from_server(cfg: dict) -> tuple[bool, str]:
    """Download latest todo_gtk.py from server, verify SHA-256 + syntax, and replace in place."""
    target_path = os.path.realpath(sys.argv[0])
    if not os.access(os.path.dirname(target_path), os.W_OK):
        return False, f"No write permission to {os.path.dirname(target_path)}"

    client = TodoClient(cfg)
    info = client.request("GET", "/api/app-version")
    if not isinstance(info, dict):
        return False, "Invalid version response from server"

    remote_ver = str(info.get("linux_version") or "").strip()
    linux_url = str(info.get("linux_url") or "/download/linux/todo_gtk.py").strip()
    expected_sha = str(info.get("linux_sha256") or "").strip().lower()
    if not remote_ver:
        return False, "Server does not publish linux_version"

    req = urllib.request.Request(client._url(linux_url), headers=client._headers())
    with client._opener.open(req, timeout=20) as resp:
        new_bytes = resp.read()
    if len(new_bytes) < 1000:
        return False, "Downloaded script looked truncated"

    if len(expected_sha) != 64 or not all(c in "0123456789abcdef" for c in expected_sha):
        return False, "Server did not provide a valid 64-hex SHA-256 digest (linux_sha256)"
    actual_sha = hashlib.sha256(new_bytes).hexdigest().lower()
    if actual_sha != expected_sha:
        return False, f"SHA-256 mismatch (expected {expected_sha[:12]}…, got {actual_sha[:12]}…)"

    # Validate Python syntax before swapping
    compile(new_bytes.decode("utf-8"), target_path, "exec")

    tmp_path = f"{target_path}.update.{os.getpid()}.tmp"
    try:
        with open(tmp_path, "wb") as f:
            f.write(new_bytes)
        os.chmod(tmp_path, 0o755)
        os.replace(tmp_path, target_path)
    finally:
        if os.path.exists(tmp_path):
            os.remove(tmp_path)

    return True, remote_ver


class TodoWindow(Adw.ApplicationWindow):
    def __init__(self, app: Adw.Application):
        super().__init__(application=app, title="Bloodist")
        self.set_default_size(1040, 720)

        self.cfg = load_config()
        self.db = OfflineDB(OFFLINE_DB)
        self.client = TodoClient(self.cfg)
        self.snap = self.db.load_snapshot()
        self.active_nav = ("view", "today")
        self._briefing = None
        self._filter_tasks = None
        self.search_query = ""
        self.sse_live = False
        self.status_text = ""
        self.available_update = None
        self.sync_lock = threading.Lock()
        self._resync_needed = False
        self._sse_resp = None
        self._stop_event = threading.Event()

        self._apply_theme(self.cfg.get("theme", "system"))
        self._install_css()
        self._build_ui()
        self._render_all()

        # Start background sync + SSE + update check + periodic reconnect
        self.trigger_sync()
        threading.Thread(target=self._check_update_bg, daemon=True).start()
        threading.Thread(target=self._sse_loop, daemon=True).start()
        GLib.timeout_add_seconds(30, self._periodic_sync)

    def _apply_theme(self, mode: str) -> None:
        sm = Adw.StyleManager.get_default()
        m = (mode or "system").strip().lower()
        if m == "light":
            sm.set_color_scheme(Adw.ColorScheme.FORCE_LIGHT)
        elif m == "dark":
            sm.set_color_scheme(Adw.ColorScheme.FORCE_DARK)
        else:
            sm.set_color_scheme(Adw.ColorScheme.DEFAULT)

    def _install_css(self):
        css = b"""
        .accent-btn { background: #de4c4a; color: #ffffff; font-weight: 700; }
        .accent-btn:hover { background: #ee5c59; }
        .overdue-text { color: #f87171; font-weight: 600; }
        .today-text { color: #22c55e; font-weight: 600; }
        .label-text { color: #c4b5fd; }
        .muted-text { color: alpha(@window_fg_color, 0.62); }
        .prio-4 { color: #ef4444; }
        .prio-3 { color: #f59e0b; }
        .prio-2 { color: #3b82f6; }
        .prio-1 { color: #94a3b8; }
        .task-card {
            background: alpha(@window_fg_color, 0.045);
            border: 1px solid alpha(@window_fg_color, 0.10);
            border-radius: 10px;
            padding: 10px 12px;
        }
        .sse-dot-live { color: #22c55e; }
        .sse-dot-off { color: #94a3b8; }
        .banner-offline {
            background: rgba(248, 113, 113, 0.16);
            color: #fca5a5;
            padding: 6px 14px;
        }
        .banner-update {
            background: rgba(34, 197, 94, 0.18);
            color: #86efac;
            padding: 6px 14px;
        }
        """
        provider = Gtk.CssProvider()
        provider.load_from_data(css)
        Gtk.StyleContext.add_provider_for_display(
            Gdk.Display.get_default(), provider, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION
        )

    def _build_ui(self):
        split = Adw.NavigationSplitView()
        self.set_content(split)

        # ---- Sidebar ----
        side_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        side_header = Adw.HeaderBar()
        title_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        lbl = Gtk.Label(label="Bloodist")
        lbl.add_css_class("heading")
        self.sse_indicator = Gtk.Label(label="●")
        self.sse_indicator.add_css_class("sse-dot-off")
        self.sse_indicator.set_tooltip_text("Live SSE status")
        title_box.append(lbl)
        title_box.append(self.sse_indicator)
        side_header.set_title_widget(title_box)

        settings_btn = Gtk.Button(icon_name="emblem-system-symbolic", tooltip_text="Settings")
        settings_btn.connect("clicked", lambda *_: self._open_settings_dialog())
        side_header.pack_end(settings_btn)
        side_box.append(side_header)

        side_add_btn = Gtk.Button(label="+ Add Task")
        side_add_btn.add_css_class("accent-btn")
        side_add_btn.set_margin_top(10)
        side_add_btn.set_margin_start(10)
        side_add_btn.set_margin_end(10)
        side_add_btn.set_margin_bottom(4)
        side_add_btn.connect("clicked", lambda *_: self._open_task_detail(None))
        side_box.append(side_add_btn)

        side_scroll = Gtk.ScrolledWindow(vexpand=True)
        self.sidebar_content = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        self.sidebar_content.set_margin_top(8)
        self.sidebar_content.set_margin_bottom(12)
        self.sidebar_content.set_margin_start(8)
        self.sidebar_content.set_margin_end(8)
        side_scroll.set_child(self.sidebar_content)
        side_box.append(side_scroll)

        split.set_sidebar(Adw.NavigationPage.new(side_box, "Todo"))

        # ---- Main Content ----
        main_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        main_header = Adw.HeaderBar()
        self.main_title = Gtk.Label(label="Today")
        self.main_title.add_css_class("title-3")
        main_header.set_title_widget(self.main_title)

        self.search_entry = Gtk.SearchEntry(placeholder_text="Search tasks…")
        self.search_entry.set_size_request(210, -1)
        self.search_entry.connect("search-changed", self._on_search_changed)
        main_header.pack_end(self.search_entry)

        sync_btn = Gtk.Button(icon_name="view-refresh-symbolic", tooltip_text="Sync now")
        sync_btn.connect("clicked", lambda *_: self.trigger_sync())
        main_header.pack_end(sync_btn)

        undo_btn = Gtk.Button(icon_name="edit-undo-symbolic", tooltip_text="Undo last change")
        undo_btn.connect("clicked", lambda *_: self._trigger_undo())
        main_header.pack_end(undo_btn)

        new_task_btn = Gtk.Button(icon_name="list-add-symbolic", tooltip_text="New task")
        new_task_btn.add_css_class("accent-btn")
        new_task_btn.connect("clicked", lambda *_: self._open_task_detail(None))
        main_header.pack_end(new_task_btn)
        main_box.append(main_header)

        # Update available banner
        self.update_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.update_box.add_css_class("banner-update")
        self.update_label = Gtk.Label(label="", xalign=0, hexpand=True)
        self.update_btn = Gtk.Button(label="Update & Restart")
        self.update_btn.add_css_class("flat")
        self.update_btn.connect("clicked", lambda *_: self._run_self_update())
        self.update_box.append(self.update_label)
        self.update_box.append(self.update_btn)
        self.update_box.set_visible(False)
        main_box.append(self.update_box)

        # Periodic Star-on-GitHub banner (every 14 days after first run, with Don't ask again)
        self.star_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.star_box.add_css_class("banner-update")
        star_lbl = Gtk.Label(label="⭐ Enjoying Bloodist? Star it on GitHub to support the project.", xalign=0, hexpand=True)
        star_go = Gtk.Button(label="⭐ Star on GitHub")
        star_go.add_css_class("flat")
        star_go.connect("clicked", lambda *_: self._on_star_action("star"))
        star_later = Gtk.Button(label="Later")
        star_later.add_css_class("flat")
        star_later.connect("clicked", lambda *_: self._on_star_action("later"))
        star_never = Gtk.Button(label="Don't ask again")
        star_never.add_css_class("flat")
        star_never.connect("clicked", lambda *_: self._on_star_action("never"))
        self.star_box.append(star_lbl)
        self.star_box.append(star_go)
        self.star_box.append(star_later)
        self.star_box.append(star_never)
        self.star_box.set_visible(self._should_show_star_prompt())
        main_box.append(self.star_box)

        # Offline / status banner
        self.banner_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.banner_box.add_css_class("banner-offline")
        self.banner_label = Gtk.Label(label="", xalign=0, hexpand=True)
        self.banner_box.append(self.banner_label)
        self.banner_box.set_visible(False)
        main_box.append(self.banner_box)

        # Quick-Add Bar
        qa_outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        qa_outer.set_margin_top(12)
        qa_outer.set_margin_start(18)
        qa_outer.set_margin_end(18)
        qa_outer.set_margin_bottom(8)

        qa_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.qa_entry = Gtk.Entry(
            placeholder_text="Quick add: e.g. Pay rent tomorrow p1 #Finance @bills every month",
            hexpand=True,
        )
        self.qa_entry.connect("activate", lambda *_: self._submit_quick_add())
        qa_row.append(self.qa_entry)

        self.qa_prio = Gtk.DropDown.new_from_strings(["P4", "P3", "P2", "P1"])
        qa_row.append(self.qa_prio)

        add_btn = Gtk.Button(label="Add")
        add_btn.add_css_class("accent-btn")
        add_btn.connect("clicked", lambda *_: self._submit_quick_add())
        qa_row.append(add_btn)
        qa_outer.append(qa_row)
        main_box.append(qa_outer)

        # Task Scroll Area
        self.task_scroll = Gtk.ScrolledWindow(vexpand=True)
        self.tasks_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        self.tasks_box.set_margin_top(6)
        self.tasks_box.set_margin_bottom(32)
        self.tasks_box.set_margin_start(18)
        self.tasks_box.set_margin_end(18)
        self.task_scroll.set_child(self.tasks_box)
        main_box.append(self.task_scroll)

        self.toast_overlay = Adw.ToastOverlay()
        self.toast_overlay.set_child(main_box)
        split.set_content(Adw.NavigationPage.new(self.toast_overlay, "Tasks"))

    # ---- Helpers ----

    def _inbox_id(self) -> int:
        for p in self.snap.get("projects", []):
            if p.get("is_inbox"):
                return int(p["id"])
        projs = self.snap.get("projects", [])
        return int(projs[0]["id"]) if projs else 1

    def _project_name(self, pid: int) -> str:
        for p in self.snap.get("projects", []):
            if int(p["id"]) == int(pid):
                return p["name"]
        return ""

    def _today(self) -> str:
        return self.snap.get("today") or date.today().isoformat()

    def _clear_box(self, box: Gtk.Box):
        child = box.get_first_child()
        while child is not None:
            nxt = child.get_next_sibling()
            box.remove(child)
            child = nxt

    def _filtered_tasks(self) -> list:
        today = self._today()
        inbox_id = self._inbox_id()
        q = self.search_query.strip().lower()
        kind, val = self.active_nav
        out = []
        for t in self.snap.get("tasks", []):
            if int(t.get("parent_id", 0)) != 0:
                continue
            if q:
                hay = f"{t.get('content', '')} {t.get('description', '')} {' '.join(t.get('labels') or [])}".lower()
                if q not in hay:
                    continue
            comp = bool(t.get("completed"))
            due = t.get("due_date") or ""
            if kind == "view":
                if val == "completed":
                    if not comp:
                        continue
                else:
                    if comp:
                        continue
                    if val == "inbox" and int(t.get("project_id", 0)) != inbox_id:
                        continue
                    if val == "today" and (not due or due > today):
                        continue
                    if val == "upcoming" and (not due or due < today):
                        continue
            elif kind == "project":
                if comp or int(t.get("project_id", 0)) != int(val):
                    continue
            elif kind == "label":
                if comp or not any(l.lower() == str(val).lower() for l in (t.get("labels") or [])):
                    continue
            out.append(t)
        return out

    # ---- Rendering ----

    def _render_all(self):
        self._render_status()
        self._render_sidebar()
        self._render_tasks()

    def _render_status(self):
        self.sse_indicator.remove_css_class("sse-dot-live")
        self.sse_indicator.remove_css_class("sse-dot-off")
        self.sse_indicator.add_css_class("sse-dot-live" if self.sse_live else "sse-dot-off")
        self.sse_indicator.set_tooltip_text("SSE live" if self.sse_live else "Offline / reconnecting")

        if self.available_update:
            self.update_label.set_text(f"Update v{self.available_update} available from server (current v{APP_VERSION})")
            self.update_box.set_visible(True)
        else:
            self.update_box.set_visible(False)

        pending = self.db.pending_count()
        if self.status_text or pending > 0:
            parts = []
            if self.status_text:
                parts.append(self.status_text)
            if pending > 0:
                parts.append(f"{pending} offline change(s) queued")
            self.banner_label.set_text(" · ".join(parts))
            self.banner_box.set_visible(True)
        else:
            self.banner_box.set_visible(False)

    def _make_nav_button(self, label: str, count: int, target: tuple, warn: bool = False) -> Gtk.Button:
        btn = Gtk.Button()
        btn.add_css_class("flat")
        if self.active_nav == target:
            btn.add_css_class("suggested-action")
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        left = Gtk.Label(label=label, xalign=0, hexpand=True)
        left.set_ellipsize(3)  # PANGO_ELLIPSIZE_END
        row.append(left)
        if count > 0:
            cnt = Gtk.Label(label=str(count))
            cnt.add_css_class("overdue-text" if warn else "muted-text")
            row.append(cnt)
        btn.set_child(row)
        btn.connect("clicked", lambda *_, t=target: self._select_nav(t))
        return btn

    def _render_sidebar(self):
        self._clear_box(self.sidebar_content)
        today = self._today()
        inbox_id = self._inbox_id()
        open_top = [t for t in self.snap.get("tasks", []) if not t.get("completed") and int(t.get("parent_id", 0)) == 0]
        comp_top = [t for t in self.snap.get("tasks", []) if t.get("completed") and int(t.get("parent_id", 0)) == 0]

        inbox_n = sum(1 for t in open_top if int(t.get("project_id", 0)) == inbox_id)
        overdue_n = sum(1 for t in open_top if t.get("due_date") and t["due_date"] < today)
        today_n = sum(1 for t in open_top if t.get("due_date") and t["due_date"] <= today)
        upcoming_n = sum(1 for t in open_top if t.get("due_date") and t["due_date"] >= today)

        self.sidebar_content.append(self._make_nav_button("Briefing", 0, ("view", "briefing")))
        self.sidebar_content.append(self._make_nav_button("Inbox", inbox_n, ("view", "inbox")))
        self.sidebar_content.append(self._make_nav_button("Today", today_n, ("view", "today"), warn=overdue_n > 0))
        self.sidebar_content.append(self._make_nav_button("Upcoming", upcoming_n, ("view", "upcoming")))
        self.sidebar_content.append(self._make_nav_button("All Open", len(open_top), ("view", "all_open")))
        self.sidebar_content.append(self._make_nav_button("Completed", len(comp_top), ("view", "completed")))

        # Projects section
        p_hdr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        p_hdr.set_margin_top(14)
        p_lbl = Gtk.Label(label="PROJECTS", xalign=0, hexpand=True)
        p_lbl.add_css_class("caption-heading")
        p_lbl.add_css_class("muted-text")
        p_mgr = Gtk.Button(icon_name="document-edit-symbolic", tooltip_text="Manage projects")
        p_mgr.add_css_class("flat")
        p_mgr.connect("clicked", lambda *_: self._open_manage_projects_dialog())
        p_add = Gtk.Button(icon_name="list-add-symbolic", tooltip_text="New project")
        p_add.add_css_class("flat")
        p_add.connect("clicked", lambda *_: self._open_new_project_dialog())
        p_hdr.append(p_lbl)
        p_hdr.append(p_mgr)
        p_hdr.append(p_add)
        self.sidebar_content.append(p_hdr)

        for p in self.snap.get("projects", []):
            if p.get("is_inbox"):
                continue
            pid = int(p["id"])
            cnt = sum(1 for t in open_top if int(t.get("project_id", 0)) == pid)
            self.sidebar_content.append(self._make_nav_button(f"# {p['name']}", cnt, ("project", pid)))

        # Labels section
        l_hdr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        l_hdr.set_margin_top(14)
        l_lbl = Gtk.Label(label="LABELS", xalign=0, hexpand=True)
        l_lbl.add_css_class("caption-heading")
        l_lbl.add_css_class("muted-text")
        l_mgr = Gtk.Button(icon_name="document-edit-symbolic", tooltip_text="Manage labels")
        l_mgr.add_css_class("flat")
        l_mgr.connect("clicked", lambda *_: self._open_manage_labels_dialog())
        l_hdr.append(l_lbl)
        l_hdr.append(l_mgr)
        self.sidebar_content.append(l_hdr)

        for l in self.snap.get("labels", []):
            lname = l["name"]
            cnt = sum(1 for t in open_top if any(x.lower() == lname.lower() for x in (t.get("labels") or [])))
            self.sidebar_content.append(self._make_nav_button(f"@{lname}", cnt, ("label", lname)))

        # Saved Filters section
        f_hdr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        f_hdr.set_margin_top(14)
        f_lbl = Gtk.Label(label="FILTERS", xalign=0, hexpand=True)
        f_lbl.add_css_class("caption-heading")
        f_lbl.add_css_class("muted-text")
        f_add = Gtk.Button(icon_name="list-add-symbolic", tooltip_text="New saved filter")
        f_add.add_css_class("flat")
        f_add.connect("clicked", lambda *_: self._open_new_filter_dialog())
        f_hdr.append(f_lbl)
        f_hdr.append(f_add)
        self.sidebar_content.append(f_hdr)

        for flt in self.snap.get("filters", []):
            fid = int(flt["id"])
            self.sidebar_content.append(self._make_nav_button(f"⚡ {flt['name']}", 0, ("filter", fid)))

    def _render_tasks(self):
        self._clear_box(self.tasks_box)
        kind, val = self.active_nav
        if kind == "view":
            titles = {
                "briefing": "Daily Briefing",
                "inbox": "Inbox",
                "today": "Today",
                "upcoming": "Upcoming",
                "all_open": "All Open",
                "completed": "Completed",
            }
            self.main_title.set_text(titles.get(val, "Tasks"))
        elif kind == "project":
            self.main_title.set_text(self._project_name(int(val)) or "Project")
        elif kind == "label":
            self.main_title.set_text(f"@{val}")
        elif kind == "filter":
            flt = next((f for f in self.snap.get("filters", []) if int(f["id"]) == int(val)), None)
            self.main_title.set_text(f"Filter: {flt['name']}" if flt else "Filter")

        if kind == "view" and val == "briefing":
            br = self._briefing
            if not br:
                lbl = Gtk.Label(label="Loading daily briefing…")
                lbl.add_css_class("muted-text")
                lbl.set_margin_top(36)
                self.tasks_box.append(lbl)
                self._fetch_briefing_bg()
                return
            st = br.get("stats") or {}
            stats_lbl = Gtk.Label(
                label=f"Done today: {st.get('completed_today', 0)}  ·  7d: {st.get('completed_7d', 0)}  ·  Streak: {st.get('current_streak_days', 0)}d  ·  Overdue: {len(br.get('overdue') or [])}",
                xalign=0,
            )
            stats_lbl.add_css_class("today-text")
            stats_lbl.set_margin_bottom(8)
            self.tasks_box.append(stats_lbl)
            for heading, items, cls in [
                (f"Due Today · {br.get('today', '')}", br.get("due_today") or [], "today-text"),
                ("Overdue", br.get("overdue") or [], "overdue-text"),
                ("Upcoming (7 Days)", br.get("upcoming_7d") or [], "muted-text"),
                ("Inbox Triage (No Date)", br.get("inbox_triage") or [], "muted-text"),
            ]:
                if items:
                    hl = Gtk.Label(label=f"{heading} ({len(items)})", xalign=0)
                    hl.add_css_class(cls)
                    hl.set_margin_top(10)
                    self.tasks_box.append(hl)
                    for t in items:
                        self.tasks_box.append(self._make_task_card(t))
            return

        if kind == "filter":
            tasks = self._filter_tasks if self._filter_tasks is not None else []
            if self._filter_tasks is None:
                self._fetch_filter_bg(int(val))
            if not tasks:
                empty = Gtk.Label(label="No tasks match this filter.")
                empty.add_css_class("muted-text")
                empty.set_margin_top(48)
                self.tasks_box.append(empty)
                return
            for t in tasks:
                if int(t.get("parent_id", 0)) == 0:
                    self.tasks_box.append(self._make_task_card(t))
            return

        tasks = self._filtered_tasks()
        if kind == "project":
            secs = [s for s in self.snap.get("sections", []) if int(s.get("project_id", 0)) == int(val)]
            sec_bar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
            sec_bar.set_margin_bottom(6)
            add_sec_btn = Gtk.Button(label="+ Add Section")
            add_sec_btn.add_css_class("flat")
            add_sec_btn.connect("clicked", lambda *_, pid=int(val): self._open_new_section_dialog(pid))
            sec_bar.append(add_sec_btn)
            self.tasks_box.append(sec_bar)
            if secs:
                unsec = [t for t in tasks if int(t.get("section_id", 0)) == 0]
                for t in unsec:
                    self.tasks_box.append(self._make_task_card(t))
                for s in secs:
                    sid = int(s["id"])
                    stasks = [t for t in tasks if int(t.get("section_id", 0)) == sid]
                    hl = Gtk.Label(label=f"{s['name']} ({len(stasks)})", xalign=0)
                    hl.add_css_class("muted-text")
                    hl.set_margin_top(12)
                    self.tasks_box.append(hl)
                    for t in stasks:
                        self.tasks_box.append(self._make_task_card(t))
                return
        if not tasks:
            empty = Gtk.Label(label="All clear here. Add a task above!")
            empty.add_css_class("muted-text")
            empty.set_margin_top(48)
            self.tasks_box.append(empty)
            return

        today = self._today()
        if kind == "view" and val == "today":
            overdue = sorted([t for t in tasks if t["due_date"] < today], key=lambda x: x["due_date"])
            due_today = [t for t in tasks if t["due_date"] == today]
            if due_today:
                hl = Gtk.Label(label=f"Today · {today} ({len(due_today)})", xalign=0)
                hl.add_css_class("today-text")
                self.tasks_box.append(hl)
                for t in due_today:
                    self.tasks_box.append(self._make_task_card(t))
            if overdue:
                hdr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
                hdr.set_margin_top(12 if due_today else 0)
                hl = Gtk.Label(label=f"Overdue ({len(overdue)})", xalign=0, hexpand=True)
                hl.add_css_class("overdue-text")
                rb = Gtk.Button(label="Reschedule all to Today")
                rb.add_css_class("flat")
                rb.connect("clicked", lambda *_: self._reschedule_overdue_to_today())
                hdr.append(hl)
                hdr.append(rb)
                self.tasks_box.append(hdr)
                for t in overdue:
                    self.tasks_box.append(self._make_task_card(t))
        elif kind == "view" and val == "upcoming":
            groups = {}
            for t in sorted(tasks, key=lambda x: x["due_date"]):
                groups.setdefault(t["due_date"], []).append(t)
            for dt, items in groups.items():
                hl = Gtk.Label(
                    label=f"Today · {dt} ({len(items)})" if dt == today else f"{dt} ({len(items)})",
                    xalign=0,
                )
                hl.add_css_class("muted-text")
                hl.set_margin_top(10)
                self.tasks_box.append(hl)
                for t in items:
                    self.tasks_box.append(self._make_task_card(t))
        else:
            for t in tasks:
                self.tasks_box.append(self._make_task_card(t))

    def _make_task_card(self, task: dict) -> Gtk.Box:
        card = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        card.add_css_class("task-card")

        comp = bool(task.get("completed"))
        prio = int(task.get("priority", 1))
        chk_btn = Gtk.Button(label="✓" if comp else "○")
        chk_btn.add_css_class("flat")
        chk_btn.add_css_class("today-text" if comp else f"prio-{prio}")
        chk_btn.set_valign(Gtk.Align.START)
        chk_btn.set_tooltip_text("Reopen" if comp else "Complete")
        chk_btn.connect("clicked", lambda *_, t=task: self._toggle_complete(t))
        card.append(chk_btn)

        body = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, hexpand=True)
        title_btn = Gtk.Button()
        title_btn.add_css_class("flat")
        title_lbl = Gtk.Label(label=task.get("content", ""), xalign=0, wrap=True)
        if comp:
            title_lbl.add_css_class("muted-text")
        title_btn.set_child(title_lbl)
        title_btn.connect("clicked", lambda *_, t=task: self._open_task_detail(t))
        body.append(title_btn)

        desc = (task.get("description") or "").strip()
        if desc:
            dl = Gtk.Label(label=desc, xalign=0, wrap=True)
            dl.add_css_class("muted-text")
            dl.set_lines(2)
            dl.set_ellipsize(3)
            body.append(dl)

        meta = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        due = task.get("due_date") or ""
        today = self._today()
        if due:
            prefix = "↻ " if task.get("is_recurring") else "📅 "
            tm = f" {task['due_time']}" if task.get("due_time") else ""
            dur = f" · {task['duration_mins']}m" if (task.get("duration_mins") or 0) > 0 else ""
            dlbl = Gtk.Label(label=f"{prefix}{'Today' if due == today else due}{tm}{dur}")
            if not comp and due < today:
                dlbl.add_css_class("overdue-text")
            elif due == today:
                dlbl.add_css_class("today-text")
            else:
                dlbl.add_css_class("muted-text")
            meta.append(dlbl)

        if task.get("deadline"):
            dln = Gtk.Label(label=f"🎯 {task['deadline']}")
            dln.add_css_class("prio-3")
            meta.append(dln)

        for lbl_name in task.get("labels") or []:
            ll = Gtk.Label(label=f"@{lbl_name}")
            ll.add_css_class("label-text")
            meta.append(ll)

        if self.active_nav[0] != "project":
            pname = self._project_name(int(task.get("project_id", 0)))
            if pname:
                pl = Gtk.Label(label=f"# {pname}")
                pl.add_css_class("muted-text")
                meta.append(pl)

        body.append(meta)
        card.append(body)

        # Quick actions: Today / +1d / +1w / Delete
        acts = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=4)
        acts.set_valign(Gtk.Align.CENTER)
        if not comp:
            for lbl_txt, days in (("Today", 0), ("+1d", 1), ("+1w", 7)):
                b = Gtk.Button(label=lbl_txt)
                b.add_css_class("flat")
                b.connect("clicked", lambda *_, t=task, d=days: self._reschedule_task(t, d))
                acts.append(b)
        del_btn = Gtk.Button(icon_name="user-trash-symbolic", tooltip_text="Delete task")
        del_btn.add_css_class("flat")
        del_btn.connect("clicked", lambda *_, t=task: self._delete_task(t))
        acts.append(del_btn)
        card.append(acts)
        return card

    # ---- Navigation & Actions ----

    def _select_nav(self, target: tuple):
        self.active_nav = target
        if target == ("view", "briefing"):
            self._briefing = None
        elif target[0] == "filter":
            self._filter_tasks = None
        self._render_all()

    def _fetch_briefing_bg(self):
        def worker():
            try:
                br = self.client.request("GET", "/api/briefing")
                if isinstance(br, dict):
                    self._briefing = br
                    GLib.idle_add(self._render_tasks)
            except Exception as e:
                GLib.idle_add(self._show_toast, f"Briefing failed: {e}")
        threading.Thread(target=worker, daemon=True).start()

    def _fetch_filter_bg(self, fid: int):
        flt = next((f for f in self.snap.get("filters", []) if int(f["id"]) == fid), None)
        if not flt:
            return
        q = urllib.parse.urlencode({"q": flt["query"]})
        def worker():
            try:
                res = self.client.request("GET", f"/api/tasks/filter?{q}")
                if isinstance(res, list):
                    self._filter_tasks = res
                    GLib.idle_add(self._render_tasks)
            except Exception as e:
                GLib.idle_add(self._show_toast, f"Filter failed: {e}")
        threading.Thread(target=worker, daemon=True).start()

    def _open_new_filter_dialog(self):
        win = Adw.Window(transient_for=self, modal=True, title="New Saved Filter")
        self._bind_escape_close(win)
        win.set_default_size(420, 230)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        hdr = Adw.HeaderBar()
        save_btn = Gtk.Button(label="Create")
        save_btn.add_css_class("accent-btn")
        hdr.pack_end(save_btn)
        box.append(hdr)
        form = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        form.set_margin_top(14); form.set_margin_bottom(16); form.set_margin_start(16); form.set_margin_end(16)
        e_name = Gtk.Entry(placeholder_text="Filter name (e.g. Urgent Today)")
        e_query = Gtk.Entry(placeholder_text="Query (e.g. (today | overdue) & p1)")
        form.append(Gtk.Label(label="Name", xalign=0)); form.append(e_name)
        form.append(Gtk.Label(label="Filter DSL Query", xalign=0)); form.append(e_query)
        box.append(form)
        win.set_content(box)
        def on_create(*_):
            nm, q = e_name.get_text().strip(), e_query.get_text().strip()
            if not nm or not q:
                return
            def w():
                try:
                    self.client.request("POST", "/api/filters", {"name": nm, "query": q, "color": "blue"})
                    self._sync_bg()
                except Exception as e:
                    GLib.idle_add(self._show_toast, f"Filter error: {e}")
            threading.Thread(target=w, daemon=True).start()
            win.close()
        save_btn.connect("clicked", on_create)
        win.present()

    def _open_new_section_dialog(self, project_id: int):
        win = Adw.Window(transient_for=self, modal=True, title="New Section")
        self._bind_escape_close(win)
        win.set_default_size(360, 170)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        hdr = Adw.HeaderBar()
        save_btn = Gtk.Button(label="Create")
        save_btn.add_css_class("accent-btn")
        hdr.pack_end(save_btn)
        box.append(hdr)
        form = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        form.set_margin_top(14); form.set_margin_bottom(16); form.set_margin_start(16); form.set_margin_end(16)
        e_name = Gtk.Entry(placeholder_text="Section name (e.g. In Progress)")
        form.append(Gtk.Label(label="Section Name", xalign=0)); form.append(e_name)
        box.append(form)
        win.set_content(box)
        def on_create(*_):
            nm = e_name.get_text().strip()
            if not nm:
                return
            def w():
                try:
                    self.client.request("POST", "/api/sections", {"project_id": project_id, "name": nm})
                    self._sync_bg()
                except Exception as e:
                    GLib.idle_add(self._show_toast, f"Section error: {e}")
            threading.Thread(target=w, daemon=True).start()
            win.close()
        save_btn.connect("clicked", on_create)
        win.present()

    def _should_show_star_prompt(self) -> bool:
        if self.cfg.get("star_prompt_never"):
            return False
        now = int(time.time())
        first = int(self.cfg.get("star_prompt_first_seen") or 0)
        if first <= 0:
            self.cfg["star_prompt_first_seen"] = now
            save_config(self.cfg)
            return False
        ref = int(self.cfg.get("star_prompt_last_shown") or first)
        return (now - ref) >= STAR_PROMPT_PERIOD_SECS

    def _on_star_action(self, action: str) -> None:
        if action == "star":
            try:
                Gio.AppInfo.launch_default_for_uri(REPO_URL, None)
            except Exception:
                pass
            self.cfg["star_prompt_never"] = True
        elif action == "never":
            self.cfg["star_prompt_never"] = True
        else:
            self.cfg["star_prompt_last_shown"] = int(time.time())
        save_config(self.cfg)
        self.star_box.set_visible(False)

    def _current_origin(self) -> str:
        return self.cfg.get("server_url", "").strip().rstrip("/")

    def _enqueue(self, method: str, path: str, body: dict | None, local_task_id: int = 0, origin: str | None = None) -> None:
        eff_origin = (origin if origin is not None else self._current_origin()).strip().rstrip("/")
        self.db.enqueue(method, path, body, local_task_id=local_task_id, origin=eff_origin)

    def _trigger_undo(self) -> None:
        def worker():
            try:
                res = self.api.request("POST", "/api/undo", {})
                msg = f"Undid: {res.get('summary') or res.get('action')}" if isinstance(res, dict) else "Undone"
                GLib.idle_add(self._show_toast, msg)
                self.trigger_sync()
            except Exception as exc:
                GLib.idle_add(self._show_toast, f"Undo: {exc}")
        threading.Thread(target=worker, daemon=True).start()

    def _on_search_changed(self, entry):
        self.search_query = entry.get_text()
        self._render_tasks()

    def _submit_quick_add(self):
        text = self.qa_entry.get_text().strip()
        if not text:
            return
        prio_idx = self.qa_prio.get_selected()  # 0=P4(1), 1=P3(2), 2=P2(3), 3=P1(4)
        prio = prio_idx + 1
        kind, val = self.active_nav
        payload = {
            "content": text,
            "quick_add": True,
            "labels": [val] if kind == "label" else [],
        }
        if kind == "project":
            payload["project_id"] = int(val)
        if prio != 1:
            payload["priority"] = prio
        if kind == "view" and val == "today":
            payload["due_date"] = self._today()

        self.qa_entry.set_text("")
        self.qa_prio.set_selected(0)
        self._mutate_create_task(payload)

    def _mutate_create_task(self, payload: dict):
        now_ms = int(time.time() * 1000)
        temp_id = -now_ms
        optimistic = {
            "id": temp_id,
            "project_id": payload.get("project_id", self._inbox_id()),
            "section_id": 0,
            "parent_id": payload.get("parent_id", 0),
            "content": payload["content"],
            "description": payload.get("description", ""),
            "priority": payload.get("priority", 1),
            "priority_code": f"P{5 - payload.get('priority', 1)}",
            "due_date": payload.get("due_date") or "",
            "due_string": payload.get("due_string") or "",
            "is_recurring": bool(payload.get("is_recurring", False)),
            "deadline": payload.get("deadline", ""),
            "completed": False,
            "completed_at": 0,
            "sort_order": -now_ms,
            "labels": list(payload.get("labels") or []),
            "created_at": now_ms,
            "updated_at": now_ms,
        }
        self.snap["tasks"].insert(0, optimistic)
        self.db.save_snapshot(self.snap)
        self._render_all()
        self.task_scroll.get_vadjustment().set_value(0)
        pname = self._project_name(int(optimistic["project_id"])) or "Inbox"
        due_note = f" ({optimistic['due_date']})" if optimistic.get("due_date") else ""
        self._show_toast(f"Added \"{optimistic['content']}\" → #{pname}{due_note}")

        def worker():
            origin = self._current_origin()
            try:
                self.client.request("POST", "/api/tasks", payload)
                self._sync_bg()
            except urllib.error.HTTPError as he:
                if he.code in (401, 403):
                    GLib.idle_add(self._show_toast, f"Create denied (HTTP {he.code})")
                    self._sync_bg()
                else:
                    self._enqueue("POST", "/api/tasks", payload, local_task_id=temp_id, origin=origin)
                    GLib.idle_add(self._render_status)
            except Exception:
                self._enqueue("POST", "/api/tasks", payload, local_task_id=temp_id, origin=origin)
                GLib.idle_add(self._render_status)

        threading.Thread(target=worker, daemon=True).start()

    def _show_toast(self, message: str):
        toast = Adw.Toast.new(message)
        toast.set_timeout(3)
        self.toast_overlay.add_toast(toast)

    def _make_date_picker_row(self, initial_val: str) -> tuple[Gtk.Box, Gtk.Entry]:
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        entry = Gtk.Entry(text=initial_val, placeholder_text="YYYY-MM-DD", hexpand=True)
        row.append(entry)

        pop = Gtk.Popover()
        cal = Gtk.Calendar()
        if initial_val and len(initial_val) >= 10:
            try:
                d = date.fromisoformat(initial_val[:10])
                cal.select_day(GLib.DateTime.new_local(d.year, d.month, d.day, 12, 0, 0))
            except Exception:
                pass

        def on_day_selected(c):
            dt = c.get_date()
            entry.set_text(f"{dt.get_year():04d}-{dt.get_month():02d}-{dt.get_day_of_month():02d}")
            pop.popdown()

        cal.connect("day-selected", on_day_selected)
        pop.set_child(cal)

        cal_btn = Gtk.MenuButton(icon_name="x-office-calendar-symbolic", tooltip_text="Pick date from calendar")
        cal_btn.set_popover(pop)
        row.append(cal_btn)

        b_tod = Gtk.Button(label="Today")
        b_tod.connect("clicked", lambda *_: entry.set_text(self._today()))
        row.append(b_tod)

        b_tom = Gtk.Button(label="+1d")
        b_tom.connect("clicked", lambda *_: entry.set_text(add_days_iso(self._today(), 1)))
        row.append(b_tom)

        b_clr = Gtk.Button(label="✕", tooltip_text="Clear date")
        b_clr.connect("clicked", lambda *_: entry.set_text(""))
        row.append(b_clr)
        return row, entry

    def _toggle_complete(self, task: dict):
        tid = int(task["id"])
        action = "reopen" if task.get("completed") else "complete"
        if not task.get("is_recurring"):
            task["completed"] = not task.get("completed")
        if tid < 0:
            # Preserve offline-created task and mark its queued creation payload completed=true/false
            for op_id, method, path, body_json, local_id in self.db.pending_ops():
                if local_id == tid and method == "POST" and path == "/api/tasks" and body_json:
                    payload = json.loads(body_json)
                    payload["completed"] = (action == "complete")
                    self.db.update_local_create(tid, payload)
                    break
            self.db.save_snapshot(self.snap)
            self._render_all()
            return
        self.db.save_snapshot(self.snap)
        self._render_all()

        def worker():
            origin = self._current_origin()
            try:
                self.client.request("POST", f"/api/tasks/{tid}/{action}", {})
                self._sync_bg()
            except urllib.error.HTTPError as he:
                if he.code in (401, 403):
                    GLib.idle_add(self._show_toast, f"Action denied (HTTP {he.code})")
                    self._sync_bg()
                else:
                    self._enqueue("POST", f"/api/tasks/{tid}/{action}", {}, origin=origin)
                    GLib.idle_add(self._render_status)
            except Exception:
                self._enqueue("POST", f"/api/tasks/{tid}/{action}", {}, origin=origin)
                GLib.idle_add(self._render_status)

        threading.Thread(target=worker, daemon=True).start()

    def _delete_task(self, task: dict):
        tid = int(task["id"])
        self.snap["tasks"] = [t for t in self.snap["tasks"] if int(t["id"]) != tid]
        if tid < 0:
            self.db.remove_ops_for_local_task(tid)
            self.db.save_snapshot(self.snap)
            self._render_all()
            return
        self.db.save_snapshot(self.snap)
        self._render_all()

        def worker():
            origin = self._current_origin()
            try:
                self.client.request("DELETE", f"/api/tasks/{tid}")
                self._sync_bg()
            except urllib.error.HTTPError as he:
                if he.code in (401, 403):
                    GLib.idle_add(self._show_toast, f"Delete denied (HTTP {he.code})")
                    self._sync_bg()
                else:
                    self._enqueue("DELETE", f"/api/tasks/{tid}", None, origin=origin)
                    GLib.idle_add(self._render_status)
            except Exception:
                self._enqueue("DELETE", f"/api/tasks/{tid}", None, origin=origin)
                GLib.idle_add(self._render_status)

        threading.Thread(target=worker, daemon=True).start()

    def _reschedule_task(self, task: dict, offset_days: int):
        target = add_days_iso(self._today(), offset_days)
        self._update_task(task, {"due_date": target})

    def _reschedule_overdue_to_today(self):
        today = self._today()
        overdue = [
            t for t in self.snap.get("tasks", [])
            if not t.get("completed") and int(t.get("parent_id", 0)) == 0 and t.get("due_date") and t["due_date"] < today
        ]
        for t in overdue:
            self._update_task(t, {"due_date": today})

    def _update_task(self, task: dict, patch: dict):
        tid = int(task["id"])
        for k, v in patch.items():
            if v is not None:
                task[k] = v
        self.db.save_snapshot(self.snap)
        self._render_all()
        if tid < 0:
            self.db.update_local_create(tid, {
                "content": task["content"],
                "description": task.get("description", ""),
                "project_id": task.get("project_id", self._inbox_id()),
                "priority": task.get("priority", 1),
                "due_date": task.get("due_date") or None,
                "due_string": task.get("due_string") or None,
                "is_recurring": bool(task.get("is_recurring", False)),
                "deadline": task.get("deadline", ""),
                "labels": task.get("labels") or [],
                "quick_add": False,
            })
            return

        def worker():
            try:
                self.client.request("PATCH", f"/api/tasks/{tid}", patch)
                self._sync_bg()
            except Exception:
                self._enqueue("PATCH", f"/api/tasks/{tid}", patch)
                GLib.idle_add(self._render_status)

        threading.Thread(target=worker, daemon=True).start()

    # ---- Dialogs ----

    def _bind_escape_close(self, win: Adw.Window) -> None:
        ctrl = Gtk.EventControllerKey()
        def _on_key(_c, keyval, _keycode, _state):
            if keyval == Gdk.KEY_Escape:
                win.close()
                return True
            return False
        ctrl.connect("key-pressed", _on_key)
        win.add_controller(ctrl)

    def _open_task_detail(self, task: dict | None):
        is_new = task is None
        kind, nav_val = self.active_nav
        default_pid = int(nav_val) if (is_new and kind == "project") else (int(task.get("project_id", self._inbox_id())) if task else self._inbox_id())
        default_due = (self._today() if (is_new and kind == "view" and nav_val == "today") else (task.get("due_date", "") if task else ""))
        default_labels = ([str(nav_val)] if (is_new and kind == "label") else (list(task.get("labels") or []) if task else []))

        win = Adw.Window(transient_for=self, modal=True, title="New Task" if is_new else "Edit Task")
        self._bind_escape_close(win)
        win.set_default_size(520, 580)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        hdr = Adw.HeaderBar()
        save_btn = Gtk.Button(label="Create" if is_new else "Save")
        save_btn.add_css_class("accent-btn")
        hdr.pack_end(save_btn)
        box.append(hdr)

        scroll = Gtk.ScrolledWindow(vexpand=True)
        form = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        form.set_margin_top(14)
        form.set_margin_bottom(18)
        form.set_margin_start(18)
        form.set_margin_end(18)

        e_content = Gtk.Entry(
            text="" if is_new else task.get("content", ""),
            placeholder_text="e.g. Pay rent tomorrow p1 #Finance @bills" if is_new else "",
        )
        form.append(Gtk.Label(label="Task", xalign=0))
        form.append(e_content)

        e_desc = Gtk.Entry(text="" if is_new else task.get("description", ""))
        form.append(Gtk.Label(label="Description", xalign=0))
        form.append(e_desc)

        projs_state = {"list": list(self.snap.get("projects", []))}
        proj_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        proj_dd_holder = {"dd": None}

        def build_proj_dropdown(selected_id: int):
            if proj_dd_holder["dd"] is not None:
                proj_row.remove(proj_dd_holder["dd"])
            projs_state["list"] = list(self.snap.get("projects", []))
            names = [p["name"] for p in projs_state["list"]]
            dd = Gtk.DropDown.new_from_strings(names)
            dd.set_hexpand(True)
            for idx, p in enumerate(projs_state["list"]):
                if int(p["id"]) == int(selected_id):
                    dd.set_selected(idx)
                    break
            proj_dd_holder["dd"] = dd
            proj_row.prepend(dd)

        new_proj_inline = Gtk.Button(label="+ New")
        new_proj_inline.set_tooltip_text("Create a new project")
        new_proj_inline.connect(
            "clicked",
            lambda *_: self._open_new_project_dialog(
                parent_win=win,
                on_created=lambda created: build_proj_dropdown(int(created["id"])),
            ),
        )
        proj_row.append(new_proj_inline)
        build_proj_dropdown(default_pid)
        form.append(Gtk.Label(label="Project", xalign=0))
        form.append(proj_row)

        prio_dd = Gtk.DropDown.new_from_strings(["P4 Normal", "P3 Medium", "P2 High", "P1 Urgent"])
        prio_dd.set_selected(0 if is_new else max(0, min(3, int(task.get("priority", 1)) - 1)))
        form.append(Gtk.Label(label="Priority", xalign=0))
        form.append(prio_dd)

        due_row, e_due = self._make_date_picker_row(default_due)
        form.append(Gtk.Label(label="Due Date", xalign=0))
        form.append(due_row)

        td_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        e_time = Gtk.Entry(
            text="" if is_new else (task.get("due_time") or ""),
            placeholder_text="HH:MM (24h)",
            hexpand=True,
        )
        e_dur = Gtk.Entry(
            text="" if is_new else (str(task.get("duration_mins") or "") if (task.get("duration_mins") or 0) > 0 else ""),
            placeholder_text="Duration (mins)",
            hexpand=True,
        )
        td_row.append(e_time)
        td_row.append(e_dur)
        form.append(Gtk.Label(label="Due Time & Duration (optional)", xalign=0))
        form.append(td_row)

        dl_row, e_dl = self._make_date_picker_row("" if is_new else task.get("deadline", ""))
        form.append(Gtk.Label(label="Deadline", xalign=0))
        form.append(dl_row)

        recur_presets = [
            ("", "None (one-time)"),
            ("every day", "Every day"),
            ("every weekday", "Every weekday (Mon-Fri)"),
            ("every week", "Every week"),
            ("every 2 weeks", "Every 2 weeks"),
            ("every month", "Every month"),
            ("every year", "Every year"),
            ("__custom", "Custom…"),
        ]
        init_recur = "" if is_new else (task.get("due_string", "") if task.get("is_recurring") else "")
        recur_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        recur_dd = Gtk.DropDown.new_from_strings([lbl for _, lbl in recur_presets])
        e_recur = Gtk.Entry(
            text=init_recur,
            placeholder_text="e.g. every 1st Mar, every mon, every 3 days",
            hexpand=True,
        )
        matched_idx = len(recur_presets) - 1
        for idx, (val, _) in enumerate(recur_presets):
            if val == init_recur:
                matched_idx = idx
                break
        recur_dd.set_selected(matched_idx)

        def on_recur_preset(dd, _pspec):
            val = recur_presets[dd.get_selected()][0]
            if val != "__custom":
                e_recur.set_text(val)

        recur_dd.connect("notify::selected", on_recur_preset)
        recur_row.append(recur_dd)
        recur_row.append(e_recur)
        form.append(Gtk.Label(label="Recurrence", xalign=0))
        form.append(recur_row)

        e_labels = Gtk.Entry(text=", ".join(default_labels), placeholder_text="work, errands")
        form.append(Gtk.Label(label="Labels (comma separated)", xalign=0))
        form.append(e_labels)

        # Interactive label chips
        if self.snap.get("labels"):
            chips = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE)
            for l in self.snap["labels"]:
                lname = l["name"]
                tb = Gtk.ToggleButton(label=f"@{lname}")
                tb.set_active(lname in default_labels)

                def on_toggle(btn, name=lname):
                    cur = [x.strip() for x in e_labels.get_text().split(",") if x.strip()]
                    if btn.get_active() and name not in cur:
                        cur.append(name)
                    elif not btn.get_active() and name in cur:
                        cur.remove(name)
                    e_labels.set_text(", ".join(cur))

                tb.connect("toggled", on_toggle)
                chips.append(tb)
            form.append(chips)

        if not is_new:
            del_btn = Gtk.Button(label="Delete Task")
            del_btn.add_css_class("destructive-action")
            del_btn.set_margin_top(12)
            del_btn.connect("clicked", lambda *_: (self._delete_task(task), win.close()))
            form.append(del_btn)

        scroll.set_child(form)
        box.append(scroll)
        win.set_content(box)

        def on_save(*_):
            content = e_content.get_text().strip()
            if not content:
                return
            plist = projs_state["list"]
            dd = proj_dd_holder["dd"]
            sel_proj = int(plist[dd.get_selected()]["id"]) if (plist and dd is not None) else default_pid
            recur = e_recur.get_text().strip()
            lbls = [x.strip() for x in e_labels.get_text().split(",") if x.strip()]
            prio = prio_dd.get_selected() + 1
            due_time_val = e_time.get_text().strip()
            dur_raw = e_dur.get_text().strip()
            dur_val = int(dur_raw) if dur_raw.isdigit() else 0
            if is_new:
                payload = {
                    "content": content,
                    "description": e_desc.get_text().strip(),
                    "project_id": sel_proj,
                    "priority": prio if prio != 1 else None,
                    "due_date": e_due.get_text().strip() or None,
                    "due_time": due_time_val or None,
                    "duration_mins": dur_val if dur_val > 0 else None,
                    "deadline": e_dl.get_text().strip(),
                    "due_string": recur or None,
                    "is_recurring": True if recur else None,
                    "labels": lbls,
                    "quick_add": True,
                }
                self._mutate_create_task({k: v for k, v in payload.items() if v is not None})
            else:
                self._update_task(
                    task,
                    {
                        "content": content,
                        "description": e_desc.get_text().strip(),
                        "project_id": sel_proj,
                        "priority": prio,
                        "due_date": e_due.get_text().strip(),
                        "due_time": due_time_val,
                        "duration_mins": dur_val,
                        "deadline": e_dl.get_text().strip(),
                        "due_string": recur,
                        "is_recurring": bool(recur),
                        "labels": lbls,
                    },
                )
            win.close()

        save_btn.connect("clicked", on_save)
        win.present()

    def _open_new_project_dialog(self, parent_win=None, on_created=None):
        win = Adw.Window(transient_for=parent_win or self, modal=True, title="New Project")
        self._bind_escape_close(win)
        win.set_default_size(380, 190)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12)
        hdr = Adw.HeaderBar()
        create_btn = Gtk.Button(label="Create")
        create_btn.add_css_class("accent-btn")
        hdr.pack_end(create_btn)
        box.append(hdr)

        inner = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        inner.set_margin_start(16)
        inner.set_margin_end(16)
        inner.set_margin_top(10)
        entry = Gtk.Entry(placeholder_text="Project name")
        color_dd = Gtk.DropDown.new_from_strings([t for _, t in LABEL_COLORS])
        color_dd.set_selected(6)  # Blue
        inner.append(entry)
        inner.append(color_dd)
        box.append(inner)
        win.set_content(box)

        def submit(*_):
            name = entry.get_text().strip()
            if not name:
                return
            col = LABEL_COLORS[color_dd.get_selected()][0]
            win.close()

            def worker():
                created = None
                try:
                    created = self.client.request("POST", "/api/projects", {"name": name, "color": col})
                    self._sync_bg()
                except Exception:
                    now_ms = int(time.time() * 1000)
                    created = {
                        "id": -now_ms,
                        "name": name,
                        "color": col,
                        "is_inbox": False,
                        "is_favorite": False,
                        "sort_order": now_ms,
                        "open_count": 0,
                    }
                    self.snap.setdefault("projects", []).append(created)
                    self.db.save_snapshot(self.snap)
                    self._enqueue("POST", "/api/projects", {"name": name, "color": col})
                    GLib.idle_add(self._render_all)
                if created and on_created:
                    GLib.idle_add(on_created, created)

            threading.Thread(target=worker, daemon=True).start()

        create_btn.connect("clicked", submit)
        entry.connect("activate", submit)
        win.present()

    def _open_manage_projects_dialog(self):
        win = Adw.Window(transient_for=self, modal=True, title="Manage Projects")
        self._bind_escape_close(win)
        win.set_default_size(480, 460)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        box.append(Adw.HeaderBar())

        inner = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        inner.set_margin_top(12)
        inner.set_margin_bottom(14)
        inner.set_margin_start(16)
        inner.set_margin_end(16)

        hint = Gtk.Label(
            label="Deleting a project moves its tasks into Inbox (tasks are never deleted).",
            xalign=0,
            wrap=True,
        )
        hint.add_css_class("muted-text")
        inner.append(hint)

        add_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        new_entry = Gtk.Entry(placeholder_text="New project name", hexpand=True)
        color_dd = Gtk.DropDown.new_from_strings([t for _, t in LABEL_COLORS])
        color_dd.set_selected(6)  # Blue
        add_btn = Gtk.Button(label="Add")
        add_btn.add_css_class("accent-btn")
        add_row.append(new_entry)
        add_row.append(color_dd)
        add_row.append(add_btn)
        inner.append(add_row)

        list_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        scroll = Gtk.ScrolledWindow(vexpand=True)
        scroll.set_child(list_box)
        inner.append(scroll)
        box.append(inner)
        win.set_content(box)

        def rebuild_list():
            self._clear_box(list_box)
            for p in self.snap.get("projects", []):
                if p.get("is_inbox"):
                    continue
                row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
                pid = int(p["id"])
                e = Gtk.Entry(text=p["name"], hexpand=True)
                cdd = Gtk.DropDown.new_from_strings([t for _, t in LABEL_COLORS])
                for idx, (k, _) in enumerate(LABEL_COLORS):
                    if k == p.get("color"):
                        cdd.set_selected(idx)
                        break
                sb = Gtk.Button(label="Save")
                db = Gtk.Button(icon_name="user-trash-symbolic", tooltip_text="Delete project (tasks move to Inbox)")
                db.add_css_class("destructive-action")

                def do_save(_b, _id=pid, _e=e, _c=cdd):
                    nm = _e.get_text().strip()
                    col = LABEL_COLORS[_c.get_selected()][0]
                    if not nm:
                        return

                    def w():
                        try:
                            self.client.request("PATCH", f"/api/projects/{_id}", {"name": nm, "color": col})
                            self._sync_bg()
                        except Exception:
                            self._enqueue("PATCH", f"/api/projects/{_id}", {"name": nm, "color": col})
                        GLib.idle_add(rebuild_list)

                    threading.Thread(target=w, daemon=True).start()

                def do_del(_b, _id=pid):
                    def w():
                        try:
                            self.client.request("DELETE", f"/api/projects/{_id}")
                            if self.active_nav == ("project", _id):
                                self.active_nav = ("view", "inbox")
                            self._sync_bg()
                        except urllib.error.HTTPError as he:
                            if he.code in (401, 403):
                                GLib.idle_add(self._show_toast, f"Delete denied (HTTP {he.code})")
                            else:
                                self._enqueue("DELETE", f"/api/projects/{_id}", None)
                        except Exception:
                            self._enqueue("DELETE", f"/api/projects/{_id}", None)
                        GLib.idle_add(rebuild_list)

                    threading.Thread(target=w, daemon=True).start()

                sb.connect("clicked", do_save)
                db.connect("clicked", do_del)
                row.append(e)
                row.append(cdd)
                row.append(sb)
                row.append(db)
                list_box.append(row)

        def on_add(*_):
            nm = new_entry.get_text().strip()
            if not nm:
                return
            col = LABEL_COLORS[color_dd.get_selected()][0]
            new_entry.set_text("")

            def w():
                try:
                    self.client.request("POST", "/api/projects", {"name": nm, "color": col})
                    self._sync_bg()
                except Exception:
                    self._enqueue("POST", "/api/projects", {"name": nm, "color": col})
                GLib.idle_add(rebuild_list)

            threading.Thread(target=w, daemon=True).start()

        add_btn.connect("clicked", on_add)
        new_entry.connect("activate", on_add)
        rebuild_list()
        win.present()

    def _open_manage_labels_dialog(self):
        win = Adw.Window(transient_for=self, modal=True, title="Manage Labels")
        self._bind_escape_close(win)
        win.set_default_size(460, 440)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        box.append(Adw.HeaderBar())

        inner = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        inner.set_margin_top(12)
        inner.set_margin_bottom(14)
        inner.set_margin_start(16)
        inner.set_margin_end(16)

        add_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        new_entry = Gtk.Entry(placeholder_text="New label name", hexpand=True)
        color_dd = Gtk.DropDown.new_from_strings([t for _, t in LABEL_COLORS])
        color_dd.set_selected(6)  # Blue
        add_btn = Gtk.Button(label="Add")
        add_btn.add_css_class("accent-btn")
        add_row.append(new_entry)
        add_row.append(color_dd)
        add_row.append(add_btn)
        inner.append(add_row)

        list_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        scroll = Gtk.ScrolledWindow(vexpand=True)
        scroll.set_child(list_box)
        inner.append(scroll)
        box.append(inner)
        win.set_content(box)

        def rebuild_list():
            self._clear_box(list_box)
            for l in self.snap.get("labels", []):
                row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
                lid = int(l["id"])
                e = Gtk.Entry(text=l["name"], hexpand=True)
                cdd = Gtk.DropDown.new_from_strings([t for _, t in LABEL_COLORS])
                for idx, (k, _) in enumerate(LABEL_COLORS):
                    if k == l.get("color"):
                        cdd.set_selected(idx)
                        break
                sb = Gtk.Button(label="Save")
                db = Gtk.Button(icon_name="user-trash-symbolic")
                db.add_css_class("destructive-action")

                def do_save(_b, _id=lid, _e=e, _c=cdd):
                    nm = _e.get_text().strip()
                    col = LABEL_COLORS[_c.get_selected()][0]
                    if not nm:
                        return

                    def w():
                        try:
                            self.client.request("PATCH", f"/api/labels/{_id}", {"name": nm, "color": col})
                            self._sync_bg()
                        except Exception:
                            self._enqueue("PATCH", f"/api/labels/{_id}", {"name": nm, "color": col})
                        GLib.idle_add(rebuild_list)

                    threading.Thread(target=w, daemon=True).start()

                def do_del(_b, _id=lid):
                    def w():
                        try:
                            self.client.request("DELETE", f"/api/labels/{_id}")
                            self._sync_bg()
                        except urllib.error.HTTPError as he:
                            if he.code in (401, 403):
                                GLib.idle_add(self._show_toast, f"Delete denied (HTTP {he.code})")
                            else:
                                self._enqueue("DELETE", f"/api/labels/{_id}", None)
                        except Exception:
                            self._enqueue("DELETE", f"/api/labels/{_id}", None)
                        GLib.idle_add(rebuild_list)

                    threading.Thread(target=w, daemon=True).start()

                sb.connect("clicked", do_save)
                db.connect("clicked", do_del)
                row.append(e)
                row.append(cdd)
                row.append(sb)
                row.append(db)
                list_box.append(row)

        def on_add(*_):
            nm = new_entry.get_text().strip()
            if not nm:
                return
            col = LABEL_COLORS[color_dd.get_selected()][0]
            new_entry.set_text("")

            def w():
                try:
                    self.client.request("POST", "/api/labels", {"name": nm, "color": col})
                    self._sync_bg()
                except Exception:
                    self._enqueue("POST", "/api/labels", {"name": nm, "color": col})
                GLib.idle_add(rebuild_list)

            threading.Thread(target=w, daemon=True).start()

        add_btn.connect("clicked", on_add)
        new_entry.connect("activate", on_add)
        rebuild_list()
        win.present()

    def _check_update_bg(self, callback=None):
        try:
            info = self.client.request("GET", "/api/app-version")
            remote = str((info or {}).get("linux_version") or "").strip()
            if remote and remote != APP_VERSION:
                self.available_update = remote
                msg = f"Update available: v{remote} (current v{APP_VERSION})"
            else:
                self.available_update = None
                msg = f"Up to date (v{APP_VERSION})"
        except Exception as e:
            msg = f"Update check failed: {e}"
        GLib.idle_add(self._render_status)
        if callback:
            GLib.idle_add(callback, msg)

    def _run_self_update(self, callback=None):
        self.update_btn.set_sensitive(False)
        self.update_label.set_text("Downloading update…")

        def worker():
            try:
                ok, info = self_update_from_server(self.cfg)
                if ok:
                    def restart():
                        os.execv(sys.executable, [sys.executable, os.path.realpath(sys.argv[0])])
                    GLib.idle_add(restart)
                else:
                    GLib.idle_add(self.update_btn.set_sensitive, True)
                    if callback:
                        GLib.idle_add(callback, f"Update failed: {info}")
            except Exception as e:
                GLib.idle_add(self.update_btn.set_sensitive, True)
                if callback:
                    GLib.idle_add(callback, f"Update failed: {e}")

        threading.Thread(target=worker, daemon=True).start()

    def _open_settings_dialog(self):
        win = Adw.Window(transient_for=self, modal=True, title=f"Settings · v{APP_VERSION}")
        self._bind_escape_close(win)
        win.set_default_size(440, 310)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        hdr = Adw.HeaderBar()
        save_btn = Gtk.Button(label="Save & Test")
        save_btn.add_css_class("accent-btn")
        hdr.pack_end(save_btn)
        box.append(hdr)

        form = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        form.set_margin_top(14)
        form.set_margin_bottom(16)
        form.set_margin_start(16)
        form.set_margin_end(16)

        url_e = Gtk.Entry(text=self.cfg.get("server_url", "http://127.0.0.1:8095"))
        key_e = Gtk.PasswordEntry()
        key_e.set_text(self.cfg.get("api_key", ""))
        theme_options = [("system", "System"), ("light", "Light"), ("dark", "Dark")]
        theme_dd = Gtk.DropDown.new_from_strings([lbl for _, lbl in theme_options])
        cur_theme = (self.cfg.get("theme") or "system").lower()
        theme_dd.set_selected(next((i for i, (k, _) in enumerate(theme_options) if k == cur_theme), 0))
        def _on_theme_changed(dd, _pspec):
            chosen = theme_options[dd.get_selected()][0]
            self.cfg["theme"] = chosen
            save_config(self.cfg)
            self._apply_theme(chosen)
        theme_dd.connect("notify::selected", _on_theme_changed)
        theme_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        theme_row.append(Gtk.Label(label="Theme", xalign=0, hexpand=True))
        theme_row.append(theme_dd)
        fb = Gtk.Label(label="", xalign=0, wrap=True)
        fb.add_css_class("muted-text")

        upd_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        chk_btn = Gtk.Button(label="Check Update")
        chk_btn.connect("clicked", lambda *_: (fb.set_text("Checking…"), threading.Thread(target=self._check_update_bg, args=(fb.set_text,), daemon=True).start()))
        now_btn = Gtk.Button(label="Update & Restart Now")
        now_btn.connect("clicked", lambda *_: (fb.set_text("Downloading update…"), self._run_self_update(fb.set_text)))
        upd_row.append(chk_btn)
        upd_row.append(now_btn)

        form.append(Gtk.Label(label="Server URL", xalign=0))
        form.append(url_e)
        form.append(Gtk.Label(label="API Key (optional)", xalign=0))
        form.append(key_e)
        form.append(theme_row)
        extras_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        cal_btn = Gtk.Button(label="📆 Copy Calendar .ics URL")
        def _copy_cal(*_):
            def w():
                try:
                    info = self.client.request("GET", "/api/calendar/token")
                    full_u = self.client._url(info["url"])
                    def _clip():
                        Gdk.Display.get_default().get_clipboard().set(full_u)
                        fb.set_text(f"Copied .ics feed URL: {full_u}")
                    GLib.idle_add(_clip)
                except Exception as e:
                    GLib.idle_add(fb.set_text, f"Calendar feed error: {e}")
            threading.Thread(target=w, daemon=True).start()
        cal_btn.connect("clicked", _copy_cal)
        extras_row.append(cal_btn)
        form.append(extras_row)
        form.append(upd_row)
        form.append(fb)
        box.append(form)
        win.set_content(box)

        def on_save(*_):
            new_url = url_e.get_text().strip().rstrip("/")
            new_key = key_e.get_text().strip()
            with self.sync_lock:
                server_changed = new_url != self.cfg.get("server_url", "").strip().rstrip("/")
                self.cfg["server_url"] = new_url
                self.cfg["api_key"] = new_key
                save_config(self.cfg)
                if server_changed:
                    # Keep other servers' pending ops quarantined by origin; only reset active view snapshot
                    self.snap = {"today": date.today().isoformat(), "projects": [], "labels": [], "tasks": []}
                    self.db.save_snapshot(self.snap)
            if server_changed:
                self._render_all()
            fb.set_text("Testing connection…")

            def w():
                try:
                    h = self.client.request("GET", "/health")
                    GLib.idle_add(fb.set_text, f"Connected ({h.get('app')} · {h.get('db')})")
                    self._sync_bg()
                except Exception as e:
                    GLib.idle_add(fb.set_text, f"Saved, unreachable: {e}")

            threading.Thread(target=w, daemon=True).start()

        save_btn.connect("clicked", on_save)
        win.present()

    # ---- Sync & SSE ----

    def _periodic_sync(self) -> bool:
        if self.db.pending_count() > 0 or not self.sse_live:
            self.trigger_sync()
        return True

    def trigger_sync(self):
        threading.Thread(target=self._sync_bg, daemon=True).start()

    def _sync_bg(self):
        if not self.sync_lock.acquire(blocking=False):
            self._resync_needed = True
            return
        try:
            while True:
                self._resync_needed = False
                cur_origin = self.cfg.get("server_url", "").strip().rstrip("/")
                for op_id, method, path, body_json, _ in self.db.pending_ops(origin=cur_origin):
                    try:
                        self.client.request(method, path, body_json if body_json else None)
                        self.db.remove_op(op_id)
                    except urllib.error.HTTPError as he:
                        if he.code == 404:
                            self.db.remove_op(op_id)
                        elif he.code in (401, 403) and method == "DELETE":
                            with self.db.lock, self.db._conn() as con:
                                con.execute("UPDATE pending_ops SET origin = 'quarantined:403' WHERE op_id = ?", (op_id,))
                        else:
                            # Preserve pending ops on 401/403/5xx so user never loses offline work
                            raise
                snap = self.client.request("GET", "/api/sync")
                if isinstance(snap, dict):
                    self.snap = snap
                    self.db.save_snapshot(snap)
                    self.status_text = ""
                if not self._resync_needed:
                    break
        except Exception as e:
            self.status_text = f"Offline ({e})"
        finally:
            self.sync_lock.release()
            GLib.idle_add(self._render_all)

    def _sse_loop(self):
        while not self._stop_event.is_set():
            try:
                req = urllib.request.Request(self.client._url("/api/events"), headers=self.client._headers())
                with self.client._opener.open(req, timeout=45) as resp:
                    self._sse_resp = resp
                    self.sse_live = True
                    GLib.idle_add(self._render_status)
                    cur_event = ""
                    while not self._stop_event.is_set():
                        raw_line = resp.readline()
                        if not raw_line:
                            break
                        line = raw_line.decode("utf-8", errors="ignore").strip()
                        if line.startswith("event:"):
                            cur_event = line[6:].strip()
                        elif line.startswith("data:"):
                            if cur_event == "sync":
                                self.trigger_sync()
                        elif not line:
                            cur_event = ""
            except Exception:
                pass
            finally:
                self._sse_resp = None
                self.sse_live = False
                GLib.idle_add(self._render_status)
            time.sleep(2)


class TodoLinuxApp(Adw.Application):
    def __init__(self):
        super().__init__(application_id=APP_ID, flags=Gio.ApplicationFlags.FLAGS_NONE)

    def do_activate(self):
        Adw.StyleManager.get_default().set_color_scheme(Adw.ColorScheme.FORCE_DARK)
        Gtk.Window.set_default_icon_name(APP_ID)
        win = self.props.active_window
        if not win:
            win = TodoWindow(self)
        win.present()


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] in ("--update", "update"):
        ok, info = self_update_from_server(load_config())
        if ok:
            print(f"Updated todo-app to v{info}")
            raise SystemExit(0)
        print(f"Update failed: {info}", file=sys.stderr)
        raise SystemExit(1)
    if len(sys.argv) > 1 and sys.argv[1] in ("--version", "-v"):
        print(f"todo-app {APP_VERSION}")
        raise SystemExit(0)
    app = TodoLinuxApp()
    raise SystemExit(app.run(sys.argv))
