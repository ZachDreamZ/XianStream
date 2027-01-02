# XianStream Recursive Self-Improvement (RSI) Harness

Implements the closed 4-step RSI engineering loop across `xianstream-app` and `xianstream-extensions`:

1. **Collect Signals (`digest.py`)**: Reads build-over-build opt-in friction telemetry + 1-tap feedback from `rsi-collector` (`/api/digest`), open GitHub Issues (`rsi-feedback` / `bug`), GitHub Actions extension health status, and local staged self-play results.
2. **Staged Self-Play Benchmarks (`benchmark.py`)**: Runs deterministic checks across both repositories (`unittest`, live 10-extension `health_check.py`, `rsi-collector` tests, Gradle `spotlessCheck`, `:data:verifySqlDelightMigration`, `:app:testDebugUnitTest`) and computes **Before -> After** scorecards.
3. **Autonomous Fix + Verification (`gate.py`)**: Enforces zero test failures, zero metric regressions, and strict diff guardrails (blocking accidental edits to signing/workflows) before any autonomous commit & push triggers GitHub Actions release publishing.
4. **Loop Closure**: Released builds carry their commit-counted version (`0.21.3.<N>`) so the next digest proves whether the fix moved the metric.

## Quick Commands
```bash
# Run RSI harness unit tests
python -m unittest discover -s tools/rsi -p "test_*.py" -v

# Capture BEFORE snapshot + prioritized digest
python tools/rsi/benchmark.py --out tools/rsi/history/before.json
python tools/rsi/digest.py --benchmark-snapshot tools/rsi/history/before.json

# After implementing a fix, capture AFTER snapshot & run release safety gate
python tools/rsi/benchmark.py --out tools/rsi/history/after.json --compare-with tools/rsi/history/before.json
python tools/rsi/gate.py --before tools/rsi/history/before.json --after tools/rsi/history/after.json
```
