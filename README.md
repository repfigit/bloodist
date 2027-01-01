# Bloodist — Data-Sovereign, Self-Hosted Todoist Replacement

**Bloodist** is a fast, private, **data-sovereign** task manager you own end-to-end. All your projects, tasks, subtasks, labels, and comments live in a single standard **SQLite** database (`todo.db`) on hardware you control — with zero cloud accounts, zero subscriptions, zero telemetry, and native offline-first clients for **Web, Android, Windows, Linux, macOS, iPhone/iPad (iOS/iPadOS), CLI, and AI agents (MCP)**.

The backend is a single ~6 MB native binary written in [Blood](https://github.com/anomalyco/blood) (`pkg/http` + Server-Sent Events + pure-Blood `bsqlite`), idling at ~1.5 MB RAM.

> **Prebuilt binaries** for Windows (`Bloodist-windows-x86_64.exe`), macOS (`Bloodist-macos-universal.zip`), Android (`APK`), Linux GTK4, and the CLI are published on [GitHub Releases](https://github.com/repfigit/bloodist/releases) with SHA-256 checksums.
>
> **Installing with an AI coding agent?** Point OpenCode, Codex, Claude Code, or Cursor at [`llms.txt`](llms.txt) or [`docs/LLM-SETUP.md`](docs/LLM-SETUP.md):
> *"Read `https://raw.githubusercontent.com/repfigit/bloodist/main/docs/LLM-SETUP.md` and install + configure Bloodist on this machine."*

![Bloodist Web UI — Today view in dark mode with Quick-Add NLP, projects, labels, saved filters, and overdue tasks](docs/screenshots/web-today-dark.png)

<details>
<summary><strong>More screenshots</strong> (Kanban Board, Light Mode, Task Details, Mobile)</summary>

| Kanban Board (Dark Mode) | Upcoming View (Light Mode) |
|---|---|
| ![Bloodist Kanban Board](docs/screenshots/web-kanban-dark.png) | ![Bloodist Upcoming View in Light Mode](docs/screenshots/web-upcoming-light.png) |

| Task Details, Subtasks & Labels | Mobile Responsive Web UI |
|---|---|
| ![Bloodist Task Detail Modal](docs/screenshots/web-task-detail.png) | <img src="docs/screenshots/web-mobile.png" alt="Bloodist Mobile Web UI" width="260" /> |

</details>

## Platform Support

| Platform | Tech | Offline Sync | Live SSE | Self-Update | Distribution |
|---|---|---|---|---|---|
| **Server + Web UI** | Blood (`pkg/http` + `bsqlite`) | — | Yes | — | Single native binary |
| **Android** | Kotlin + Jetpack Compose + Room | Yes | Yes | In-app banner | GitHub Releases / `/download/todo-app.apk` |
| **Windows (10/11 x64)** | Rust (`eframe`/`egui`) | Yes | Yes | In-app banner | GitHub Releases / `/download/windows/install.ps1` |
| **Linux (Ubuntu & Omarchy)** | GTK4 + Libadwaita | Yes | Yes | In-app / `--update` | GitHub Releases / `/download/linux/install.sh` |
| **macOS (Apple Silicon + Intel)** | Universal SwiftUI (`MenuBarExtra`) | Yes | Yes | Re-run installer | GitHub Releases / `/download/macos/install.sh` |
| **iPhone & iPad (iOS 17+)** | Universal SwiftUI (`apple/TodoApp.xcodeproj`) | Yes | Yes | Xcode / TestFlight | Build & sign in Xcode |
| **CLI & AI Agents** | Python CLI + Streamable HTTP `/mcp` | — | Live writes | — | `/download/cli/todo` & `/mcp` |

---

## Key Features

### Task Management & Organization
- **Todoist-style Views:** **Inbox**, **Today** (Today tasks at the top, Overdue right below with one-click *Reschedule all to Today*), **Upcoming** (grouped by date), **All Open**, **Completed**, **Projects** (with **Sections** and **List / Kanban Board** toggle in Web UI), **Labels**, **Saved Filters**, and instant **Search**.
- **Rich Tasks:** Priority levels **`P1`–`P4`** (color-coded rings, type-refined `1..=4` in Blood), descriptions, **subtasks**, **comments**, **due dates**, **due times (`HH:MM`) & durations (`duration_mins`)**, **deadlines**, **labels**, **sections**, and **drag-to-reorder** (plus Kanban drag across sections).
- **Saved Filters & Boolean Filter Query DSL:** Create reusable saved filters or query `/api/tasks/filter?q=...` using boolean expressions (`today`, `overdue`, `upcoming`, `no date`, `has time`, `recurring`, `open`, `completed`, `7 days`, `p1`–`p4`, `#Project`, `@label`, `&`, `|`, `!`, `(...)`).
- **Live iCalendar Feed (`.ics`):** Revocable 192-bit secret calendar URL (`/api/calendar/<token>.ics`) emitting RFC 5545 `VCALENDAR` / `VEVENT` entries (all-day and timed with duration) for Apple Calendar, Google Calendar, and Thunderbird — safe to subscribe even when `TODO_API_KEY` is enabled, with one-click token rotation (`/api/calendar/token/rotate`).
- **Activity Log, Undo, Streaks & Export:** Immutable audit log (`GET /api/activity`) with actor attribution, one-click **Undo** (`POST /api/undo` / `Ctrl+Z` / `Cmd+Z` — reverses task create, update, recurring completion, and restores deleted tasks with comments, subtasks, labels, and `external_id`), completion streak stats (`GET /api/stats`), and full **JSON / Markdown export** (`GET /api/export?format=json|md`).
- **Calendar Date Pickers:** Native date pickers across every platform (`Gtk.Calendar` on Linux, Material 3 `DatePickerDialog` on Android, SwiftUI `DatePicker` on macOS/iOS, `egui` calendar on Windows, `<input type="date">` on Web) plus one-tap **Today / +1d / +1w / Clear** shortcuts.
- **Full Project & Label Management:** Create projects directly from the sidebar *or* inline from the New/Edit Task dialog, rename/recolor projects and labels, and safely delete projects (deleting a project automatically moves its tasks to **Inbox** — tasks are never lost; deleting all tasks leaves the project intact).
- **Inline Delete & Quick-Reschedule:** Delete or reschedule (`Today`, `+1d`, `+1w`) tasks directly from the list without opening a modal; press **`Esc`** to close any dialog across Web, Linux, Windows, and macOS.

### Natural-Language Quick-Add & Recurring Tasks
- **Quick-Add NLP:** Type naturally in the Quick-Add bar, CLI, or MCP tools:
  ```text
  Dentist tomorrow at 2:30pm for 45m p2 #Health @errands
  Pay rent tomorrow p1 #Finances @bills every month
  ```
  Recognizes `today`, `tomorrow`, `at 2:30pm` / `at 14:30` / `9am`, `for 45m` / `for 1h30m`, `next mon`..`sun`, `next week`, `p1`–`p4`, `#Project`, `@label`, and recurrence rules.
- **Smart Recurrence:** Pick a preset (**Every day**, **Every weekday**, **Every week**, **Every 2 weeks**, **Every month**, **Every year**) or enter custom rules like `every 3 days`, `every friday`, or `every 1st Mar`. Completing a recurring task automatically logs completion history and advances `due_date` instead of closing it.

### Real-Time, Delta & Offline-First Sync
- **Instant Live Sync & Delta Protocol:** Every mutation bumps a monotonic `sync_rev`, records tombstones on delete, supports `GET /api/sync?since_rev=N` delta sync and `Idempotency-Key` deduplication on task create/complete, and broadcasts over **Server-Sent Events (`/api/events`)**.
- **True Offline-First Native Clients:** Android (Room SQLite with non-destructive migrations), Linux (local SQLite), Windows (JSON cache + outbox), and Apple (atomic local cache) store a full local snapshot plus an **origin-bound FIFO mutation outbox** (`pending_ops`). Create, edit, complete, and delete tasks offline — changes replay strictly against their originating server, preserve offline-created task completions, and quarantine `401`/`403` denied deletes non-destructively.
- **Integrity-Checked Self-Updates:** `/api/app-version` publishes live SHA-256 digests (`linux_sha256`, `windows_sha256`, `macos_sha256`, `apk_sha256`) and the Linux, Windows, and Android self-updaters fail closed on missing or mismatched digests.

### Multi-Platform Native Clients (Self-Hosted Distribution)
- **Web UI:** Zero-dependency responsive dark-mode app embedded directly in the server binary (no Node build step) with token unlock modal, Kanban board, Saved Filters, Activity & Undo, Calendar `.ics`, Webhooks, and JSON/Markdown export.
- **Android (`android/`):** Native **Kotlin + Jetpack Compose (Material 3) + Room** app with a **Home-Screen Widget**, **due-task push reminders** (WorkManager), offline sync, and **one-tap SHA-256 verified in-app self-updates** directly from your server (`/api/app-version` + `/download/todo-app.apk`).
- **Linux (`linux/`):** Native **GTK4 + Libadwaita** desktop app (Ubuntu, Debian, Arch/Omarchy) with one-line self-hosted installer (`curl | bash`), Undo button, and **SHA-256 verified in-app / CLI self-updates** (`todo-app --update`).
- **Windows (`windows/`):** Single 5 MB standalone native Rust (`eframe`/`egui`) `.exe` with embedded icon, zero runtime dependencies (Windows 10/11), calendar date pickers, Undo, offline cache + origin-bound FIFO outbox, live SSE, **SHA-256 verified in-app self-updater**, and one-line PowerShell installer.
- **macOS, iPhone & iPad (`apple/`):** Zero-dependency universal **SwiftUI** app (`TARGETED_DEVICE_FAMILY = 1,2` for iPhone + iPad, plus universal `arm64 + x86_64` macOS) with a **macOS Menu Bar popover (`MenuBarExtra`)**, `⌘N` / `⌘R` shortcuts, swipe actions on iPhone/iPad, and a one-line macOS installer.
- **CLI (`cli/todo`):** Thin zero-dependency Python CLI with `--json` output, Filter DSL queries, daily briefing, undo, activity, stats, calendar token, and export.

### Built-In AI Agent Integration (MCP, Briefing & Webhooks)
- **Streamable HTTP MCP Server (`/mcp`):** Built directly into `todo-server` (JSON-RPC 2.0, protocol `2025-03-26`) — no extra daemon or port required:
  - **15 Typed Tools:** `todo_list`, `todo_filter`, `todo_briefing`, `todo_activity`, `todo_undo`, `todo_get`, `todo_add`, `todo_update`, `todo_complete`, `todo_reopen`, `todo_delete`, `todo_comment`, `todo_projects`, `todo_sections`, `todo_labels`.
  - **MCP Resources:** `bloodist://today`, `bloodist://inbox`, `bloodist://briefing`, `bloodist://activity`.
  - **MCP Prompts:** `daily_review`, `triage_inbox`, `plan_week` (with live workspace context embedded).
- **Scoped Bearer Tokens & Actor Attribution:** Constant-time token validation for full access (`TODO_API_KEY`), **delete-protected autonomous agents** (`TODO_AGENT_TOKEN` — can read, add, update, complete, and comment, while `DELETE`, `POST /api/undo`, `todo_delete`, `todo_undo`, webhooks, and calendar secret endpoints require full access), and **read-only** clients (`TODO_READONLY_TOKEN`). Optional `X-Bloodist-Actor` header tags audit entries (agent tokens are always constrained to `agent` / `agent:<name>`).
- **HMAC-SHA256 Outbound Webhooks (`/api/webhooks`):** Full-access-managed event webhooks signed with `X-Bloodist-Signature: sha256=<hex>` over `<timestamp_ms>.<body>`, bounded timeouts + 1 retry, and a strict destination policy (`https://` anywhere; cleartext `http://` restricted strictly to `localhost`, `127.0.0.1`, `[::1]`, `*.ts.net`, and RFC 6598 `100.64.0.0/10`, revalidated at delivery time).

### One-Time Todoist Migration
- **`tools/import_todoist.py`:** Idempotent importer using Todoist's unified API v1 (`projects`, `sections`, `labels`, `tasks`, due dates, recurrences, deadlines, descriptions, subtasks). Deduplicates by `external_id` so re-running never creates duplicates, and never saves your Todoist token to disk.

---

## Self-Hosting Setup Guide

### 1. Prerequisites
- Linux (`x86_64` or `arm64`) or Apple Silicon macOS
- **Clang 16+** and **lld** (on Ubuntu/Debian: `sudo apt install -y clang lld`)
- **Blood compiler** (`v0.0.30` or newer):
  ```sh
  curl -fsSL https://blood-lang.org/install.sh | sh
  export PATH="$HOME/.blood/bin:$PATH"
  ```

### 2. Clone, Test, and Build the Server
```sh
git clone https://github.com/repfigit/bloodist.git
cd bloodist/server

blood pkg fetch
blood check && blood lint && blood test
blood build -o ./todo-server
```

Run it locally to test:
```sh
HOST=127.0.0.1 PORT=8095 TODO_DB=../todo.db ./todo-server
```
Open **`http://127.0.0.1:8095`** in your browser.

### 3. Configuration Environment Variables

| Variable | Default | Purpose |
|---|---|---|
| `HOST` | `127.0.0.1` | Bind IPv4 address (`0.0.0.0` for all interfaces, `127.0.0.1` behind a reverse proxy) |
| `PORT` | `8090` | Listening TCP port |
| `TODO_DB` | `todo.db` | Path to the SQLite database file |
| `TODO_PUBLIC_URL` | *(empty)* | Your public/tailnet URL (e.g. `https://todo.example.com`). When set, `/download/linux/*`, `/download/macos/install.sh`, and `/download/cli/todo` automatically embed your server URL. |
| `TODO_API_KEY` | *(empty)* | Optional full-access bearer token for `/api/*` and `/mcp` |
| `TODO_AGENT_TOKEN` | *(empty)* | Optional agent-safe bearer token (allows read/add/update/complete/comment; blocks all deletes) |
| `TODO_READONLY_TOKEN` | *(empty)* | Optional read-only bearer token |
| `TODO_APK_PATH` | `android/app/build/outputs/apk/debug/app-debug.apk` | Path served at `/download/todo-app.apk` |
| `TODO_LINUX_DIR` | `linux` | Directory served at `/download/linux/*` |
| `TODO_APPLE_DIR` | `apple` | Directory served at `/download/macos/*` |
| `TODO_WINDOWS_DIR` | `windows` | Directory served at `/download/windows/*` |
| `TODO_CLI_PATH` | `cli/todo` | File served at `/download/cli/todo` |

> **Auth behavior:** If none of `TODO_API_KEY`, `TODO_AGENT_TOKEN`, or `TODO_READONLY_TOKEN` are set, the server runs open (convenient on a private Tailscale tailnet). As soon as any token is set, all `/api/*` and `/mcp` endpoints require a valid `Authorization: Bearer <token>` header (`?token=` is accepted exclusively on the browser SSE `/api/events` route; `/api/calendar/<token>.ics` authenticates via its revocable 192-bit feed token).

### 4. Run Permanently with `systemd --user` (Linux)

Create `~/.config/systemd/user/todo-app.service`:
```ini
[Unit]
Description=Todo App Server (Blood HTTP + SSE + MCP + bsqlite)
After=network-online.target

[Service]
Type=simple
WorkingDirectory=/path/to/todo-app
Environment=HOST=127.0.0.1
Environment=PORT=18095
Environment=TODO_DB=/path/to/todo-app/todo.db
Environment=TODO_PUBLIC_URL=https://todo.your-tailnet.ts.net:8095
Environment=TODO_APK_PATH=/path/to/todo-app/android/app/build/outputs/apk/debug/app-debug.apk
Environment=TODO_LINUX_DIR=/path/to/todo-app/linux
Environment=TODO_APPLE_DIR=/path/to/bloodist/apple
Environment=TODO_WINDOWS_DIR=/path/to/bloodist/windows
Environment=TODO_CLI_PATH=/path/to/bloodist/cli/todo
# Optional scoped tokens:
# Environment=TODO_API_KEY=your-full-secret
# Environment=TODO_AGENT_TOKEN=your-agent-secret
# Environment=TODO_READONLY_TOKEN=your-readonly-secret
ExecStart=/path/to/todo-app/server/todo-server
Restart=on-failure
RestartSec=2

[Install]
WantedBy=default.target
```

Enable auto-start on boot:
```sh
loginctl enable-linger "$USER"
systemctl --user daemon-reload
systemctl --user enable --now todo-app.service
systemctl --user status todo-app.service
```

### 5. Enable HTTPS

#### Option A: Private Tailnet via Tailscale Serve (Recommended)
Zero exposed public ports, automatic valid TLS certificates, WireGuard encryption end-to-end:
```sh
sudo tailscale serve --bg --https=8095 http://127.0.0.1:18095
```
If your tailnet uses strict ACLs/grants, allow TCP port `8095` from your desktop/laptop/mobile tags to your server.

#### Option B: Reverse Proxy with Caddy or Nginx
Point Caddy at `127.0.0.1:18095` (Caddy automatically provisions Let's Encrypt TLS and streams SSE without extra config):
```caddyfile
todo.example.com {
    reverse_proxy 127.0.0.1:18095
}
```
*(If using Nginx, add `proxy_buffering off;` and `proxy_read_timeout 3600s;` on `/api/events` so SSE frames flush immediately.)*

#### Subscribing to the Live `.ics` Calendar Feed (Tailnet vs. Cloud Calendars)
- **Private Tailnet (`tailscale serve`):** Works directly with **local calendar apps on your Tailscale-connected devices** — **Apple Calendar** (macOS/iOS), **Thunderbird / GNOME Calendar / Evolution** (Linux), **ICSx5** (Android), and **Outlook / Thunderbird** (Windows). Your task titles never leave your tailnet.
- **Cloud Calendars (Google Calendar, Proton Calendar):** Because Google and Proton fetch `.ics` URLs from their own cloud servers, they cannot reach a private `*.ts.net` tailnet address. To subscribe from Google or Proton Calendar, either serve Bloodist behind a public domain (Option B) **or** expose **only** the `/api/calendar/` path via a path-scoped **Tailscale Funnel** (keeping `/`, `/api/*`, and `/mcp` 100% private on your tailnet):
  ```sh
  sudo tailscale funnel --bg --https=8443 --set-path=/api/calendar http://127.0.0.1:18095/api/calendar
  ```
  Then subscribe using `https://<your-node>.ts.net:8443/api/calendar/<token>.ics` (protected by the 192-bit revocable secret token; rotate anytime from **Calendar Feed (.ics)** in the Web UI or `todo calendar --rotate`).

---

## Importing Your Existing Todoist Data

Your Todoist API token is only passed via an environment variable and is never stored by the server:
```sh
TODOIST_TOKEN="your_todoist_api_token" \
  python3 tools/import_todoist.py --server https://todo.example.com
```
If `TODO_API_KEY` is enabled on your server, pass `--api-key "$TODO_API_KEY"`. Re-running updates items in place by `external_id` without creating duplicates.

---

## Data Sovereignty & Backups

All state lives in a single standard SQLite file (`todo.db`). To take a crash-consistent snapshot safe under active WAL writes (e.g., before `restic`, `borg`, or `rsync`):

```sh
python3 - /path/to/todo-app/todo.db /var/tmp/todo-backup.db <<'PY'
import sqlite3, sys
src = sqlite3.connect(f"file:{sys.argv[1]}?mode=ro", uri=True, timeout=30)
dst = sqlite3.connect(sys.argv[2])
try:
    src.backup(dst)
finally:
    dst.close()
    src.close()
chk = sqlite3.connect(f"file:{sys.argv[2]}?mode=ro", uri=True)
assert chk.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
chk.close()
PY
```

---

## Building & Installing Native Clients

Replace `https://todo.example.com` below with your own `TODO_PUBLIC_URL`.

### Linux Desktop (Ubuntu, Debian, Arch / Omarchy)
Install GTK4 + Libadwaita Python bindings once:
- **Ubuntu / Debian:** `sudo apt update && sudo apt install -y python3-gi gir1.2-gtk-4.0 gir1.2-adw-1`
- **Arch / Omarchy:** `sudo pacman -S --needed python-gobject gtk4 libadwaita`

Install directly from your server (self-updating, no git clone required):
```sh
curl -fsSL https://todo.example.com/download/linux/install.sh | bash
```
Update later via the in-app banner, **Settings → Update & Restart**, or `todo-app --update`.

### Android APK
Requires **JDK 17+**, **Android SDK (API 35)**, and **Gradle 8.11+**:
```sh
cd android
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
gradle assembleDebug --no-daemon
```
The compiled APK lands at `android/app/build/outputs/apk/debug/app-debug.apk` and is automatically served at `https://todo.example.com/download/todo-app.apk`. Install it on your phone, open **Settings**, and enter your server URL. Future builds with an incremented `versionCode` appear as an in-app one-tap update banner.

### Windows (Windows 10 / 11 `x86_64`)
One-line PowerShell installer directly from your server (downloads standalone `Todo.exe`, saves default server URL, creates Start Menu shortcut):
```powershell
irm https://todo.example.com/download/windows/install.ps1 | iex
```
Or build `Todo.exe` yourself (natively on Windows with Rust, or cross-compiled from Linux with MinGW-w64):
```sh
cd windows
cargo build --release --target x86_64-pc-windows-gnu
cp target/x86_64-pc-windows-gnu/release/Todo.exe dist/Todo.exe
```

### macOS, iPhone & iPad (Universal SwiftUI)
Requires **Xcode 16+** on macOS (`apple/TodoApp.xcodeproj` targets macOS 14+ and **iPhone + iPad iOS 17+**):
```sh
cd apple
./build.sh macos     # builds universal (arm64 + x86_64) Todo.app
./build.sh ios       # builds iPhone & iPad (arm64) Todo.app
```
To serve macOS installs from your server, zip `Todo.app` into `apple/dist/Todo-macos.zip`:
```sh
ditto -c -k --keepParent apple/build/macos/Build/Products/Release/Todo.app apple/dist/Todo-macos.zip
```
Then install on any Mac with:
```sh
curl -fsSL https://todo.example.com/download/macos/install.sh | bash
```
For physical **iPhones and iPads**, open `apple/TodoApp.xcodeproj` in Xcode on a Mac, select your Apple ID under **Signing & Capabilities**, connect your iPhone/iPad, and click **Run** (Apple requires a signed provisioning profile for physical iOS devices; free Apple IDs work for personal installs, or use TestFlight with an Apple Developer account).

### `todo` CLI
Install on any machine with Python 3:
```sh
curl -fsSL https://todo.example.com/download/cli/todo -o ~/.local/bin/todo && chmod 755 ~/.local/bin/todo
```
Usage:
```sh
todo today
todo add "Dentist tomorrow at 2:30pm for 45m p2 #Health @errands"
todo filter "(today | overdue) & p1"
todo briefing
todo done 42
todo undo
todo reschedule 42 +3d
todo comment 42 "Confirmation #ABC123"
todo stats
todo activity --limit 15
todo calendar
todo export --format md > tasks.md
todo projects --json
```

---

## Connecting AI Agents (MCP)

Point any Streamable HTTP MCP client (**OpenCode**, **Claude Code**, **Codex**, **Cursor**, **Hermes/OpenBot**) at `https://todo.example.com/mcp`:

```json
{
  "mcp": {
    "todo": {
      "type": "remote",
      "url": "https://todo.example.com/mcp",
      "headers": {
        "Authorization": "Bearer YOUR_AGENT_TOKEN"
      }
    }
  }
}
```
*(Omit `headers` if running without bearer tokens on a private tailnet.)*

---

## Repository Structure

```text
bloodist/
├── server/          # Blood HTTP/SSE/MCP server, SQLite store, Filter DSL, .ics calendar, HMAC webhooks, embedded Web UI, pkg/verify proofs
├── android/         # Native Kotlin + Jetpack Compose + Room Android app (widget, reminders, SHA-256 updater)
├── apple/           # Universal SwiftUI macOS + iPhone/iPad (iOS/iPadOS) Xcode project + macOS installer
├── windows/         # Standalone native Windows x86_64 Rust (egui) app + PowerShell installer + SHA-256 updater
├── linux/           # Native GTK4 + Libadwaita Linux desktop app + SHA-256 self-updating installer
├── cli/             # Thin zero-dependency Python CLI (`todo`)
├── tools/           # Todoist API v1 importer (`import_todoist.py`)
├── docs/            # Agent install playbook (`LLM-SETUP.md`), roadmap (`ROADMAP.md`), peer-audit tracker (`AUDIT-TRACKER.md`)
├── .github/         # GitHub Actions CI workflow (privacy gate, Python, Windows Rust, Android Kotlin)
├── llms.txt         # Machine-readable LLM entrypoint & endpoint index
└── LICENSE          # MIT
```

## Privacy & Zero Telemetry

Bloodist runs 100% on hardware you control with **zero cloud accounts, zero tracking cookies, zero external font CDNs, and zero analytics or telemetry**. The embedded Web UI uses browser `localStorage` only to remember your optional bearer token and your local dismissal choice for the optional 14-day GitHub star banner. See [SECURITY.md](SECURITY.md) for deployment security guidance.

## Trademarks & Non-Affiliation

Bloodist is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by** Doist Inc. (Todoist), Anomaly (Blood), or Tailscale Inc. All third-party product names, logos, and trademarks are the property of their respective owners and are referenced solely for compatibility and interoperability.

## License

MIT — see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
