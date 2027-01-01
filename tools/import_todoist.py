#!/usr/bin/env python3
"""Import projects, sections, labels, and active tasks from Todoist API v1
into the local Blood Todo server (/api/import/todoist).

Usage:
  TODOIST_TOKEN=<token> python3 tools/import_todoist.py [--server http://127.0.0.1:8090]
"""

import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request


def _safe_opener() -> urllib.request.OpenerDirector:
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


def fetch_todoist_all(token: str, path: str) -> list:
    items = []
    cursor = None
    opener = _safe_opener()
    while True:
        url = f"https://api.todoist.com/api/v1/{path}"
        if cursor:
            url += ("&" if "?" in url else "?") + f"cursor={cursor}"
        req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
        with opener.open(req, timeout=30) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        if isinstance(data, dict) and "results" in data:
            items.extend(data["results"])
            cursor = data.get("next_cursor")
            if not cursor:
                break
        elif isinstance(data, list):
            items.extend(data)
            break
        else:
            break
    return items


def main() -> int:
    parser = argparse.ArgumentParser(description="Import Todoist data into local Todo server")
    parser.add_argument("--server", default="http://127.0.0.1:8090", help="Target Blood Todo server URL")
    parser.add_argument("--api-key", default=os.environ.get("TODO_API_KEY", ""), help="Optional target server bearer key")
    args = parser.parse_args()

    token = os.environ.get("TODOIST_TOKEN", "").strip()
    if not token:
        print("error: set TODOIST_TOKEN environment variable", file=sys.stderr)
        return 1

    print("Fetching projects, sections, labels, and tasks from Todoist API v1...")
    projects = fetch_todoist_all(token, "projects")
    sections = fetch_todoist_all(token, "sections")
    labels = fetch_todoist_all(token, "labels")
    tasks = fetch_todoist_all(token, "tasks")

    payload = {
        "projects": [
            {
                "external_id": str(p["id"]),
                "name": p.get("name", "Untitled"),
                "color": p.get("color") or "charcoal",
                "is_inbox": bool(p.get("is_inbox_project") or p.get("inbox_project") or p.get("name") == "Inbox"),
                "is_favorite": bool(p.get("is_favorite")),
                "sort_order": int(p.get("child_order", 0) or 0) * 10,
            }
            for p in projects
            if not p.get("is_deleted") and not p.get("is_archived")
        ],
        "sections": [
            {
                "external_id": str(s["id"]),
                "project_external_id": str(s["project_id"]),
                "name": s.get("name", ""),
                "sort_order": int(s.get("section_order", s.get("order", 0)) or 0) * 10,
            }
            for s in sections
            if not s.get("is_deleted") and not s.get("is_archived")
        ],
        "labels": [
            {
                "external_id": str(l["id"]),
                "name": l.get("name", ""),
                "color": l.get("color") or "charcoal",
                "is_favorite": bool(l.get("is_favorite")),
            }
            for l in labels
        ],
        "tasks": [
            {
                "external_id": str(t["id"]),
                "project_external_id": str(t.get("project_id", "")),
                "section_external_id": str(t.get("section_id") or ""),
                "parent_external_id": str(t.get("parent_id") or ""),
                "content": t.get("content", ""),
                "description": t.get("description") or "",
                "priority": int(t.get("priority", 1) or 1),
                "due_date": (t.get("due") or {}).get("date", "")[:10] if t.get("due") else "",
                "due_string": (t.get("due") or {}).get("string", "") if t.get("due") else "",
                "is_recurring": bool((t.get("due") or {}).get("is_recurring")) if t.get("due") else False,
                "deadline": (t.get("deadline") or {}).get("date", "")[:10] if isinstance(t.get("deadline"), dict) else "",
                "completed": bool(t.get("checked") or t.get("is_completed")),
                "sort_order": int(t.get("child_order", 0) or 0) * 10,
                "labels": list(t.get("labels") or []),
            }
            for t in tasks
            if not t.get("is_deleted")
        ],
    }

    body = json.dumps(payload).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if args.api_key:
        headers["Authorization"] = f"Bearer {args.api_key}"

    url = args.server.rstrip("/") + "/api/import/todoist"
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    with _safe_opener().open(req, timeout=30) as resp:
        result = json.loads(resp.read().decode("utf-8"))
    print("Import complete:", json.dumps(result))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
