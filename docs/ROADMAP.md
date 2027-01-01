# Bloodist — Audit, 100x Vision & Upgrade Roadmap

> Status: All 4 Sprints + Phase 5 Isolated Sandbox Simulation Complete (awaiting Sprint 4 commit gate).

## Phase 1: Codebase Audit

### What Works End-to-End Today
- **Blood Server (`server/`, ~3,600 LOC):** Single ~6 MB native binary (`pkg/http` + SSE + pure-Blood `bsqlite`), ~1.5 MB RSS, `systemd --user` managed behind Tailscale HTTPS (`https://...`), 5/5 passing tests, 0 lint findings.
- **Core Todoist Workflow:** Projects, labels, tasks, subtasks, comments, P1–P4 refined priorities, due dates (`YYYY-MM-DD`), deadlines, NLP quick-add, recurring dates (`recurrence.blood`), drag-to-reorder, and idempotent Todoist API v1 importer (`tools/import_todoist.py`).
- **Multi-Platform Clients (~10k LOC total):** Embedded Web UI (`ui.blood`), Android Compose/Room APK (widget, WorkManager reminders, in-app updater), Linux GTK4/Libadwaita (`todo_gtk.py` + `--update`), macOS/iOS universal SwiftUI (`MenuBarExtra`), standalone Windows `Todo.exe` (Rust/egui), and `cli/todo`.
- **AI Agent Interface:** Built-in Streamable HTTP `/mcp` (10 tools) + optional scoped bearer tokens (`TODO_API_KEY`, `TODO_AGENT_TOKEN`, `TODO_READONLY_TOKEN`).
- **Backups:** WAL-safe SQLite snapshot + SHA-256 manifest in `geekom-backup.sh` with dry-run verified `geekom-restore.sh`.

### What Is Mocked, Fragile, Process-Local, or Unfinished
| Area | Finding | Impact |
|---|---|---|
| **Web UI Auth** | `server/ui.blood` sends no `Authorization` header and has no unlock/login screen. | Enabling `TODO_API_KEY` breaks the Web UI with `401 Unauthorized`. |
| **Auth Crypto** | Token matching in `server/web.blood` uses plain `==` instead of constant-time comparison. | Minor timing side-channel on token validation. |
| **Sync Protocol** | `/api/sync` always transfers the full DB snapshot; offline clients replay blind `POST`/`PATCH` without `rev` / conflict detection or tombstones. | Bandwidth scales O(N) per event; concurrent offline edits silently overwrite; offline subtasks under unsynced parents fail. |
| **Sections (Unwired)** | `sections` table and REST routes exist in `store.blood` / `web.blood`, but zero UIs render or manage sections. | Dead backend surface; no Kanban / section grouping. |
| **Time & Calendar** | Tasks store date-only `YYYY-MM-DD` (no `due_time` or `duration_mins`), and there is no `.ics` calendar feed. | Can't time-block, schedule exact-time reminders, or subscribe from Apple/Google Calendar. |
| **History & Undo** | Completing a recurring task overwrites `due_date` without logging history; deletes are immediate and irreversible. | No streaks/review stats and no Undo for human or autonomous agent mistakes. |
| **Test & CI Coverage** | Only 5 server tests; `verify` is in `test_deps` with 0 model checks; 0 property tests (`std.Tape`); no `.github/workflows` CI. | Regressions in recurrence, NLP, sync, or client builds aren't caught automatically. |
| **5x Client Drift** | Filtering, search, and UI views are duplicated across Web, Linux, Windows, Android, and Apple. | High maintenance cost for every feature added. |

### Ranked High-Leverage Improvements
1. **Fix Web UI Auth + Monotonic Sync Log (`sync_rev`) + Activity/Undo Log** — unlocks safe auth everywhere, instant Undo/rollback for humans & agents, delta sync, and completion history.
2. **Due Times (`HH:MM`), Durations, Saved Filter DSL, Project Sections/Kanban & Live `.ics` Calendar Feed** — closes the last major Todoist power-user gaps.
3. **Agent-Native 100x (`/mcp` Resources/Prompts, Actor Attribution, Daily Briefing, Outbound Webhooks)** — turns Bloodist into an auditable execution hub for OpenCode/OpenBot/Claude/Codex.
4. **Formal Verification (`pkg/verify`), Property Tests (`std.Tape`), GitHub Actions CI & Native Client v0.4.0 Parity** — raises engineering rigor to match the ambition.

---

## Phase 2: 100x Vision & Roadmap

### Limiting Assumptions vs. 100x Reframes
| 1x Limiting Assumption | 100x Reframe |
|---|---|
| A self-hosted Todoist CRUD clone | **A Local-First, Agent-Native Personal Execution Engine** — unified human + AI task OS with full auditability, undo, and calendar interop. |
| Full-snapshot LWW sync on every SSE ping | **Monotonic Revision Log (`sync_rev` + tombstones + `since_rev` delta sync + `activity_log` + `/api/undo`)** — tiny deltas, completion streaks, and one-click rollback of human or agent edits. |
| Date-only flat lists | **Time-Aware Scheduling (`due_time`, `duration_mins`) + Live `.ics` Feed + Saved Filter Query DSL + Project Sections / Kanban Board**. |
| MCP as thin CRUD wrapper | **Audited Agent Collaboration** — `actor` attribution, MCP Resources (`bloodist://today`, `bloodist://briefing`), MCP Prompts (`daily_review`, `triage_inbox`), `todo_undo`, and HMAC-signed outbound webhooks. |
| 5 manual unit tests & no CI | **Verified Core** — `pkg/verify` BFS state-machine proof, `std.Tape` property fuzzing on NLP/recurrence/filters, and automated GitHub Actions CI. |

