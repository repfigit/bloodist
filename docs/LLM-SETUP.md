# Bloodist — LLM / AI Agent Setup & Configuration Playbook

This guide is written specifically for AI coding agents (**OpenCode**, **Codex**, **Claude Code**, **Cursor**, **Hermes**, etc.) asked to install and configure **Bloodist** on a new machine.

---

## Agent Rules (Read Before Running Commands)
1. **Never commit secrets or private hostnames** (`TODO_API_KEY`, `TODO_AGENT_TOKEN`, `TODO_READONLY_TOKEN`, `TODOIST_TOKEN`, Tailscale FQDNs, or `todo.db`) to git. Keep them strictly in environment files or `systemd` unit overrides (`chmod 600`).
2. **Verify checksums** when downloading prebuilt release binaries (`SHA256SUMS.txt`).
3. **Prefer `TODO_AGENT_TOKEN` for AI MCP clients** — it allows read, add, update, complete, and comment while blocking destructive `DELETE`, `POST /api/undo`, `todo_delete`, `todo_undo`, webhooks, and calendar secret endpoints.
4. **Always verify live endpoints** (`/health`, `/api/app-version`, `/api/sync`, `/mcp`) before reporting success.

---

## Step 0: Gather Preferences From the User First
Ask the user these 4 short questions before editing system files:
1. **Install Method:** Prebuilt Linux `x86_64` release binary from GitHub Releases *(fastest, recommended)* OR build from source with the Blood compiler (`v0.0.30+`)?
2. **Network & HTTPS:** Localhost only (`http://127.0.0.1:8095`), private Tailscale HTTPS (`tailscale serve --bg --https=8095`), or public reverse proxy (Caddy/Nginx with domain)?
3. **Authentication:** Open on a private Tailscale tailnet, OR scoped bearer tokens (`TODO_API_KEY`, `TODO_AGENT_TOKEN`, `TODO_READONLY_TOKEN`)?
4. **Optional Extras:** Migrate existing Todoist tasks (`tools/import_todoist.py`), install native clients (Linux/Windows/macOS/Android/CLI), and/or configure daily SQLite backups?

---

## Step 1: Install the Server Binary

### Option A — Prebuilt Binary (Linux `x86_64`, Fastest)
```bash
INSTALL_DIR="${BLOODIST_DIR:-$HOME/bloodist}"
mkdir -p "$INSTALL_DIR/server"
cd "$INSTALL_DIR"

# Download latest release binary + checksums
gh release download --repo repfigit/bloodist \
  -p "bloodist-server-linux-x86_64" \
  -p "SHA256SUMS.txt" \
  -D "$INSTALL_DIR/server" --clobber

(cd "$INSTALL_DIR/server" && grep 'bloodist-server-linux-x86_64' SHA256SUMS.txt | sha256sum -c -)
mv "$INSTALL_DIR/server/bloodist-server-linux-x86_64" "$INSTALL_DIR/server/todo-server"
chmod 755 "$INSTALL_DIR/server/todo-server"
```
*(If `gh` is not installed, fetch from `https://github.com/repfigit/bloodist/releases/latest/download/bloodist-server-linux-x86_64` and `SHA256SUMS.txt` with `curl -fsSL`.)*

### Option B — Build From Source (Linux `x86_64`/`arm64` or macOS)
Requires `clang` + `lld` and Blood `v0.0.30+`:
```bash
if ! command -v blood >/dev/null 2>&1; then
  curl -fsSL https://blood-lang.org/install.sh | sh
fi
export PATH="$HOME/.blood/bin:$PATH"

git clone https://github.com/repfigit/bloodist.git "$HOME/bloodist"
cd "$HOME/bloodist/server"
blood pkg fetch
blood check && blood lint && blood test
blood build -o ./todo-server
```

---

## Step 2: Generate Optional Scoped Bearer Tokens
If the user chose token authentication, generate strong random tokens (do not print them into git-tracked files):
```bash
mkdir -p "$HOME/.config/bloodist"
umask 077
cat > "$HOME/.config/bloodist/env" <<EOF
TODO_API_KEY=$(openssl rand -hex 24)
TODO_AGENT_TOKEN=$(openssl rand -hex 24)
TODO_READONLY_TOKEN=$(openssl rand -hex 24)
EOF
chmod 600 "$HOME/.config/bloodist/env"
```

---

## Step 3: Configure Persistent Service (`systemd --user`) + HTTPS

Choose `PORT=18095` behind a reverse proxy (or `PORT=8095` if localhost-only) and set `TODO_PUBLIC_URL` to the user's real HTTPS origin so self-hosted installers auto-embed it:

```bash
INSTALL_DIR="${BLOODIST_DIR:-$HOME/bloodist}"
PUBLIC_URL="https://YOUR_HOST_OR_TAILNET:8095"  # replace with user's URL

mkdir -p "$HOME/.config/systemd/user"
cat > "$HOME/.config/systemd/user/todo-app.service" <<EOF
[Unit]
Description=Bloodist Server (Blood HTTP + SSE + MCP + bsqlite)
After=network-online.target

[Service]
Type=simple
WorkingDirectory=$INSTALL_DIR
Environment=HOST=127.0.0.1
Environment=PORT=18095
Environment=TODO_DB=$INSTALL_DIR/todo.db
Environment=TODO_PUBLIC_URL=$PUBLIC_URL
Environment=TODO_LINUX_DIR=$INSTALL_DIR/linux
Environment=TODO_APPLE_DIR=$INSTALL_DIR/apple
Environment=TODO_WINDOWS_DIR=$INSTALL_DIR/windows
Environment=TODO_CLI_PATH=$INSTALL_DIR/cli/todo
# Uncomment if using scoped bearer tokens:
# EnvironmentFile=%h/.config/bloodist/env
ExecStart=$INSTALL_DIR/server/todo-server
Restart=on-failure
RestartSec=2

[Install]
WantedBy=default.target
EOF

loginctl enable-linger "$USER" 2>/dev/null || true
systemctl --user daemon-reload
systemctl --user enable --now todo-app.service
```

