# LightNovelReader — History Log

Append-only, newest first. Current state is in `status.md`.

## Index

- 2026-12-05 chg_lightnovelreader_007: Royal Road chapters sync under the novel address
- 2026-12-05 chg_lightnovelreader_006: prefetch and the offline queue never submit
- 2026-12-05 chg_lightnovelreader_005: where builds and tests run
- 2026-12-04 chg_lightnovelreader_004: temporary server2 unit-test route
- 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

## 2026-12-05 chg_lightnovelreader_007: Royal Road chapters sync under the novel address

Commits `321a3ee`, `5f694d9`, driver `e731ea4`, closeout after it. Akasha `6b0e4fecd9d3a639dc33205b` (done; the phone half is in T007 `6b1224e782579c0b8b0226c9`). `NovelUrlExtractor` returns `https://www.royalroad.com/fiction/<id>[/<slug>]` for six recognized Royal Road path shapes and leaves every other host and unrecognized Royal Road path as before; the reading-list bootstrap sends one payload per Royal Road novel, from the most recently read local row, once after the upgrade. Unit tests went from 204 to 214. server2 passed 214/214 on `5f694d9` (run `5a2b7ed3-605d-4fe3-a6b0-18db8276fe06`, cleanup complete); an emulator check against a local stub passed (old build sent chapter-shaped keys, new build one novel key, no job submission); no physical phone was used. The untracked `bulk-reading-list-sync` spec was kept out of the change (follow-up `6b14df2413b4e577a6d1a5a9`); the title-derived `currentChapter` defect is `6b14df1f13b4e577a6d1a5a8`. The checklist driver failed steps 8, 15, 16 and 17, done by hand. Evidence: `openspec/changes/archive/2026-12-06-royalroad-novel-url/evidence/`.

## 2026-12-05 chg_lightnovelreader_006: prefetch and the offline queue never submit

Commits `e6d6684`, `2314670`, `b06a2c9`, closeout `e379c0c`. Akasha `6b123b41e4eab86c17c9a540` (done; the phone half is in T007 `6b1224e782579c0b8b0226c9`). Prefetch only downloads already rendered audio; the offline queue clears queued entries on start and only finishes earlier jobs; the job submission code is gone; per-lookup temp files and revision-checked cache removal replace the shared temp name. Unit tests went from 235 to 204 annotations. server2 passed 204/204 on `e6d6684` (run `2a847a38-ed97-40d4-8470-c956de2f3039`) and on `2314670` (run `4c602caa-28b6-453f-814b-53f62b19f065`, `/tmp` peak 836,255,744 bytes, cleanup complete). An emulator upgrade check against a local stub passed; no physical phone was used. The post-merge checklist driver failed steps 8, 16 and 17, done by hand. Evidence: `openspec/changes/archive/2026-12-05-prefetch-queue-never-submit/evidence/`.

## 2026-12-05 chg_lightnovelreader_005: where builds and tests run

Commit `f350b99`. Akasha `6b139331bc828771990b8428` (left open: a later change must still use server2 for its full unit suite). Added `AGENTS.md` section "Tests and builds: server2" and a README pointer. Jean chose "Warm builds only" for APK builds and, for emulator and instrumented tests ("on server2 (technically all servers in the future)"), allowed short targeted checks on the laptop until server2 has a route (feasibility `6b143c07af1b3a3275aeb0f7`). The documented commands were run once: run `df31b0be-a6e5-497a-af02-23eabde79e93` on `fb61087` passed, 235 of 235, `/tmp` peak 836,272,128 bytes, cleanup complete; the first attempt was refused `runner_busy`. Evidence: `~/.talaria/overlord-runs/lnr-server2-default-20261205/doc-run-2/` (laptop only).

## 2026-12-04 chg_lightnovelreader_004: temporary server2 unit-test route

Commit `a8fc11c` (final runtime tree `3726b3e`). Akasha `6b11c27f64d3a4881ad02352`. Added a temporary route that runs the full `:app:testDebugUnitTest` suite on server2 through the shared Docker runner, with digest-pinned images, checked downloads, strict route-only Gradle checksums and a 235-test floor. server2 run 1 failed at image build (an unexercised SDK directory check); runs 2 and 3 passed 235/235. The checksum file was split into two byte-identical parts so reviewers could read it. Evidence: `openspec/changes/archive/2026-12-05-server2-docker-test-route/evidence/`.

## 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

Commit `46e10fc`. Akasha `6b12d6c6917c474d85ebc929`. The two `SessionCommand` objects in `TtsPlaybackService` moved from static to per-service fields, so the class loads in JVM unit tests. SpeedFormatterTest, TtsPlaybackServiceClampTest and ChapterSkipPolicyTest passed 23/23; the full suite was not run. Skip controls were rechecked on an API 35 emulator against a loopback stub. Evidence: Talit conversation of the change; `~/.talaria/overlord-runs/lnr-unitfix-sessioncommand-20261204/verify-1/`.
