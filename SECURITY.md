# Security Policy

**Bloodist** is maintained by Keith Ammon and Bloodist contributors as a free, MIT-licensed, self-hosted software project.

## Reporting a Vulnerability
Please report suspected security vulnerabilities privately via **GitHub Security Advisories**:
- https://github.com/repfigit/bloodist/security/advisories/new

For non-sensitive bugs or hardening suggestions, open a standard issue at https://github.com/repfigit/bloodist/issues.

> **Best-effort response:** Bloodist is an independent open-source project maintained on a best-effort basis. Any acknowledgment or fix timeline is a target, not a contractual SLA.

## Supported Versions
Security fixes are applied to the latest `main` branch and latest GitHub Release (`v0.4.x`).

## Architectural Security Notes for Self-Hosters
1. **Terminate TLS with a Mature Reverse Proxy:** Blood (`v0.0.30`) is an early pre-alpha language whose built-in TLS and cryptographic primitives are unaudited. Bind `todo-server` to `127.0.0.1` and terminate HTTPS via **Tailscale Serve**, **Caddy**, or **Nginx** rather than exposing the binary directly to the public internet.
2. **Protect `todo.db` and Token Environment Files:** All tasks, comments, calendar feed tokens, and outbound webhook signing secrets (`webhooks.secret`) are stored locally in `todo.db`. Keep `todo.db` and any bearer-token env files restricted to your user account (`chmod 600`). Webhook signing secrets are shown once on creation and masked in subsequent API responses.
3. **Use Scoped Tokens for AI Agents:** When connecting autonomous agents to `/mcp`, issue `TODO_AGENT_TOKEN` instead of `TODO_API_KEY` so agents cannot execute `DELETE`, `POST /api/undo`, `todo_delete`, `todo_undo`, webhook management, or calendar token endpoints.
4. **Browser Storage & Cookies:** The embedded Web UI sets **no cookies**, loads **no external fonts or analytics**, and stores only your optional bearer token and local 14-day star-banner preference in `localStorage`.
5. **Self-Update Integrity:** Linux, Windows, and Android self-updaters verify 64-hex SHA-256 digests published by `/api/app-version` before replacing binaries. Same-origin digest checks protect against transport corruption, assuming you trust your own self-hosted server origin.