### Enable HTTPS
- **Tailscale Serve (zero exposed public ports):**
  ```bash
  sudo tailscale serve --bg --https=8095 http://127.0.0.1:18095
  ```
  *(Note on `.ics` calendar feeds: on a private tailnet, local device apps like Apple Calendar, Thunderbird, GNOME Calendar, and Android ICSx5 can subscribe directly. Cloud calendars like **Google Calendar** and **Proton Calendar** fetch from cloud servers and require either a public Caddy/Nginx domain or a path-scoped Tailscale Funnel exposing only `/api/calendar/`: `sudo tailscale funnel --bg --https=8443 --set-path=/api/calendar http://127.0.0.1:18095/api/calendar`.)*
- **Caddy reverse proxy:**
  ```caddyfile
  todo.example.com {
      reverse_proxy 127.0.0.1:18095
  }
  ```

---

## Step 4: Post-Install Verification Checklist
Run these read-only checks against the running server (pass `-H "Authorization: Bearer $TODO_API_KEY"` if tokens are enabled):

```bash
BASE="http://127.0.0.1:18095"  # or $PUBLIC_URL

# 1. Health check (expect {"ok":true,"app":"bloodist","db":"bsqlite","sse":true,...})
curl -fsS "$BASE/health" && echo ""

# 2. Version & SHA-256 manifest
curl -fsS "$BASE/api/app-version" && echo ""

# 3. Sync snapshot
curl -fsS "$BASE/api/sync" | python3 -c 'import sys,json; d=json.load(sys.stdin); assert "tasks" in d and "projects" in d; print("SYNC_OK tasks=", len(d["tasks"]))'

# 4. MCP initialize (expect protocolVersion 2025-03-26 + tools/resources/prompts capabilities)
curl -fsS -X POST "$BASE/mcp" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize"}' | grep -q '"2025-03-26"' && echo "MCP_OK"
```

---

## Step 5: Connect AI Agents via MCP
Use `TODO_AGENT_TOKEN` (delete-protected) unless the user explicitly wants full delete/undo permissions for the agent.

### OpenCode (`~/.config/opencode/opencode.json`)
```json
{
  "mcp": {
    "bloodist": {
      "type": "remote",
      "url": "https://YOUR_HOST_OR_TAILNET:8095/mcp",
      "headers": {
        "Authorization": "Bearer YOUR_AGENT_TOKEN",
        "X-Bloodist-Actor": "opencode"
      }
    }
  }
}
```

### Generic Streamable HTTP MCP Client (Claude Code, Codex, Cursor)
- **URL:** `https://YOUR_HOST_OR_TAILNET:8095/mcp`
- **Transport:** Streamable HTTP (JSON-RPC 2.0)
- **Headers:** `Authorization: Bearer <TODO_AGENT_TOKEN>` (optional if open), `X-Bloodist-Actor: <agent-name>`
- **Available Tools (15):** `todo_list`, `todo_filter`, `todo_briefing`, `todo_activity`, `todo_undo`, `todo_get`, `todo_add`, `todo_update`, `todo_complete`, `todo_reopen`, `todo_delete`, `todo_comment`, `todo_projects`, `todo_sections`, `todo_labels`
- **Available Resources (4):** `bloodist://today`, `bloodist://inbox`, `bloodist://briefing`, `bloodist://activity`
- **Available Prompts (3):** `daily_review`, `triage_inbox`, `plan_week`

---

## Step 6: Optional Extras

### Install Native Clients From Your Running Server
- **Linux Desktop (GTK4 + Libadwaita):** `curl -fsSL "$PUBLIC_URL/download/linux/install.sh" | bash`
- **Windows (PowerShell):** `irm "$PUBLIC_URL/download/windows/install.ps1" | iex`
- **macOS:** `curl -fsSL "$PUBLIC_URL/download/macos/install.sh" | bash`
- **CLI:** `curl -fsSL "$PUBLIC_URL/download/cli/todo" -o ~/.local/bin/todo && chmod 755 ~/.local/bin/todo`
- **Android:** Download `$PUBLIC_URL/download/todo-app.apk` (or from GitHub Releases)
- **iPhone / iPad:** Open `apple/TodoApp.xcodeproj` in Xcode on macOS, pick your Apple ID under Signing & Capabilities, and Run.

### One-Time Todoist Migration
```bash
TODOIST_TOKEN="your_todoist_token" \
  python3 "$INSTALL_DIR/tools/import_todoist.py" --server "$PUBLIC_URL"
```
*(Add `--api-key "$TODO_API_KEY"` if auth is enabled. Safe to re-run — deduplicates by `external_id`.)*

### Crash-Consistent SQLite Backup
Always use SQLite's online backup API (never raw `cp` on an active WAL database):
```bash
python3 - "$INSTALL_DIR/todo.db" "/tmp/bloodist-backup.db" <<'PY'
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
