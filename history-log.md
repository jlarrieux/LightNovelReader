# LightNovelReader — History Log

Append-only, newest first. Current state is in `status.md`.

## Index

- 2026-12-05 chg_lightnovelreader_005: where builds and tests run
- 2026-12-04 chg_lightnovelreader_004: temporary server2 unit-test route
- 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

## 2026-12-05 chg_lightnovelreader_005: where builds and tests run

Commit `f350b99`. Akasha `6b139331bc828771990b8428` (left open: a later change must still use server2 for its full unit suite). Added `AGENTS.md` section "Tests and builds: server2" and a README pointer. Jean chose "Warm builds only" for APK builds and, for emulator and instrumented tests ("on server2 (technically all servers in the future)"), allowed short targeted checks on the laptop until server2 has a route (feasibility `6b143c07af1b3a3275aeb0f7`). The documented commands were run once: run `df31b0be-a6e5-497a-af02-23eabde79e93` on `fb61087` passed, 235 of 235, `/tmp` peak 836,272,128 bytes, cleanup complete; the first attempt was refused `runner_busy`. Evidence: `~/.talaria/overlord-runs/lnr-server2-default-20261205/doc-run-2/` (laptop only).

## 2026-12-04 chg_lightnovelreader_004: temporary server2 unit-test route

Commit `a8fc11c` (final runtime tree `3726b3e`). Akasha `6b11c27f64d3a4881ad02352`. Added a temporary route that runs the full `:app:testDebugUnitTest` suite on server2 through the shared Docker runner, with digest-pinned images, checked downloads, strict route-only Gradle checksums and a 235-test floor. server2 run 1 failed at image build (an unexercised SDK directory check); runs 2 and 3 passed 235/235. The checksum file was split into two byte-identical parts so reviewers could read it. Evidence: `openspec/changes/archive/2026-12-05-server2-docker-test-route/evidence/`.

## 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

Commit `46e10fc`. Akasha `6b12d6c6917c474d85ebc929`. The two `SessionCommand` objects in `TtsPlaybackService` moved from static to per-service fields, so the class loads in JVM unit tests. SpeedFormatterTest, TtsPlaybackServiceClampTest and ChapterSkipPolicyTest passed 23/23; the full suite was not run. Skip controls were rechecked on an API 35 emulator against a loopback stub. Evidence: Talit conversation of the change; `~/.talaria/overlord-runs/lnr-unitfix-sessioncommand-20261204/verify-1/`.
