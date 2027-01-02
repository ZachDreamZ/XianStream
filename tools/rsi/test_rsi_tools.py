import unittest

from benchmark import compute_before_after, format_scorecard_markdown
from digest import merge_priorities
from gate import evaluate_gate


def make_snapshot(ext_ok=10, ext_fail=0, ext_tests=12, app_tests=160, app_failed=0, app_ran=True):
    return {
        "timestamp": "20270102T000000Z",
        "extensions": {
            "unit_tests": {"ok": True, "ran": ext_tests, "passed": ext_tests, "failed": 0},
            "health_check": {
                "ran": True,
                "total_sources": ext_ok + ext_fail,
                "ok_sources": ext_ok,
                "warn_sources": 0,
                "fail_sources": ext_fail,
                "failing_ids": [{"source": "animexin", "status": "FAIL", "reason": "HTTP 403"}]
                if ext_fail
                else [],
            },
        },
        "collector": {"ran": True, "ok": True, "passed": 5, "failed": 0},
        "app": {
            "ran": app_ran,
            "spotless_ok": True,
            "migration_ok": True,
            "unit_tests": {
                "ok": app_failed == 0,
                "total": app_tests + app_failed,
                "passed": app_tests,
                "failed": app_failed,
            },
        },
    }


class RsiToolsTest(unittest.TestCase):
    def test_before_after_scorecard_deltas(self):
        before = make_snapshot(ext_ok=8, ext_fail=2, app_tests=160)
        after = make_snapshot(ext_ok=10, ext_fail=0, app_tests=163)
        delta = compute_before_after(before, after)
        self.assertEqual(delta["ext_ok_sources"]["delta"], 2)
        self.assertEqual(delta["ext_fail_sources"]["delta"], -2)
        self.assertEqual(delta["app_unit_tests_passed"]["delta"], 3)
        md = format_scorecard_markdown(after, delta)
        self.assertIn("`8` -> `10`", md)
        self.assertIn("`+2`", md)

    def test_gate_passes_on_clean_improvement(self):
        before = make_snapshot(ext_ok=9, ext_fail=1, app_tests=160)
        after = make_snapshot(ext_ok=10, ext_fail=0, app_tests=162)
        ok, reasons = evaluate_gate(
            before,
            after,
            app_changed=["app/src/main/java/Foo.kt"],
            ext_changed=["src/en/animexin/src/Foo.kt"],
        )
        self.assertTrue(ok, reasons)
        self.assertEqual(reasons, [])

    def test_gate_blocks_regression_and_forbidden_workflow_edits(self):
        before = make_snapshot(ext_ok=10, ext_fail=0, app_tests=160)
        after = make_snapshot(ext_ok=9, ext_fail=1, app_tests=159)
        ok, reasons = evaluate_gate(
            before,
            after,
            app_changed=[".github/workflows/build-xianstream-apk.yml"],
            ext_changed=[],
        )
        self.assertFalse(ok)
        self.assertIn("live_extensions_regressed:10->9", reasons)
        self.assertIn("app_unit_tests_regressed:160->159", reasons)
        self.assertTrue(any(r.startswith("forbidden_path_modified:") for r in reasons))

    def test_gate_blocks_app_changes_when_gradle_skipped(self):
        before = make_snapshot(app_ran=False)
        after = make_snapshot(app_ran=False)
        ok, reasons = evaluate_gate(before, after, app_changed=["app/src/main/java/A.kt"], ext_changed=[])
        self.assertFalse(ok)
        self.assertIn("app_changed_but_gradle_checks_skipped", reasons)

    def test_digest_ranks_live_failures_above_generic_issues(self):
        snap = make_snapshot(ext_ok=9, ext_fail=1)
        collector = {
            "ok": True,
            "data": {
                "priorities": [
                    {"area": "setup", "target": "sources", "severity": 10, "summary": "Setup quit at sources"}
                ]
            },
        }
        issues = [
            {
                "repo": "ZachDreamZ/XianStream",
                "number": 7,
                "title": "Add chapter swipe gesture",
                "labels": ["rsi-feedback"],
                "url": "https://github.com/ZachDreamZ/XianStream/issues/7",
            }
        ]
        merged = merge_priorities(collector, issues, snap)
        self.assertEqual(merged[0]["source"], "staged_benchmark")
        self.assertEqual(merged[0]["target"], "animexin")
        self.assertEqual(merged[1]["source"], "github_issue")


if __name__ == "__main__":
    unittest.main()
