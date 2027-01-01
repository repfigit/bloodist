# Bloodist — Legal & Compliance Checklist (Post-Build)

> **Not Legal Advice:** This document is a pragmatic engineering and operational compliance tracker grounded in the Bloodist codebase (`v0.4.3`). It is **not legal advice**. Consult qualified intellectual-property and privacy counsel before commercializing, offering a hosted SaaS tier, or entering enterprise contracts.

## 1. 20-Point Audit Summary (Self-Hosted MIT OSS)

| # | Area | Disposition | Evidence / Status |
|---:|---|---|---|
| 1 | Privacy Policy | **N/A Today → Documented** | No hosted SaaS backend or user data collection by maintainers; privacy/zero-telemetry posture documented in `README.md` and `SECURITY.md`. |
| 2 | Terms of Service | **Satisfied (MIT)** | Distributed AS-IS under `LICENSE` (MIT). |
| 3 | Data Consent | **N/A Today** | No signup forms, mailing lists, or telemetry. |
| 4 | GDPR | **Satisfied (Self-Hosted)** | Zero third-party font CDNs or trackers; full local JSON/Markdown export (`/api/export`); user owns `todo.db` directly. |
| 5 | CCPA / CPRA | **N/A Today** | No personal information collected, sold, or shared by maintainers. |
| 6 | Data Minimization | **Satisfied** | Minimal SQLite schema; secrets masked in API responses (`secret_preview`). |
| 7 | Encryption & Security Headers | **Satisfied (Local Model)** | Added `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy`; documented Tailscale/Caddy TLS termination & `chmod 600` local `todo.db` posture in `SECURITY.md`. |
| 8 | Account Deletion | **N/A Today** | Single-user self-hosted SQLite file (`rm todo.db` deletes all data). |
| 9 | Cookie Banner | **Satisfied (No Cookies)** | Zero cookies set; `localStorage` used strictly for bearer token & local 14-day star banner. |
| 10 | Trademark & Name Collisions | **Founder Non-Code** | Domains (`.com`/`.dev`/`.app`/`.org`) and registries (`npm`/`PyPI`/`crates.io`) clear; `@bloodist` handles taken on GitHub/X/YouTube (verify non-competing); added explicit non-affiliation notice for Todoist/Doist, Blood, and Tailscale. |
| 11 | Competitor Copy / Assets | **Satisfied** | Original UI, original crimson checkmark SVG/PNG/ICO, zero third-party scaffold SVGs or government seals. |
| 12 | Font / Image / Icon Licenses | **Satisfied** | System fonts only (0 Google Fonts); documented in `THIRD_PARTY_NOTICES.md`. |
| 13 | Open-Source Dependency Licenses | **Satisfied** | All bundled/linked deps are permissive (`MIT`/`Apache-2.0`) or dynamically linked host OS libs (`GTK4`/`Libadwaita` LGPL-2.1+); documented in `THIRD_PARTY_NOTICES.md`. |
| 14 | Refund & Cancellation Rules | **N/A Today** | Free MIT open-source project; no paid plans or billing. |
| 15 | Easy Subscription Cancellation | **N/A Today** | No subscriptions or Stripe integration. |
| 16 | No Fake Reviews / Testimonials | **Satisfied** | Zero fabricated reviews, logos, or user counts. |
| 17 | Verifiable Claims | **Satisfied** | All `README.md` and `SECURITY.md` claims verified against code (including honest Blood pre-alpha TLS note and non-SLA response wording). |
| 18 | AI Disclosure | **Satisfied** | MCP integration is explicit opt-in user/agent tooling; no hidden AI-generated outputs presented as human/official advice. |
| 19 | LLC / Entity Formation | **Founder Non-Code** | Personal MIT copyright (`Keith Ammon`); form/assign to an LLC before offering paid/hosted SaaS. |
| 20 | Attorney Review | **Founder Non-Code** | Recommended before commercializing or registering trademarks. |

---

## 2. Founder Off-Code Actions (Before Any Commercial / Hosted Launch)
- [ ] **Trademark Clearance (Nice Classes 009 & 042):** Run formal USPTO/EUIPO/WIPO clearance for `Bloodist` (and phonetic variants `bloodist` / `bloodists`) before spending on branding or launching a commercial SaaS; also check Doist Inc.'s `TODOIST` mark proximity with trademark counsel if commercializing.
- [ ] **Social Handles:** Verify whether existing `@bloodist` accounts on GitHub, X, and YouTube are unrelated personal accounts (not competing software); if launching a brand presence, use an unambiguous handle (e.g., `@bloodistapp`).
- [ ] **Pre-SaaS Triggers (if ever hosting Bloodist for other users):**
  - Form/assign to an LLC with separate banking and Tech E&O / Cyber insurance.
  - Ship hosted `/privacy` (GDPR + CCPA/CPRA + verified `privacy@` inbox) and `/terms` (billing, refunds, liability cap).
  - Add multi-tenant isolation, AES-256-GCM field encryption for `webhooks.secret` using an audited crypto library, Click-to-Cancel billing portal, and self-serve account deletion.
  - Have qualified counsel review `/terms`, `/privacy`, and any B2B DPA before onboarding paying customers.
