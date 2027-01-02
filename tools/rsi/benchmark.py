#!/usr/bin/env python3
"""
XianStream Staged Self-Play Benchmark Runner (Before -> After Scorecard).

Mirrors Cinderwake's 'Staged scenes in both builds' methodology:
runs deterministic checks across both xianstream-extensions and xianstream-app,
emits a structured JSON KPI snapshot, and computes exact Before -> After deltas.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
APP_REPO = SCRIPT_DIR.parent.parent
WORKSPACE_ROOT = APP_REPO.parent
EXT_REPO = WORKSPACE_ROOT / "xianstream-extensions"
COLLECTOR_DIR = APP_REPO / "rsi-collector"
HISTORY_DIR = SCRIPT_DIR / "history"


def resolve_gradle_env() -> dict[str, str]:
    env = os.environ.copy()
    if not env.get("JAVA_HOME") or not Path(env["JAVA_HOME"]).exists():
        jdk_candidates = [
            *sorted(Path.home().glob("tools/jdk21/jdk-21*"), reverse=True),
            *sorted(Path(r"C:\Program Files\Microsoft").glob("jdk-21*"), reverse=True),
            *sorted(Path(r"C:\Program Files\Eclipse Adoptium").glob("jdk-21*"), reverse=True),
            *sorted(Path(r"C:\Program Files\Java").glob("jdk-21*"), reverse=True),
            Path(r"C:\Program Files\Android\Android Studio\jbr"),
        ]
        for candidate in jdk_candidates:
            if (candidate / "bin" / ("java.exe" if os.name == "nt" else "java")).exists():
                env["JAVA_HOME"] = str(candidate)
                env["PATH"] = str(candidate / "bin") + os.pathsep + env.get("PATH", "")
                break
    if not env.get("ANDROID_HOME") or not Path(env["ANDROID_HOME"]).exists():
        sdk_candidates = [
            Path(r"D:\Android\sdk"),
            Path.home() / "AppData" / "Local" / "Android" / "Sdk",
        ]
        for candidate in sdk_candidates:
            if candidate.exists():
                env["ANDROID_HOME"] = str(candidate)
                env["ANDROID_SDK_ROOT"] = str(candidate)
                break
    return env


def run_cmd(cmd: list[str], cwd: Path, timeout: int = 600, env: dict[str, str] | None = None) -> tuple[int, str, str, int]:
    t0 = time.monotonic()
    try:
        proc = subprocess.run(
            cmd,
            cwd=str(cwd),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=timeout,
            env=env,
            shell=(os.name == "nt" and cmd[0].endswith(".bat")),
        )
        elapsed_ms = int((time.monotonic() - t0) * 1000)
        return proc.returncode, proc.stdout, proc.stderr, elapsed_ms
    except subprocess.TimeoutExpired:
        elapsed_ms = int((time.monotonic() - t0) * 1000)
        return 124, "", f"Command timed out after {timeout}s", elapsed_ms
    except FileNotFoundError as exc:
        elapsed_ms = int((time.monotonic() - t0) * 1000)
        return 127, "", str(exc), elapsed_ms


def git_head(repo: Path) -> str:
    code, out, _, _ = run_cmd(["git", "rev-parse", "--short", "HEAD"], repo, timeout=15)
    return out.strip() if code == 0 else "unknown"


def parse_junit_xml_dir(xml_dir: Path) -> dict[str, int]:
    total = 0
    failed = 0
    skipped = 0
    if not xml_dir.exists():
        return {"total": 0, "passed": 0, "failed": 0, "skipped": 0}
    for xml_file in xml_dir.glob("TEST-*.xml"):
        try:
            root = ET.parse(xml_file).getroot()
            t = int(root.attrib.get("tests", 0))
            f = int(root.attrib.get("failures", 0)) + int(root.attrib.get("errors", 0))
            s = int(root.attrib.get("skipped", 0))
            total += t
            failed += f
            skipped += s
        except ET.ParseError:
            continue
    passed = max(0, total - failed - skipped)
    return {"total": total, "passed": passed, "failed": failed, "skipped": skipped}


def run_extension_benchmarks(live_probe: bool = True) -> dict:
    result: dict = {
        "repo_head": git_head(EXT_REPO),
        "unit_tests": {"ok": False, "ran": 0, "failed": 0, "duration_ms": 0},
        "health_check": {
            "ran": False,
            "total_sources": 0,
            "ok_sources": 0,
            "warn_sources": 0,
            "fail_sources": 0,
            "failing_ids": [],
            "duration_ms": 0,
        },
    }
    if not EXT_REPO.exists():
        result["error"] = f"Extension repo missing at {EXT_REPO}"
        return result

    code, out, err, dur = run_cmd(
        [sys.executable, "-m", "unittest", "discover", "-s", "tests", "-v"],
        EXT_REPO,
        timeout=120,
    )
    combined = out + "\n" + err
    m_ran = re.search(r"Ran\s+(\d+)\s+test", combined)
    m_fail = re.search(r"failures=(\d+)", combined)
    m_err = re.search(r"errors=(\d+)", combined)
    ran = int(m_ran.group(1)) if m_ran else 0
    fails = (int(m_fail.group(1)) if m_fail else 0) + (int(m_err.group(1)) if m_err else 0)
    result["unit_tests"] = {
        "ok": code == 0 and fails == 0 and ran > 0,
        "ran": ran,
        "passed": max(0, ran - fails),
        "failed": fails,
        "duration_ms": dur,
    }

    if live_probe:
        with tempfile.NamedTemporaryFile(suffix=".json", delete=False) as tmp:
            report_path = Path(tmp.name)
        try:
            hc_code, _, hc_err, hc_dur = run_cmd(
                [sys.executable, "scripts/health_check.py", "--json", str(report_path)],
                EXT_REPO,
                timeout=240,
            )
            hc_data = {}
            if report_path.exists() and report_path.stat().st_size > 0:
                hc_data = json.loads(report_path.read_text(encoding="utf-8"))
            sources = (
                hc_data.get("probes")
                or hc_data.get("extensions")
                or hc_data.get("results")
                or []
            )
            static_errors = hc_data.get("static_errors") or []
            ok_cnt = 0
            warn_cnt = 0
            fail_cnt = 0
            failing_ids = []
            for item in sources:
                status = str(item.get("status") or item.get("overall") or "").upper()
                name = (
                    item.get("ext_id")
                    or item.get("id")
                    or item.get("name")
                    or item.get("pkg")
                    or "unknown"
                )
                if status in ("OK", "PASS", "HEALTHY"):
                    ok_cnt += 1
                elif status in ("WARN", "DEGRADED", "SKIP"):
                    warn_cnt += 1
                else:
                    fail_cnt += 1
                    failing_ids.append(
                        {
                            "source": name,
                            "status": status or "FAIL",
                            "reason": (
                                item.get("detail")
                                or item.get("error")
                                or item.get("message")
                                or item.get("summary")
                                or ""
                            ),
                        }
                    )
            result["health_check"] = {
                "ran": True,
                "exit_code": hc_code,
                "static_errors": static_errors,
                "total_sources": len(sources),
                "ok_sources": ok_cnt,
                "warn_sources": warn_cnt,
                "fail_sources": fail_cnt,
                "failing_ids": failing_ids,
                "duration_ms": hc_dur,
                "stderr_tail": hc_err.strip().splitlines()[-3:] if hc_code != 0 else [],
            }
        finally:
            report_path.unlink(missing_ok=True)

    return result


def run_collector_benchmarks() -> dict:
    if not COLLECTOR_DIR.exists():
        return {"ran": False, "ok": True, "passed": 0, "failed": 0, "duration_ms": 0}
    code, out, err, dur = run_cmd(["node", "--test", "test/collector.test.mjs"], COLLECTOR_DIR, timeout=60)
    combined = out + "\n" + err
    m_pass = re.search(r"pass\s+(\d+)", combined)
    m_fail = re.search(r"fail\s+(\d+)", combined)
    passed = int(m_pass.group(1)) if m_pass else 0
    failed = int(m_fail.group(1)) if m_fail else (0 if code == 0 else 1)
    return {
        "ran": True,
        "ok": code == 0 and failed == 0,
        "passed": passed,
        "failed": failed,
        "duration_ms": dur,
    }


def run_app_benchmarks(run_gradle: bool = True) -> dict:
    result: dict = {
        "repo_head": git_head(APP_REPO),
        "ran": run_gradle,
        "spotless_ok": None,
        "migration_ok": None,
        "unit_tests": {"ok": None, "total": 0, "passed": 0, "failed": 0, "skipped": 0},
        "duration_ms": 0,
    }
    if not run_gradle:
        return result

    gradlew = str(APP_REPO / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    code, out, err, dur = run_cmd(
        [
            gradlew,
            "spotlessCheck",
            ":data:verifySqlDelightMigration",
            ":app:testDebugUnitTest",
            "--console=plain",
        ],
        APP_REPO,
        timeout=900,
        env=resolve_gradle_env(),
    )
    xml_stats = parse_junit_xml_dir(APP_REPO / "app" / "build" / "test-results" / "testDebugUnitTest")
    combined = out + "\n" + err
    spotless_failed = "Task :spotless" in combined and "FAILED" in combined
    migration_failed = "verifySqlDelightMigration FAILED" in combined
    result["spotless_ok"] = (code == 0) or (not spotless_failed and ":spotlessCheck UP-TO-DATE" in combined)
    result["migration_ok"] = (code == 0) or (not migration_failed)
    result["unit_tests"] = {
        "ok": code == 0 and xml_stats["failed"] == 0 and xml_stats["total"] > 0,
        **xml_stats,
    }
    result["exit_code"] = code
    result["duration_ms"] = dur
    if code != 0:
        result["error_tail"] = (err or out).strip().splitlines()[-12:]
    return result


def compute_before_after(before: dict, after: dict) -> dict:
    def metric_pair(b_val, a_val):
        if isinstance(b_val, (int, float)) and isinstance(a_val, (int, float)):
            return {"before": b_val, "after": a_val, "delta": a_val - b_val}
        return {"before": b_val, "after": a_val, "delta": None}

    b_ext = before.get("extensions", {})
    a_ext = after.get("extensions", {})
    b_app = before.get("app", {})
    a_app = after.get("app", {})
    b_col = before.get("collector", {})
    a_col = after.get("collector", {})

    return {
        "before_timestamp": before.get("timestamp"),
        "after_timestamp": after.get("timestamp"),
        "ext_ok_sources": metric_pair(
            b_ext.get("health_check", {}).get("ok_sources"),
            a_ext.get("health_check", {}).get("ok_sources"),
        ),
        "ext_fail_sources": metric_pair(
            b_ext.get("health_check", {}).get("fail_sources"),
            a_ext.get("health_check", {}).get("fail_sources"),
        ),
        "ext_unit_tests_passed": metric_pair(
            b_ext.get("unit_tests", {}).get("passed"),
            a_ext.get("unit_tests", {}).get("passed"),
        ),
        "app_unit_tests_passed": metric_pair(
            b_app.get("unit_tests", {}).get("passed"),
            a_app.get("unit_tests", {}).get("passed"),
        ),
        "app_unit_tests_failed": metric_pair(
            b_app.get("unit_tests", {}).get("failed"),
            a_app.get("unit_tests", {}).get("failed"),
        ),
        "collector_tests_passed": metric_pair(
            b_col.get("passed"),
            a_col.get("passed"),
        ),
    }


def format_scorecard_markdown(snapshot: dict, comparison: dict | None = None) -> str:
    lines = ["## XianStream RSI Staged Scorecard"]
    ext = snapshot.get("extensions", {})
    app = snapshot.get("app", {})
    col = snapshot.get("collector", {})

    if comparison:
        lines.append("")
        lines.append("| Metric | Before -> After | Delta |")
        lines.append("|---|---:|---:|")
        labels = [
            ("Healthy extensions", "ext_ok_sources"),
            ("Failing extensions", "ext_fail_sources"),
            ("Extension unit tests passed", "ext_unit_tests_passed"),
            ("App unit tests passed", "app_unit_tests_passed"),
            ("App unit tests failed", "app_unit_tests_failed"),
            ("Collector unit tests passed", "collector_tests_passed"),
        ]
        for label, key in labels:
            entry = comparison.get(key, {})
            b, a, d = entry.get("before"), entry.get("after"), entry.get("delta")
            if b is None and a is None:
                continue
            delta_str = f"{d:+}" if isinstance(d, (int, float)) else "-"
            lines.append(f"| {label} | `{b}` -> `{a}` | `{delta_str}` |")
    else:
        hc = ext.get("health_check", {})
        ut = ext.get("unit_tests", {})
        aut = app.get("unit_tests", {})
        lines.append(
            f"- **Extensions unit tests:** {ut.get('passed', 0)}/{ut.get('ran', 0)} (ok={ut.get('ok')})"
        )
        if hc.get("ran"):
            lines.append(
                f"- **Live extensions health:** {hc.get('ok_sources', 0)} OK, "
                f"{hc.get('warn_sources', 0)} WARN, {hc.get('fail_sources', 0)} FAIL "
                f"(out of {hc.get('total_sources', 0)})"
            )
        lines.append(
            f"- **Collector tests:** {col.get('passed', 0)} passed, {col.get('failed', 0)} failed"
        )
        if app.get("ran"):
            lines.append(
                f"- **App unit tests:** {aut.get('passed', 0)}/{aut.get('total', 0)} "
                f"(spotless={app.get('spotless_ok')}, migration={app.get('migration_ok')})"
            )
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description="Run XianStream staged self-play benchmarks.")
    parser.add_argument("--skip-live-ext", action="store_true", help="Skip live HTTP probing of extensions")
    parser.add_argument("--skip-gradle", action="store_true", help="Skip Gradle app build/test suite")
    parser.add_argument("--out", type=Path, default=None, help="Output JSON snapshot path")
    parser.add_argument("--compare-with", type=Path, default=None, help="Compare against a previous snapshot JSON")
    args = parser.parse_args()

    ts = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    snapshot = {
        "timestamp": ts,
        "extensions": run_extension_benchmarks(live_probe=not args.skip_live_ext),
        "collector": run_collector_benchmarks(),
        "app": run_app_benchmarks(run_gradle=not args.skip_gradle),
    }

    HISTORY_DIR.mkdir(parents=True, exist_ok=True)
    out_path = args.out or (HISTORY_DIR / f"snapshot-{ts}.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(snapshot, indent=2), encoding="utf-8")

    comparison = None
    if args.compare_with and args.compare_with.exists():
        before = json.loads(args.compare_with.read_text(encoding="utf-8"))
        comparison = compute_before_after(before, snapshot)
        snapshot["before_after"] = comparison
        out_path.write_text(json.dumps(snapshot, indent=2), encoding="utf-8")

    print(format_scorecard_markdown(snapshot, comparison))
    print(f"\nSnapshot saved: {out_path}")

    ext_ok = snapshot["extensions"]["unit_tests"]["ok"]
    col_ok = snapshot["collector"]["ok"]
    app_ok = (not snapshot["app"]["ran"]) or (
        bool(snapshot["app"]["unit_tests"]["ok"])
        and bool(snapshot["app"]["spotless_ok"])
        and bool(snapshot["app"]["migration_ok"])
    )
    return 0 if (ext_ok and col_ok and app_ok) else 1


if __name__ == "__main__":
    raise SystemExit(main())
