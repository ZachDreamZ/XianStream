#!/usr/bin/env python3
"""
XianStream RSI Multi-Source Signal Digest.

Aggregates up to 4 live signal streams into one ranked improvement backlog:
  1. Edge RSI Collector (/api/digest) — build-over-build opt-in friction counters & 1-tap feedback
  2. GitHub Issues labeled 'rsi-feedback' or 'bug' across XianStream & xianstream-extensions
  3. Latest GitHub Actions health-check workflow status
  4. Optional fresh local staged self-play benchmark snapshot
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
APP_REPO = SCRIPT_DIR.parent.parent
WORKSPACE_ROOT = APP_REPO.parent
HISTORY_DIR = SCRIPT_DIR / "history"


def load_env_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.exists():
        return values
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        values[k.strip()] = v.strip().strip('"').strip("'")
    return values


def get_config_value(key: str) -> str:
    if os.environ.get(key):
        return os.environ[key].strip()
    for candidate in (WORKSPACE_ROOT / ".env.rsi", APP_REPO / ".env.rsi"):
        env_map = load_env_file(candidate)
        if env_map.get(key):
            return env_map[key]
    return ""


def fetch_collector_digest(endpoint: str, token: str, hours: int = 48) -> dict:
    if not endpoint or not token:
        return {"configured": False, "reason": "XIANSTREAM_RSI_ENDPOINT or XIANSTREAM_RSI_READ_TOKEN unset"}
    url = f"{endpoint.rstrip('/')}/api/digest?hours={hours}"
    req = urllib.request.Request(
        url,
        headers={
            "Authorization": f"Bearer {token}",
            "User-Agent": "XianStream-RSI-Digest/1.0",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            data = json.loads(resp.read().decode("utf-8"))
            return {"configured": True, "ok": True, "data": data}
    except urllib.error.HTTPError as exc:
        return {"configured": True, "ok": False, "error": f"HTTP {exc.code}"}
    except Exception as exc:
        return {"configured": True, "ok": False, "error": str(exc)}


def fetch_github_issues(repo: str) -> list[dict]:
    try:
        proc = subprocess.run(
            [
                "gh",
                "issue",
                "list",
                "-R",
                repo,
                "--state",
                "open",
                "--limit",
                "20",
                "--json",
                "number,title,labels,createdAt,url",
            ],
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=20,
        )
        if proc.returncode != 0:
            return []
        raw = json.loads(proc.stdout or "[]")
        out = []
        for item in raw:
            labels = [lbl.get("name", "") for lbl in item.get("labels", [])]
            out.append(
                {
                    "repo": repo,
                    "number": item.get("number"),
                    "title": item.get("title", ""),
                    "labels": labels,
                    "createdAt": item.get("createdAt"),
                    "url": item.get("url"),
                }
            )
        return out
    except Exception:
        return []


def fetch_latest_ext_ci_status() -> dict:
    try:
        proc = subprocess.run(
            [
                "gh",
                "run",
                "list",
                "-R",
                "ZachDreamZ/xianstream-extensions",
                "--workflow",
                "extension-health-check.yml",
                "-L",
                "1",
                "--json",
                "databaseId,status,conclusion,createdAt,url",
            ],
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=20,
        )
        if proc.returncode != 0:
            return {"ok": False}
        runs = json.loads(proc.stdout or "[]")
        return {"ok": True, "latest": runs[0] if runs else None}
    except Exception:
        return {"ok": False}


def merge_priorities(
    collector: dict,
    github_issues: list[dict],
    benchmark_snapshot: dict | None,
) -> list[dict]:
    queue: list[dict] = []

    if benchmark_snapshot:
        hc = benchmark_snapshot.get("extensions", {}).get("health_check", {})
        for failing in hc.get("failing_ids", []):
            queue.append(
                {
                    "source": "staged_benchmark",
                    "area": "extension",
                    "target": failing.get("source", "unknown"),
                    "severity": 100,
                    "summary": f"Live health probe failed for {failing.get('source')}: {failing.get('reason') or failing.get('status')}",
                }
            )
        app_ut = benchmark_snapshot.get("app", {}).get("unit_tests", {})
        if app_ut.get("failed", 0) > 0:
            queue.append(
                {
                    "source": "staged_benchmark",
                    "area": "app",
                    "target": "unit_tests",
                    "severity": 120,
                    "summary": f"{app_ut['failed']} app unit test(s) failing",
                }
            )

    if collector.get("ok") and isinstance(collector.get("data"), dict):
        for item in collector["data"].get("priorities", []):
            queue.append(
                {
                    "source": "collector_digest",
                    "area": item.get("area", "other"),
                    "target": item.get("target", "unknown"),
                    "severity": int(item.get("severity", 10)) + 20,
                    "summary": item.get("summary", ""),
                }
            )

    for issue in github_issues:
        labels = set(issue.get("labels", []))
        sev = 45 if "rsi-feedback" in labels else 30 if "bug" in labels else 15
        queue.append(
            {
                "source": "github_issue",
                "area": "extension" if "extensions" in issue.get("repo", "") else "app",
                "target": f"#{issue['number']}",
                "severity": sev,
                "summary": f"[{issue['repo']}#{issue['number']}] {issue['title']}",
                "url": issue.get("url"),
            }
        )

    queue.sort(key=lambda x: x["severity"], reverse=True)
    return queue[:15]


def main() -> int:
    parser = argparse.ArgumentParser(description="Build prioritized XianStream RSI signal digest.")
    parser.add_argument("--hours", type=int, default=48, help="Collector lookback window in hours")
    parser.add_argument("--benchmark-snapshot", type=Path, default=None, help="Existing benchmark snapshot JSON")
    parser.add_argument("--out", type=Path, default=None, help="Write digest JSON to path")
    args = parser.parse_args()

    endpoint = get_config_value("XIANSTREAM_RSI_ENDPOINT")
    token = get_config_value("XIANSTREAM_RSI_READ_TOKEN")

    collector = fetch_collector_digest(endpoint, token, hours=args.hours)
    issues = fetch_github_issues("ZachDreamZ/XianStream") + fetch_github_issues("ZachDreamZ/xianstream-extensions")
    ext_ci = fetch_latest_ext_ci_status()

    benchmark_data = None
    if args.benchmark_snapshot and args.benchmark_snapshot.exists():
        benchmark_data = json.loads(args.benchmark_snapshot.read_text(encoding="utf-8"))

    priorities = merge_priorities(collector, issues, benchmark_data)
    ts = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    digest = {
        "generatedAt": ts,
        "collector": collector,
        "githubIssues": issues,
        "extensionHealthCi": ext_ci,
        "priorities": priorities,
    }

    HISTORY_DIR.mkdir(parents=True, exist_ok=True)
    out_path = args.out or (HISTORY_DIR / f"digest-{ts}.json")
    out_path.write_text(json.dumps(digest, indent=2), encoding="utf-8")

    print(f"# XianStream RSI Signal Digest ({ts})")
    print(f"- Collector: {'connected' if collector.get('ok') else collector.get('reason') or collector.get('error')}")
    print(f"- Open GitHub issues scanned: {len(issues)}")
    print(f"- Actionable priority items: {len(priorities)}")
    for idx, item in enumerate(priorities[:8], start=1):
        print(f"  {idx}. [{item['source']} / {item['area']}] (sev={item['severity']}) {item['summary']}")
    print(f"\nDigest saved: {out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
