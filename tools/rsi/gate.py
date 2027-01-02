#!/usr/bin/env python3
"""
XianStream Autonomous Release Safety Gate.

Evaluates Before -> After staged benchmark snapshots plus git diff guardrails
before an autonomous RSI cycle is permitted to commit and push a release.
"""

from __future__ import annotations

import argparse
import json
import subprocess
from pathlib import Path

FORBIDDEN_PATH_PREFIXES = (
    ".github/workflows/",
    "keystore.properties",
)
FORBIDDEN_KEYWORDS = (".keystore", ".jks", ".env.rsi", "signing")


def changed_files(repo: Path) -> list[str]:
    if not repo.exists():
        return []
    proc = subprocess.run(
        ["git", "status", "--porcelain"],
        cwd=str(repo),
        capture_output=True,
        text=True,
        encoding="utf-8",
        timeout=15,
    )
    if proc.returncode != 0:
        return []
    files = []
    for line in proc.stdout.splitlines():
        if len(line) >= 4:
            files.append(line[3:].strip().strip('"'))
    return files


def evaluate_gate(
    before: dict,
    after: dict,
    app_changed: list[str],
    ext_changed: list[str],
    allow_workflow_edits: bool = False,
) -> tuple[bool, list[str]]:
    reasons: list[str] = []

    if not app_changed and not ext_changed:
        reasons.append("no_repo_changes_detected")

    for path in app_changed + ext_changed:
        norm = path.replace("\\", "/")
        if not allow_workflow_edits and any(norm.startswith(p) for p in FORBIDDEN_PATH_PREFIXES):
            reasons.append(f"forbidden_path_modified:{norm}")
        lower = norm.lower()
        if any(kw in lower for kw in FORBIDDEN_KEYWORDS):
            reasons.append(f"sensitive_path_modified:{norm}")

    a_ext = after.get("extensions", {})
    b_ext = before.get("extensions", {})
    if not a_ext.get("unit_tests", {}).get("ok"):
        reasons.append("extension_unit_tests_failed")

    b_ext_passed = b_ext.get("unit_tests", {}).get("passed", 0)
    a_ext_passed = a_ext.get("unit_tests", {}).get("passed", 0)
    if a_ext_passed < b_ext_passed:
        reasons.append(f"extension_unit_tests_regressed:{b_ext_passed}->{a_ext_passed}")

    b_hc = b_ext.get("health_check", {})
    a_hc = a_ext.get("health_check", {})
    if b_hc.get("ran") and a_hc.get("ran"):
        if a_hc.get("ok_sources", 0) < b_hc.get("ok_sources", 0):
            reasons.append(
                f"live_extensions_regressed:{b_hc.get('ok_sources')}->{a_hc.get('ok_sources')}"
            )

    a_col = after.get("collector", {})
    if a_col.get("ran") and not a_col.get("ok"):
        reasons.append("collector_tests_failed")

    a_app = after.get("app", {})
    b_app = before.get("app", {})
    if app_changed:
        if not a_app.get("ran"):
            reasons.append("app_changed_but_gradle_checks_skipped")
        else:
            if not a_app.get("spotless_ok"):
                reasons.append("app_spotless_failed")
            if not a_app.get("migration_ok"):
                reasons.append("app_migration_check_failed")
            if not a_app.get("unit_tests", {}).get("ok"):
                reasons.append("app_unit_tests_failed")
            b_passed = b_app.get("unit_tests", {}).get("passed", 0)
            a_passed = a_app.get("unit_tests", {}).get("passed", 0)
            if b_app.get("ran") and a_passed < b_passed:
                reasons.append(f"app_unit_tests_regressed:{b_passed}->{a_passed}")

    return len(reasons) == 0, reasons


def main() -> int:
    parser = argparse.ArgumentParser(description="Validate XianStream RSI Before->After release gate.")
    parser.add_argument("--before", type=Path, required=True, help="Before benchmark snapshot JSON")
    parser.add_argument("--after", type=Path, required=True, help="After benchmark snapshot JSON")
    parser.add_argument("--allow-workflow-edits", action="store_true")
    args = parser.parse_args()

    script_dir = Path(__file__).resolve().parent
    app_repo = script_dir.parent.parent
    ext_repo = app_repo.parent / "xianstream-extensions"

    before = json.loads(args.before.read_text(encoding="utf-8"))
    after = json.loads(args.after.read_text(encoding="utf-8"))
    app_diff = changed_files(app_repo)
    ext_diff = changed_files(ext_repo)

    passed, reasons = evaluate_gate(
        before=before,
        after=after,
        app_changed=app_diff,
        ext_changed=ext_diff,
        allow_workflow_edits=args.allow_workflow_edits,
    )
    if passed:
        print("GATE: PASS — All staged checks, unit tests, and diff guardrails satisfied.")
        print(f"Modified app files ({len(app_diff)}), extension files ({len(ext_diff)}).")
        return 0

    print("GATE: BLOCKED — Autonomous release prevented:")
    for reason in reasons:
        print(f"  - {reason}")
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