### Sprint Execution Plan

#### Sprint 1: Auth Hardening, Activity/Undo Log, Delta Sync & Verification Core
- **Deliverables:**
  - Web UI token unlock modal + `Authorization: Bearer` / SSE `?token=` support + constant-time token compare (`std.Redacted` / constant-time helper).
  - Monotonic `sync_rev` counter, `tombstones` table, `GET /api/sync?since_rev=N` delta response (keeping full snapshot compatible), and `GET /api/export` (JSON + Markdown).
  - Immutable `activity_log` (`id`, `rev`, `actor`, `entity`, `entity_id`, `action`, `before_json`, `after_json`, `created_at`) + `POST /api/undo` + `GET /api/activity` + completion streak tracking for recurring tasks.
  - `pkg/verify` finite-state model checking (`model_tests.blood`) + `std.Tape` property tests for recurrence, NLP quick-add, and sync-log invariants.
- **Exit Proof:** `blood check && blood lint && blood test` (15+ tests incl. `verify.Proof.Proved` + property tests); live test with `TODO_API_KEY` enabled in Web UI; delta sync & Undo verified end-to-end.

#### Sprint 2: Power Productivity — Due Times, Filter DSL, Sections/Kanban & Live `.ics` Feed
- **Deliverables:**
  - `due_time` (`HH:MM`) & `duration_mins` columns + NLP time/duration parser (`"Dentist tomorrow at 2:30pm for 45m"`).
  - Saved Filters (`filters` table + Blood boolean query engine: `today`, `overdue`, `no date`, `7 days`, `p1..p4`, `#Project`, `@label`, `&`, `|`, `!`).
  - Wire Project **Sections** + **List / Kanban Board** toggle in Web UI (drag tasks across sections).
  - **Live iCalendar feed (`GET /api/calendar.ics`)** (RFC 5545 `VEVENT`/`VTODO` for Apple/Google/Thunderbird Calendar).
- **Exit Proof:** Filter DSL unit & property tests; `.ics` output validation test; Web UI Kanban + due-time + saved filter flow verified in headless Chrome.

#### Sprint 3: Agent-Native 100x — MCP Resources/Prompts, Daily Briefing, Attribution & Webhooks
- **Deliverables:**
  - Upgrade `/mcp` with **Resources** (`bloodist://today`, `bloodist://inbox`, `bloodist://briefing`, `bloodist://activity`), **Prompts** (`daily_review`, `triage_inbox`, `plan_week`), and new tools (`todo_undo`, `todo_filter`, `todo_activity`, `todo_briefing`, `todo_sections`).
  - Actor attribution (`X-Bloodist-Actor` header + token scope tagging) recorded on every `activity_log` entry + Web UI **Activity & Undo drawer**.
  - **Outbound Webhooks** (`webhooks` table + CRUD API + HMAC-SHA256 signed event delivery on task create/update/complete/delete, with SSRF/loopback safety policy).
- **Exit Proof:** End-to-end MCP resource/prompt/undo integration tests + webhook delivery & HMAC verification test against a local test receiver.

#### Sprint 4: Native Client v0.4.0 Rollout, CI Pipeline & Isolated Sandbox Simulation
- **Deliverables:**
  - Roll out Due Time, Saved Filters, Sections, Activity/Undo, and `since_rev` delta sync to **Linux GTK4**, **Windows**, **Android**, and **macOS/iOS** (`v0.4.0` release).
  - Add `.github/workflows/ci.yml` covering Blood server (`check`/`lint`/`test`), Linux Python check, Windows Rust cross-check, and Android Kotlin compile.
  - Run **Phase 5 Isolated End-to-End Sandbox Simulation** across all happy paths, failure/rollback paths, auth scopes, delta sync, `.ics`, MCP, and backup/restore.
- **Exit Proof:** All 4 native clients rebuilt (`v0.4.0`), CI workflow green, isolated sandbox simulation passes with 0 defects, and `loop_check.py --roadmap docs/ROADMAP.md --repo .` passes clean.

---

## Phase 3: Locked Decisions
1. **Sprint Scope:** Full 4-Sprint 100x Plan (`Sprint 1` → `Sprint 4`, including Phase 5 isolated sandbox simulation).
2. **Calendar Feed (`.ics`) Auth:** Dedicated revocable secret feed URL (`/api/calendar/<feed_token>.ics`) so Apple/Google/Thunderbird Calendar apps can subscribe safely even when `TODO_API_KEY` is enabled.
3. **Client Rollout Strategy:** Ship new features to Server + Web UI first in Sprints 1–3, then roll them out to Linux GTK4, Windows, Android, and macOS/iOS together in Sprint 4 as `v0.4.0`.
4. **Outbound Webhooks Policy:** Allow Tailnet/localhost targets AND HTTPS external URLs, signed with per-webhook HMAC-SHA256 secrets and bounded timeouts/retries.

### Sprint Progress
- [x] **Sprint 1:** Auth Hardening, Activity/Undo Log, Delta Sync & Verification Core *(committed `76edf50`)*
- [x] **Sprint 2:** Power Productivity — Due Times, Filter DSL, Sections/Kanban & Live `.ics` Feed *(committed `f0736de`)*
- [x] **Sprint 3:** Agent-Native 100x — MCP Resources/Prompts, Daily Briefing, Attribution & Webhooks *(committed `4cc9f21`)*
- [x] **Sprint 4:** Native Client `v0.4.0` Rollout, CI Pipeline & Isolated Sandbox Simulation *(complete, awaiting commit gate)*
