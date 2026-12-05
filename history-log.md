# LightNovelReader — History Log

Append-only, newest first. Current state is in `status.md`.

## Index

- 2026-12-04 chg_lightnovelreader_004: temporary server2 unit-test route
- 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

## 2026-12-04 chg_lightnovelreader_004: temporary server2 unit-test route

Commit `a8fc11c` (final runtime tree `3726b3e`). Akasha `6b11c27f64d3a4881ad02352`. Added a temporary route that runs the full `:app:testDebugUnitTest` suite on server2 through the shared Docker runner, with digest-pinned images, checked downloads, strict route-only Gradle checksums and a 235-test floor. server2 run 1 failed at image build (an unexercised SDK directory check); runs 2 and 3 passed 235/235. The checksum file was split into two byte-identical parts so reviewers could read it. Evidence: `openspec/changes/archive/2026-12-05-server2-docker-test-route/evidence/`.

## 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

Commit `46e10fc`. Akasha `6b12d6c6917c474d85ebc929`. The two `SessionCommand` objects in `TtsPlaybackService` moved from static to per-service fields, so the class loads in JVM unit tests. SpeedFormatterTest, TtsPlaybackServiceClampTest and ChapterSkipPolicyTest passed 23/23; the full suite was not run. Skip controls were rechecked on an API 35 emulator against a loopback stub. Evidence: Talit conversation of the change; `~/.talaria/overlord-runs/lnr-unitfix-sessioncommand-20261204/verify-1/`.
