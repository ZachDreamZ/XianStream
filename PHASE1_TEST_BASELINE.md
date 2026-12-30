# Phase 1 test-suite baseline

Measured on 2026-12-30 against `main` at `25923c9`. No tests were deleted. There are no after-purge numbers.

## Local unit tests

`./gradlew testDebugUnitTest` on this Linux VM (JDK 21, Android SDK 37.2).

- Test count: **224** across 21 XML result files
- Warmup compile+test wall time: **17m 59s** (`BUILD SUCCESSFUL`)
- Forced re-execution: 10 runs with `--rerun-tasks --no-build-cache`, after deleting `test-results` and test reports
- Successful forced runs: **9 / 10**
- Failed forced run: **1 / 10** (run 9)

Successful forced-run wall times (seconds): 432.639, 322.017, 338.366, 332.037, 394.555, 695.205, 317.532, 322.811, 345.145  
Median wall time of those 9 runs: **338.366s**

Successful forced-run sum of JUnit class times (seconds): 120.374, 101.383, 106.119, 109.002, 136.628, 133.038, 119.096, 128.189, 175.183  
Median sum of class times: **120.374s**

These wall times include recompilation because `--rerun-tasks` was used. They are not CI times.

### Flake found locally

`mihon.core.common.cache.TtlDiskCacheTest > keeps every entry written from several threads()` failed on run 9 after 61.904s with `UncompletedCoroutinesError: After waiting for 1m, the test body did not run to completion`. The same test passed on the other 9 runs (2.888s–11.346s).

## CI: Build & Test

Window: all 113 workflow runs from repo creation on 2026-12-10 through 2026-12-30. That covers the requested last-30-days window starting 2026-11-30.

| Outcome | Count |
| --- | ---: |
| success | 52 |
| failure | 44 |
| cancelled | 17 |

Successful wall time (`run_started_at` to last job completion):

- push: n=49, median **173s**, min 130s, max 725s
- pull_request: n=1, **527s**
- workflow_dispatch: n=2, median **385s**

Current workflow includes Android lint. Successful push runs with the lint step: n=3

| Run | Wall | Lint/Tests job | spotless+migrations+unit tests | lintDebug |
| --- | ---: | ---: | ---: | ---: |
| #113 | 348s | 341s | 131s | 173s |
| #111 | 377s | 370s | 138s | 196s |
| #100 | 378s | 372s | 133s | 206s |

Median of those 3 push walls: **377s**. On this workflow, `lintDebug` is longer than the unit-test step.

Successful PR run #112 attempt 2: Lint/Tests job 518s, of which unit tests 210s and lint 266s. The APK job ran in parallel at 285s, so the Lint/Tests job is the critical path.

## CI failures for no good reason

Method: classify every failed Build & Test job from its logs.

- pull_request failures: 8 jobs, all `Dependency Review` `403 Forbidden`. Unit tests did not run.
- pull_request #112 attempt 1 failed the same way; attempt 2 on the same SHA succeeded.
- cancelled: 17, mostly `cancel-in-progress` after a newer push.
- unit-test flakes in CI logs: **0**

Other failures were real breakages: spotless, compile, lint, missing Google Services client, Gradle script errors.

## Good tests from CI

Only one unit test failed in this window:

- `XianStreamPlayerEngineTest > stream quality and fidelity presets cycle deterministically()`
- Run: https://github.com/ZachDreamZ/XianStream/actions/runs/48802279980
- Caught: `FidelityPreset` gained `DEBAND_CLEAN` in `b43e1db`, while the test still expected `CINEMA_VIVID.next()` to return `ORIGINAL`
- Follow-up: `65a274d` updated the test to include `DEBAND_CLEAN`

PR CI did not execute tests, because Dependency Review failed first. Local agent sessions were not available for this phase.

## Unfinished

- Phase 2: classify remaining tests keep/trim/delete, then change the suite
- No after-purge timings
- Owner local agent-session evidence was not included
- The flaky `TtlDiskCacheTest` concurrent test was not fixed
