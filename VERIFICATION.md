# Post-Merge Verification Status

**Date:** 2026-12-21
**Merge:** `origin/dev/kotlin` (64bd3a6a0516c297757f2b80b334a73a945fb531) → `main`
**Merge commit:** 2bc807c6 | **Rollback tag:** `pre-merge-dev-kotlin-2026-12-21` (3ce82964)

## What WAS verified (git assertions only)

The merge was verified exclusively via git-level assertions — no build, no tests:

- `git merge-base --is-ancestor origin/dev/kotlin main` → exit 0 (upstream fully contained)
- Merge diffstat matches the pre-run `merge-tree` simulation exactly (39 files, +1908/-281 from the merge itself; 40 files vs rollback tag including the pre-merge `.gitignore` commit)
- Working tree clean; rollback tag resolves to 3ce82964
- Critical files intact: `settings.gradle.kts` KSP `resolutionStrategy` workaround present, `AGENTS.md` at repo root, `docs/ROADMAP.md` upstream +18 lines, Room schema unchanged (v5, zero `schemas/` diff)

## What was NOT verified — declared honestly

**Unit tests were NOT run.** The following commands were NOT executed locally and must not be claimed as passing:

- `gradle :core:test`
- `gradle :app:testDebugUnitTest`

**Local build is IMPOSSIBLE in this environment**, for reasons that are pre-existing and unrelated to the merge:

1. No `gradlew` wrapper in the repository; `gradle` is not on PATH.
2. `java` is blocked by the local security policy.
3. The pinned FFmpeg AAR `libs/lunatv-ffmpeg-media3-1.5.1-ffmpeg-6.1.4-r1.aar` (and its `.aar.sha256`) is absent — binary artifacts are not checked into git. This blocks `:app` builds **regardless of the merge**; it is not merge-caused.

## AGENTS.md invariants — NOT bypassed

Per AGENTS.md: *"Do not bypass verification or rebuild native code for unrelated tasks."*

- `verifyFfmpegAudio` was NOT bypassed.
- Native FFmpeg code was NOT rebuilt.
- No APK assembly, no build outputs committed.

## Deferred verification path: CI

`.github/workflows/ci.yml` is the **sole build/test environment**. It runs on `push` / `pull_request` and will:

- Build and verify the pinned FFmpeg AAR (`scripts/package-ffmpeg-aar.sh`, `scripts/verify-ffmpeg-aar.py`, sha256 check)
- Run the Kotlin unit tests with JDK 17 / Gradle 8.9

**Push is deferred to the user** — local `main` already carries unpushed commits, and pushing is out of scope for this task. CI verification will occur only after the user pushes.

## Bottom line

Merge correctness is established by git assertions. Build/test correctness is **unverified** and deferred to CI on push. No results were fabricated.