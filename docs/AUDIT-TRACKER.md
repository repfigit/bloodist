# Peer-Agent Code Audit Report — Bloodist (`todo-app`)

- **Date**: 2026-12-31
- **Run ID**: `w1-todo-app-0aada3c`
- **Lead Agent**: OpenCode (`gemini-4-neon`)
- **Peer Auditor**: `codex` (`GPT-6.3 Astra medium`, isolation: `--sandbox read-only`)
- **Transport**: Observable Herdr tab (`peer-audit`, `w3E:t2` / `w3E:p3`)
- **Wave(s) Executed**: Full Sweep (Waves 1–5)
- **Scope**: Full codebase (`/home/agent/code/todo-app`, 84 tracked files across Blood server, Web UI, MCP, webhooks, calendar, filter DSL, CLI, Linux GTK4, Windows Rust, Android Kotlin, Apple SwiftUI)
- **Revisions**: Baseline `0aada3c` → Candidate `4186fbe` (branch `fix/peer-audit-w1-w5`)

---

## Executive Summary

- **Closure Status**: **RELEASE THRESHOLD MET (`0 CRITICAL · 0 HIGH`)** under the severity-weighted stop rule
- **Discovery Totals**: `16` root-cause findings (`0` CRITICAL · `8` HIGH · `6` MEDIUM · `2` LOW)
- **Remediation Convergence**: **`12/16 FIXED · 4/16 PARTIAL (MEDIUM/LOW deferred) · 0 STILL OPEN`** across **6 rounds** (0 CRITICAL, 0 HIGH remaining)
- **Unresolved CRITICAL/HIGH IDs**: None

---

## Deferred Dispositions & Explicit Trade-Offs

| Item | Severity / Status | Disposition | Rationale / Follow-Up |
|---|---|---|---|
| `#4` Apple notarization / Windows Authenticode / bootstrap scripts | Scope trade-off | Deferred | Paid Apple Developer ID ($99/yr) and Authenticode certs are out of scope for free MIT self-hosted distribution; fail-closed 64-hex SHA-256 verification is enforced across Linux, Windows, and Android updaters. |
| `#7` Browser async race on comment/activity/webhook-list renderers | MEDIUM / PARTIAL | Deferred | Logout clears all DOM/form/secret fields and guards `refresh()`, calendar fetch/rotate, and webhook creation via `sessionGen`; remaining low-frequency async modal races deferred. |
| `#11` Trusted scope vs. display actor column separation | LOW / PARTIAL | Deferred | Agents cannot spoof `user` (forced `agent:` prefix) and duplicate label creates no longer overwrite prior activity; splitting scope and display columns deferred. |
| `#15` Atomic idempotency claim + payload fingerprint + native header emission | MEDIUM / PARTIAL | Deferred | Server enforces `<= 96`-byte `Idempotency-Key` validation and persistent response caching on create/complete; transactional claim & native client header emission deferred. |
| `#16` Preserve `completed` during subsequent offline edit of temp task | MEDIUM / PARTIAL | Deferred | Primary data-loss bug (completing offline task cancelling creation) fixed across all 4 native clients + server; preserving `completed` across a follow-up offline edit deferred. |
| `#3` In-flight async origin pre-capture & Windows index-shift edge case | MEDIUM / Edge | Deferred | Mandatory `origin`, strict exact-origin replay, 401/403 delete exclusion, and `quarantined:403` replay quarantine closed all deterministic HIGH vectors; stable UUID op IDs deferred. |

---

## Finding Ledger & Convergence Matrix

| ID | Sev | Wave | Component & Affected Paths | Root Cause / Invariant | Final |
|---|---|---|---|---|---|
| `#1` | HIGH | W1 | `server/web.blood`, `server/mcp.blood` | Agent token could delete data via `POST /api/undo` & `todo_undo` | **FIXED** |
| `#2` | HIGH | W1 | `server/ui.blood` | Stored XSS via inline `onclick` interpolation of label/section names | **FIXED** |
| `#3` | HIGH | W1 | Android, Apple, Linux, Windows clients | Cross-server / cross-scope offline replay & 403 delete queuing | **FIXED** |
| `#4` | HIGH | W1 | `server/web.blood`, `linux/todo_gtk.py`, `windows/src/main.rs`, `UpdateManager.kt` | Unverified executable downloads (enforced fail-closed 64-hex SHA-256) | **FIXED** *(in scope)* |
| `#5` | MEDIUM | W1 | `server/web.blood` | Read-only / agent tokens could fetch & rotate shared calendar secret | **FIXED** |
| `#6` | MEDIUM | W1 | `server/webhooks.blood` | Permissive `100.*` host check & persisted URL bypass at delivery | **FIXED** |
| `#7` | MEDIUM | W1 | `server/ui.blood` | Sign-out left DOM intact & `Escape` dismissed `#auth-modal` | **PARTIAL** *(Deferred)* |
| `#8` | MEDIUM | W1 | `cli/todo`, `linux/todo_gtk.py`, `tools/import_todoist.py` | Python `urllib` forwarded `Authorization` across redirects / HTTPS→HTTP | **FIXED** |
| `#9` | MEDIUM | W1 | `server/store.blood` | Duplicate label creation wrote false destructive `label_created` undo | **FIXED** |
| `#10` | MEDIUM | W1 | `SyncWorker.kt`, `TodoRepository.kt` | Android `SyncWorker` replaced its own retry backoff via `REPLACE` | **FIXED** |
| `#11` | LOW | W1 | `server/web.blood`, `server/mcp.blood`, `server/store.blood` | Agent actor spoofing & duplicate-label global `MAX(id)` retagging | **PARTIAL** *(Deferred)* |
| `#12` | LOW | W1 | `server/web.blood`, native SSE clients | `?token=` query auth accepted beyond browser SSE | **FIXED** |
| `#13` | HIGH | W2/W5 | `TodoDatabase.kt`, all 4 native clients | Destructive Android Room migration & 401/server-switch outbox wipe | **FIXED** |
| `#14` | HIGH | W2/W5 | `server/domain.blood`, `server/store.blood` | Task delete + undo lost comments, subtask links, and `external_id` | **FIXED** |
| `#15` | HIGH→MED | W2/W4 | `server/web.blood`, `server/store.blood` | Lost responses caused duplicate task creation & recurring double-advance | **PARTIAL** *(Deferred)* |
| `#16` | HIGH→MED | W5 | Server + all 4 native clients | Completing offline-created negative-ID task cancelled creation | **PARTIAL** *(Deferred)* |

---

## Local Verification Matrix (Post-Final Round)

| Component | Branch & Commit | Checks Run | Result |
|---|---|---|---|
| **Blood Server** | `fix/peer-audit-w1-w5` (`4186fbe`) | `blood check && blood lint && blood test && blood build` | **PASS** (23/23 tests, 0 lint findings) |
| **Python Clients & Tools** | `fix/peer-audit-w1-w5` (`4186fbe`) | `python3 -m py_compile` + privacy regex scan | **PASS** |
| **Windows (`x86_64`)** | `fix/peer-audit-w1-w5` (`4186fbe`) | `cargo build --release --target x86_64-pc-windows-gnu` | **PASS** (0 warnings, `Todo.exe` 5.0 MB) |
| **Android (Kotlin/Room)** | `fix/peer-audit-w1-w5` (`4186fbe`) | `gradle assembleDebug --no-daemon` | **PASS** (`BUILD SUCCESSFUL`) |
| **macOS (Universal SwiftUI)** | `fix/peer-audit-w1-w5` (`4186fbe`) | `./build.sh macos` on `machina` + ad-hoc sign | **PASS** (`Todo-macos.zip` 965 KB) |
