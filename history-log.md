# LightNovelReader — History Log

Append-only, newest first. Current state is in `status.md`.

## Index

- 2026-12-26 chg_lightnovelreader__arcane_arsenal_logo_b_001: Jean's Arcane Arsenal logo in the launcher icon, start screen and About page
- 2026-12-21 chg_lightnovelreader_034: novel name and chapter sent to Bluetooth through the media session
- 2026-12-16 chg_lightnovelreader_033: a Janus test declaration and inventory for the emulator-migration pair
- 2026-12-16 chg_lightnovelreader_032: the service looks up the next chapter for a chapter opened by hand
- 2026-12-16 chg_lightnovelreader_031: auto-play restarts its next-chapter lookup after a seek, skip or timed sleep
- 2026-12-14 chg_lightnovelreader_030: a repository-owned Janus emulator fixture for the instrumented migration test
- 2026-12-13 chg_lightnovelreader_029: the APK build entry accepts a /tmp of at least 1 GiB
- 2026-12-13 chg_lightnovelreader_028: a replay copy auto-advances (the playback service carries the copy identity) (slice C)
- 2026-12-13 chg_lightnovelreader_027: replay copies stay out of the JSON export and the Drive backup (slice D)
- 2026-12-12 chg_lightnovelreader_026: the reader opens and saves a replay copy (slice B)
- 2026-12-12 chg_lightnovelreader_024: replay copy data model and library (slice A)
- 2026-12-12 chg_lightnovelreader_023: auto-play keeps going chapter after chapter (service-owned prefetch)
- 2026-12-12 increment plan (task 6b1bcfaddff15c102fb6900a)
- 2026-12-12 chg_lightnovelreader_022: stale auto-advance spec scenario reworded
- 2026-12-12 chg_lightnovelreader_021: the reader opens on the saved chapter when it is recreated
- 2026-12-12 chg_lightnovelreader_020: Android backup and cleartext decisions documented
- 2026-12-12 chg_lightnovelreader_019: the saved reading position follows auto-play
- 2026-12-11 chg_lightnovelreader_018: playback keeps going after you leave the reader
- 2026-12-11 chg_lightnovelreader_017: headphone next/previous keys skip 30 seconds
- 2026-12-11 chg_lightnovelreader_016: the next cached chapter plays when one ends
- 2026-12-11 chg_lightnovelreader_015: the repo has a status.html page
- 2026-12-11 chg_lightnovelreader_014: the audio cache folder is recreated after Android removes it
- 2026-12-11 chg_lightnovelreader_013: all canonical specs pass strict validation
- 2026-12-11 chg_lightnovelreader_012: the reading-list bootstrap sends only real chapter URLs
- 2026-12-11 chg_lightnovelreader_011: the offline queue follows the default network
- 2026-12-08 chg_lightnovelreader_010: more /tmp room for the assemble build
- 2026-12-07 chg_lightnovelreader_009: a replaced chapter plays its new audio
- 2026-12-07 chg_lightnovelreader_008: assemble-debug build declaration for the Janus builder
- 2026-12-05 chg_lightnovelreader_007: Royal Road chapters sync under the novel address
- 2026-12-05 chg_lightnovelreader_006: prefetch and the offline queue never submit
- 2026-12-05 chg_lightnovelreader_005: where builds and tests run
- 2026-12-04 chg_lightnovelreader_004: temporary server2 unit-test route
- 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

## 2026-12-26 chg_lightnovelreader__arcane_arsenal_logo_b_001: Jean's Arcane Arsenal logo in the launcher icon, start screen and About page

Merge commit `2e56e77ace5c331ea384e5db07095b4d0be41ad8` (parents `7af9c90` and the approved head `999a60ceb1111da87a75fc96765546d909a75cf1`; closeout follows); Akasha `6b2fd47bed20812ecb2ecd3a`. Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-royalroadreader-ae5e`. The Reading and media Strategist assigned it (daily-advisor GO 2026-12-26 8:51 AM CST) on Jean's words: "have codex re-design the logo for lightnovel reader please (I have moved to v2 now, but I want a much better logo)", his choice "Arcane arsenal!". Adaptive launcher icons (purple background #270330 and a foreground PNG), regenerated density PNGs, the same foreground on the start screen, and a lossy WebP About logo (`brand_logo.webp`); `brand_cyan` and its test untouched; no Kotlin changed; the `compose-foundation` spec edited in place. The source picture (sha256 `800f691078b9fb496c5755865b86e89695800bf4046c6d34ba354195711c1870`) is kept outside the repository, because with it the review diff needed 19 chunks against a limit of 16; task `6b2ffaa2ed20812ecb2ecd58` commits it separately. Images were generated on server2 in throwaway containers. Course of the change: a first change (`chg_lightnovelreader__arcane_arsenal_logo_001`, heads `b486153e` and `436ddb9b`) was withheld on diff size and then on a baseline fault I caused (the source picture had been copied into the worktree before bootstrap, so the review baseline recorded it as untracked work and could not reconcile it once it left the tree); it was abandoned one-for-one with an advisor GO and kept on branch `lightnovelreader--arcane-arsenal-logo`. The successor carried `436ddb9b` by `git read-tree` (tree equal, diff 0) and then went through four review rounds on true wording findings (round icons "the same PNG", foreground "transparent-edged", the About scenario titled JPEG) and one size finding (the About PNG patch split into 6 fragments, fixed with the WebP); the second reader read every sentence of the two edited requirements against the files.

Proof: server2 run `12bd8c0c-00a2-4655-8383-128d91a5d9c3` on `999a60ce` (full unit suite): 380 of 380, build and test passed, cleanup complete, disk floor not crossed. Debug APK built on server2 by one direct Docker run Homelab approved (script `apk_build_direct.sh`, sha256 `af83c825edf0b260db851d51bfcfa29d0a0bb0c29662153d02e144428442a072`, lock held about 4 min 34 s, readback containers 0, image gone, parent gone), signed on the laptop with the key of the installed v2 (certificate SHA-256 `1e7e51a95c14db378b089a70ef6329d6c7f47afc522408d285c1621e25084f50`), APK sha256 `e9d7bb4f07a9e8c33b207b10ac0f1887f8cc946c9d4e55c3e92ef2d95530437d`. The APK's dex strings equal those of the older laptop build `9fe99dae…` apart from the new colour name and D8 metadata. Install on Jean's phone: not done at this entry (the phone was not connected); the splash on Android 12 and later is not yet looked at on a device.

## 2026-12-21 chg_lightnovelreader_034: novel name and chapter sent to Bluetooth through the media session

Commits `b0ab782`, `53bdef4` and `e192d7c` (closeout follows); Akasha `6b28f279d2f5182eb8d73d68`. Talit hotfix, reviewer only (no director: small, reversible, one service file plus tests), `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist assigned it (daily-advisor GO, 2026-12-21 about 4:40 AM CST) on Jean's words: "android app should send novel name and chapter via bluetooth". Cap 8 rounds; it merged in 3 (round 1: URL shown as title and a chapter-marker mismatch; round 2: a stale test-count assertion; round 3 LGTM).

Proof: server2 run `7a1ba745-b0f3-4d6a-b213-97948b786d18` on `e192d7c` (full unit suite): 380 of 380, build and test passed, cleanup complete, disk floor not crossed, `/tmp` peak 838742016. Not tried on a phone with a car or headset (task `6b2906efd2f5182eb8d73d7d`).

## 2026-12-16 chg_lightnovelreader_033: a Janus test declaration and inventory for the emulator-migration pair

Commit `c54ba2e` (closeout follows); Akasha `6b22bb41701b25b53c324548`. Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist ordered it (2026-12-16 about 10:35 AM CST) after the Janus Overlord (janus-8e) said a Janus pass verdict needs a test declaration and a committed inventory for the pair, and that the supported route to run it is the Janus agent, which is not live yet (the Strategist ruled to wait for it; no root hand run). The change adds `test-declaration.json`, `test-inventory.json`, `scripts/emulator/write_janus_result.py`, the result file in `output.json` and `run-test.sh`, 7 tests in `tests/test_emulator_declaration.py` and a README paragraph. No reviewer or director findings; one round.

Proof: server2 run `eab59e28-2e0d-434b-aa45-a57efd9a970d` on `c54ba2e` (full unit suite, unchanged): 376 of 376, cleanup complete, disk floor not crossed. The Python tests (16 in the one file) ran once on the laptop through the bounded wrapper (the implementer's run); the fixture has never run live.

## 2026-12-16 chg_lightnovelreader_032: the service looks up the next chapter for a chapter opened by hand

Commits `cf39876`, `f78141f`, `1862199` and `4fefae0` (closeout follows); Akasha `6b22915782963f2888f3195f` (remainder of `6b1dc9a7b9ffab8c3104b01d`). Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist assigned it (2026-12-16 about 7:35 AM CST) to finish the skips item. `ReaderFragment.onDestroyView` hands the service the playing chapter's next link and replay-copy identity when no accepted candidate has arrived; the service starts one lookup of its own and keeps the source for the restart after a seek, skip or timed sleep. The `exoplayer-playback` spec was reworded. Four server2 rounds: run `58d48977` (a test read a nested field through the wrong class), run `42de095a` (a Mockito `verify` mixed raw values with `any()`, then a cancel count that was off by one), and run `1a4f90bd` passed; both failures were in the new test, not in the app code.

Proof: server2 run `1a4f90bd-faa4-402c-8fa9-36ee02839fb6` on `4fefae0` (full unit suite): 376 of 376, build and test passed, cleanup complete, disk floor not crossed, `/tmp` peak 838512640. Not tried on a device.

## 2026-12-16 chg_lightnovelreader_031: auto-play restarts its next-chapter lookup after a seek, skip or timed sleep

Commits `eb09342`, `210068b`, `c3bbb4f`, `547a29b`, `b1e2f47`, `99b4c8f` and `fcbeb60` (closeout follows); Akasha `6b1dc9a7b9ffab8c3104b01d`. Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist assigned it (2026-12-16 6:19 AM CST, "skips" first in Jean's order). The change adds `ServicePrefetchRestartPolicy`, remembers the started chapter's candidate in `TtsPlaybackService` and restarts one fresh lookup after a seek, skip or timed sleep when no accepted candidate is current. Four server2 rounds: run `f94b48ff` failed the result gate only on the test floor (367 to 374), runs `46b9576a` and `f1f0da36` each failed one test (the existing cancel-before-seek order test; a wrong test fixture, found by reading), and the director's Medium finding (a rebind of the same replay-copy identity cleared the stored source) was fixed in `99b4c8f`. The second gap (a chapter started by hand) was left out on purpose.

Proof: server2 run `f7af515e-530a-49be-8ec2-c9359a4153bd` on `fcbeb60` (full unit suite): 375 of 375, build and test passed, cleanup complete, disk floor not crossed, `/tmp` peak 838488064. Not tried on a device.

## 2026-12-14 chg_lightnovelreader_030: a repository-owned Janus emulator fixture for the instrumented migration test

Commits `b56c380` and `2e59e6d` (closeout follows); Akasha `6b204e1d868cca7db44a550c`. Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist assigned it (2026-12-14) after janus-99 passed `DatabaseMigrationTest` on an Android 35 emulator in a Janus builder VM (Janus 4190976) and Janus added the executed-test count (Janus deb4cd6). The change adds the `emulator-migration` declaration pair, `Dockerfile.emulator`, `scripts/emulator/` (image build, run script, count parser and writer) and `tests/test_emulator_declaration.py`; the run script writes the count record itself from the instrumentation "OK (N tests)" line, at the absolute path under `/tmp/docker-vm-builder-output/` because the test container's root is read-only (janus-99's correction, which the script already met). Round 1: the reviewer found the declared build log was not copied into the outputs; fixed in round 2; reviewer and director approved the same diff. Python tests: 9 passed (one file, laptop wrapper, run by the implementer).

Proof: server2 run `38f93c2b-9e0f-45df-85c7-d7f80fca4705` on `2e59e6d` (full unit suite): 367 of 367, cleanup complete, disk floor not crossed, `/tmp` peak 838377472. The Python tests and the fixture itself are not part of that suite; nothing has run the fixture on Janus yet.

## 2026-12-13 chg_lightnovelreader_029: the APK build entry accepts a /tmp of at least 1 GiB

Commit `7b26706` (closeout follows); Akasha `6b1ec9b16f461d6528e0a1b3`. Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist assigned it (2026-12-13) after janus-99 confirmed that the Janus builder's `/tmp` is a 20 GiB volume, so the exact-1-GiB check in `scripts/assemble_debug_entry.py` raised before Gradle started. The entry now requires at least 1 GiB, prints `ASSEMBLE_TMP_CAPACITY observed_bytes=... minimum_bytes=...`, and records the observed capacity (21474836480 for 20 GiB) in `SERVER2_TMP_MEASUREMENTS`. `scripts/server2_test_entry.py` is byte-identical. Reviewer and director approved the same diff. Python tests (23 passed, one file, laptop wrapper, run by the implementer) cover below, exactly and above 1 GiB for the APK entry and pin the unchanged exact gate of the test entry.

Proof: server2 run `3ebd3fc2-4477-4425-a352-86f26a4bd9a9` on `7b26706`: 367 of 367, none excluded, cleanup complete, disk floor not crossed, `/tmp` peak 838320128. The Python tests are not part of the server2 suite; the Janus build itself has not been re-run.

## 2026-12-13 chg_lightnovelreader_028: a replay copy auto-advances (the playback service carries the copy identity) (slice C)

Commits `703e3b7` to `daf9bc8` (code `703e3b7`, `4108757`, `5f4bd0a`; test fixes `e1db11d`, `2c46e29`, `4923098`); Akasha `6b1d770febaf4ed0511870f7` (slice C of the replay copy, parent `6b1d7704ebaf4ed0511870f4`). Full Talaria with a director (88-B method), `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist ordered it after slice D (2026-12-13 about 2:00 AM CST) with the guard that a copy's auto-advance writes only to the copy. The Design took three rounds because the Overlord, after the reviewer's approval, found: canonical loads read as gated on the service binding; the service identity was the last bound reader, so copy-started audio could be advanced and saved by a canonical reader on the same chapter link (fixed with a separate playing-session identity); and the Design was silent on whether the reader identity survives the reader closing (it must, or the screen-off chain dies). The Implementation took eight rounds: the reviewer found a missing same-copy rebind clear, a missing second identity check after unbind, a copy-session skip of the service invalidation on a new load, and manual playback wrongly refused without an installed identity (all accepted); the Overlord's server2 runs found two test-only mistakes (two duplicate local variable names; a fixture that was not unbound). The implementer watchdog also stalled once at its recovery bound after a handoff; cleared with the existing foreign utility after the Strategist's go (archive fingerprint 9c262a20...), then relaunched.

Proof: server2 run `5ea59666-2627-47ce-a5f5-5be1b326a45d` on `daf9bc8`: 367 of 367, none excluded (earlier runs `e7da4791-e660-4a2b-b352-26ecff34cdca` on `11b3948`: build failed, two test compile errors; `a94a4797-0a2a-4ec9-a103-b2380ca1e022` on `6a3bd14`: 366 of 367). The suite does not run the real service, SQLite or screen-off listening; device behaviour is unverified and the phone checks are in T007.

## 2026-12-13 chg_lightnovelreader_027: replay copies stay out of the JSON export and the Drive backup (slice D)

Commits `d8657b2` to `5465055` (code `d8657b2`, `6e8e07a`, `47b0cf1`, `58167ba`; test fix `4684839`); Akasha `6b1d7713ebaf4ed0511870f8` (slice D of the replay copy, parent `6b1d7704ebaf4ed0511870f4`). Full Talaria with a director (88-B method), `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist ordered D before C (11:10 PM CST 2026-12-12) and accepted the Overlord's ruling that Android's own device backup is not filtered (it copies the database file; rows cannot be excluded by rule; a filtering backup agent is out of scope), adding the requirement that a copy restored that way stays a linked copy. Two Overlord rulings on the way: the Design's first verification plan used Robolectric, which cannot run on the offline, checksum-pinned server2 route, so it was redesigned onto fakes, real temporary files and exact SQL strings (the reviewer had already approved it; the Overlord caught it before the director ran); and after the first server2 run the one failing documentation test (a README phrase mismatch, 356 of 357 passed) got a one-phrase test fix. Process notes: a `pkill -f` of the Overlord's own director guard let the director run unguarded for about two minutes (it posted nothing and the phase did not move); the Implementation handoff first paused on a PINGING_JEAN because the sealed `tasks.md` had unchecked boxes, ruled as checkbox-only changes with the ownership capture re-run afterwards.

Proof: server2 run `3b5b9e61-40f6-48ed-a40d-717de762c235` on `5465055`: 357 of 357, none excluded (an earlier run `1f6f1da7-2fa2-4f4e-8122-28ffec027d5b` on `1adbf22` failed one test, 356 of 357). The suite does not execute SQLite; filtered snapshot contents, a restored copy, the cascade and an old Drive backup's upgrade are phone checks (T007). Device behaviour is unverified.

## 2026-12-12 chg_lightnovelreader_026: the reader opens and saves a replay copy (slice B)

Commits `f06aa32` to `60691b8`; Akasha `6b1d770cebaf4ed0511870f6` (slice B of the replay copy, parent `6b1d7704ebaf4ed0511870f4`). Full Talaria with a director (88-B method), `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. It is a RELAUNCH: the first change for this slice, `chg_lightnovelreader_025`, was abandoned after its implementation passed review, because the Overlord rewrote two untracked report files that the change's bootstrap baseline tracked by inode and hash, so the required commit-ownership capture refused (`baseline_state_changed`); no supported baseline refresh exists. Its twelve commits were kept on a local branch and re-reviewed phase by phase here under a clean baseline; the reports moved to `/home/jeannius/reports/lightnovelreader/`. Strategist ruling (7:58 PM CST, option 1): the copy's start chapter is chosen on first open and remembered, with no crawl of previous links. Delivered: database version 6 (remembered start), first-open start prompt, copy-id navigation, copy-row position saves, Start over without a network call, copy notes blank and disabled, the service's accepted candidate cleared before a copy loads and no candidate handed over in a copy (no auto-advance until slice C). A server2 run on the retired change found one test-helper bug (a source-text test whose end marker preceded its start marker), fixed in this change before review.

Proof: server2 run `63930782-21f1-41cc-9daf-789eb6fd979a` on `60691b8`: 334 of 334, none excluded. Device behaviour is unverified; phone checks are in T007.

## 2026-12-12 chg_lightnovelreader_024: replay copy data model and library (slice A)

Commits `403bb0e` to `2707380`; Akasha `6b1d7708ebaf4ed0511870f5` (slice A of the replay copy, parent `6b1d7704ebaf4ed0511870f4`). Full Talaria with a director (88-B method), `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Jean, 2026-12-12 10:18 CST: "we need to think of a way for me to have multiple copies of the same novel in the app: like one canonical copy that keeps wherever I was in the story chapter #, and another one that I can start over to hear the voice work done so those chapters don't get mixed"; the Strategist decided the product questions (S24): starts at chapter 1, one copy per novel, Start over resets, not backed up or exported, label "<title> (replay)". Delivered: database version 5 (linked copy row, foreign keys, unique parent index), library create, Start over and delete actions, isolation from title-based lookups and writers, and the bootstrap sync skipping copy rows. Not delivered by design: opening a copy (slice B), the playback service identity (C), export and backup handling (D). The Overlord sent back one Spec defect: a delta for the frozen never-committed bulk-reading-list-sync spec, removed before approval. The reviewer found a Design gap on foreign keys and on chapter 1 resolution (fixed) and a Task correction record (fixed).

Proof: server2 run `9a3cbf00-d996-441a-adef-32340593716e` on `2707380`: 315 of 315, none excluded. Device behaviour is unverified; phone checks are in T007.

## 2026-12-12 chg_lightnovelreader_023: auto-play keeps going chapter after chapter

Commits `d0e6c4a` to `405cb7e`; Akasha `6b1d6bf55533424b9ee90381` (S1 of the playlist split of `6b1bd00fdff15c102fb6900c`). Full Talaria with a director (88-B method: director stopped per phase, run for one verdict), `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The playback service had no prefetcher, so auto-play ended one chapter past the last chapter the reader loaded. The service now owns a one-ahead prefetcher that starts when an auto-advanced chapter actually plays, follows only the direct next link, uses the existing fetch and pre-rendered-audio lookup, and is released on every stop path. Reader and service share the offline queue through first-owner and last-owner leases, and reader teardown no longer cancels every client future. Two review withholds: a wrong correction record (Design) and end-of-chapter sleep leaving an accepted candidate (Implementation); one director withhold on missing stop-path tests (Task).

Proof: server2 run `e9b52e01-41e5-4d2a-9510-7c6313d3d5ac` on `405cb7e`: 306 of 306, none excluded. An earlier run on `2e7a642` failed 2 tests (duplicate temp folder name in a test helper), fixed in `405cb7e`. Device behaviour is unverified; phone checks are in T007 and the checklist `reports/t007-phone-checklist-2026-12-12.html`.

## 2026-12-12 increment plan (task 6b1bcfaddff15c102fb6900a)

No change record; a solo planning task by Overlord `overlord-lightnovelreader-cbc2`. The Reading and media Strategist ruled option A: four combined planned increments after MVP (Logging and observability, Backups and recovery, Security, Deployment), none started; Alerting stays gated until MVP. `status.html` rows updated. Akasha cannot relate an increment to a task in another project, so the Deployment increment names the Janus builder `6b1ba894b8214b1d887422b6` in its text only.

## 2026-12-12 chg_lightnovelreader_022: stale auto-advance spec scenario reworded

Commit `83926a4`; Akasha `6b1ca11937c5047ed71e8241`. Talit (hotfix), `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`, assigned by the Reading and media Strategist. The `exoplayer-playback` scenario "Service uses pre-computed cache key" said the service uses `nextKey` for `AudioCacheManager.has(nextKey)`; since chg_lightnovelreader_016 the service claims the confirmed cache snapshot with `markLoadedIfCurrent`. The scenario now says that. The implementer checked source (no `has(nextKey)` call for auto-advance remains) and found no other stale scenario of the same kind.

Proof: `openspec validate --specs --strict` 20/20; reviewer and director LGTM on the same diff. No tests run (spec text only), so the earlier unit proof (300/300 at `8330b19`) is carried forward; the instrumented suite still has no covering run (`6b139597574c6df5ba49d4a4`).

## 2026-12-12 chg_lightnovelreader_021: the reader opens on the saved chapter when it is recreated

Commits `fc159c0` and `8330b19`; Akasha `6b1d0247524d0541f51cd60f`. Full Talaria with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Follow-up to chg_lightnovelreader_019, filed at the Reading and media Strategist's direction. The implementer stopped at Design because the app keeps no text for earlier chapters, so showing the saved chapter needs a fetch. Strategist ruling S21 (option A): a recreated reader opens a newer saved chapter of the same novel once through the normal open path, falls back to the restored chapter offline or on failure, never retries, and writes the position once; it reverses if Jean says "store chapter text offline instead". The spec states the exception to the lifecycle-safety rule that restoration makes no network request. Seven policy tests and one source-order test were added (292 to 300).

Proof of green tests: unit suite 300 of 300 at `8330b19` (run `092ccdb5-6406-466a-a270-9064f4c28ea1`); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`). Not tried on a device.

Evidence: `openspec/changes/archive/2026-12-12-reader-opens-on-saved-chapter/`.

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-12 (chg_lightnovelreader_020: Android backup and cleartext decisions documented)

## 2026-12-12 chg_lightnovelreader_020: Android backup and cleartext decisions documented

Commits `09729b1` and `b0abff4`; Akasha `6b1bce8edff15c102fb69006`. Talit (phase hotfix) with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Jean's decision J35-A (relayed by the Reading and media Strategist, 2026-12-11 09:40 CST): keep Android cloud backup on and document it. Overlord technical ruling: keep cleartext on because the default audio server is http on the private network and Android's rules cannot name address ranges. The manifest (two comments), `backup_rules.xml`, `data_extraction_rules.xml` and `README.md` now state both decisions; no setting changed. The reviewer withheld once (Low): omitting the device-transfer section leaves Android's default transfer on, now stated.

Proof of green tests: none run; comments and README only. The last unit proof is 292 of 292 at `a8399b9` (run `8e501700-fa09-4a22-83a9-fbbc0c4a2ce0`); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-12 (chg_lightnovelreader_019: the saved reading position follows auto-play)

## 2026-12-12 chg_lightnovelreader_019: the saved reading position follows auto-play

Commits `56ebb21`, `a5e316a` and `a8399b9`; Akasha `6b1c1ec2906e3b6f7bd6a325`. Full Talaria with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Jean's decision J30-C (relayed by the Reading and media Strategist, 2026-12-11 09:42 CST): the saved place follows auto-play to the next chapter; the screen does not turn the page. The Strategist also asked that a missing next chapter stop auto-play on the last finished chapter; source reading showed the code never skips ahead (the next chapter comes only from the current page's own next link), and a test now locks that in. The position is written when the next chapter actually starts playing, through a new application-scoped `ReadingPositionRepository` shared with the reader. The first two server2 runs failed: `201b82ab-7165-4092-9dd0-4d68391d15a6` on `56ebb21` (two missing test imports) and `1469fb7f-a127-41e1-b7c5-f1c63013a8ee` on `a5e316a` (two existing source-order tests in `ReaderFragmentIntegrationOrderTest` that the refactor moved); both fixed.

Proof of green tests: unit suite 292 of 292 at `a8399b9` (run `8e501700-fa09-4a22-83a9-fbbc0c4a2ce0`); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`). Not tried on a device.

Evidence: `openspec/changes/archive/2026-12-12-reading-position-follows-autoplay/`.

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_018: playback keeps going after you leave the reader)

## 2026-12-11 chg_lightnovelreader_018: playback keeps going after you leave the reader

Commits `5fc05bb` and earlier on this change; Akasha `6b125be45eedd0536cf955e0`. Full Talaria with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Cause found by reading source: the reader only bound the service, never started it, so leaving the reader destroyed it. Jean's decision (relayed by the Reading and media Strategist as S18): narrow it so a Play still loading is not cancelled when the reader leaves the screen, audio already playing survives, and a refused background start must not crash. The service is now started and foregrounded when the in-app voice is tapped (a cancellable "Preparing audio" notification until playback starts). The change was rolled back once from Task to Design for this narrowing. A first server2 run failed two existing ChapterAutoAdvancePolicyTest cases (run `34cb4251-cd6b-48f9-acd1-47653e62d038`); the fix is in `5fc05bb`.

Proof of green tests: unit suite 291 of 291 at `5fc05bb` (run `eb5f26b0-3f0d-4399-9d61-d3afab2a610a`); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`). Not tried on a device.

Evidence: `openspec/changes/archive/2026-12-12-keep-playback-after-reader-exit/`.

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_017: headphone next/previous keys skip 30 s)

## 2026-12-11 chg_lightnovelreader_017: headphone next/previous keys skip 30 seconds

Commits `c38b3a3` and earlier on this change; Akasha `6b1c1ebe906e3b6f7bd6a324`. Full Talaria with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Assigned by the Reading and media Strategist (Jean: "30s forward, 30s back is much more important"). Media NEXT and PREVIOUS key events now skip 30 s forward and back through the existing bounded skip path; key-up and repeats are consumed. The Overlord ruled that on-screen car next/previous controls stay out of scope (Strategist S17). The Overlord held the merge on its own green server2 run on the exact approved head (Strategist rule). Closeout was by hand with the watchdogs stopped (`6aec987f`). Not tried on a headset, car or phone.

Proof of green tests: unit suite 281 of 281 at `c38b3a3` (run `7adf7f4b-a7c8-4272-bdb7-33ccdc7894d6`); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Evidence: `openspec/changes/archive/2026-12-12-skip-keys-next-previous-30s/`.

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_016: auto-play of the next cached chapter merged; emulator check recorded)

## 2026-12-11 chg_lightnovelreader_016: the next cached chapter plays when one ends

Commits `aa3c0cb` to `f380a17`; Akasha `6b1bd00ddff15c102fb6900b`. Full Talaria with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Built while Jean's J29 was open and held unmerged until Jean answered "J29-A" (09:42 CST). The first server2 run failed to compile and the second failed one test, both test code. Jean allowed one emulator run on the laptop ("j24-A"); it took two boots because the existing virtual device crashed during install. Auto-play, the offline queue after airplane mode and handover, the purged cache folder and replaced audio passed; leaving the reader for another tab ends playback. Closeout was run by hand with the watchdogs stopped (`6aec987f`).

Proof of green tests: unit suite 277 of 277 at `2868e33` (run `6c672bdb-e13e-4416-88ec-1bc6b3fede0b`); later commits change no app, script or README file. The instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Evidence: `openspec/changes/archive/2026-12-11-autoplay-next-cached-chapter/`.

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_015: the repo now has a status.html page)

## 2026-12-11 chg_lightnovelreader_015: the repo has a status.html page

Commits `56fa71b`, `15d460e`; Akasha `6b1ba90db8214b1d887422b7`. Talit with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Three review rounds. The Overlord rendered the page once in headless Chrome on the laptop (allowed by the Reading and media Strategist): no sideways scrolling at 320, 360, 390 and 414 px. The note on the project name is the writer's reading; no repository document records it. Filed `6b1bce8edff15c102fb69006` (manifest settings review) and `6b1bcfaddff15c102fb6900a` (missing section increments).

Proof of green tests: no code changed, so the earlier proof carries forward: unit suite 257 of 257 at `678c537` (run `c9b7a7da-6a88-4335-b8a3-7b21ff10d1a2`); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_014: the audio cache folder is recreated after Android removes it; device check owed)

## 2026-12-11 chg_lightnovelreader_014: the audio cache folder is recreated after Android removes it

Commit `678c537`; Akasha `6b125be15eedd0536cf955df` (left open for the device check, blocked by `6b1ba894b8214b1d887422b6`). Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. The folder is recreated before each audio write; two unit tests added (255 to 257). Nothing was compiled or run on the laptop. server2: `678c537` passed 257/257 (run `c9b7a7da-6a88-4335-b8a3-7b21ff10d1a2`); the new tests on the old code both failed (run `04fc737d-0310-4cdc-8f0a-b94ff751a4fc`).

Proof of green tests: none for the whole repository. The unit suite has proof at `678c537`; the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_013: all canonical specs validate; auto-advance question open)

## 2026-12-11 chg_lightnovelreader_013: all canonical specs pass strict validation

Commit `bf19fb1`; Akasha `6b125be85eedd0536cf955e1` (left open for the auto-advance ruling). Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Structural edits to `compose-foundation` and `instrumented-testing` only; `openspec validate --specs --strict` passed 20 of 20, run by the implementer and again by the Overlord. No code changed and no test was run.

Proof of green tests: none for the whole repository. The unit proof at `c957ac8` (run `2842437e-a64b-4879-a312-23d37b56a564`) is carried forward: later commits change only `openspec/`, `status.md` and this file. The instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_012: the reading-list bootstrap sends only real chapter URLs)

## 2026-12-11 chg_lightnovelreader_012: the reading-list bootstrap sends only real chapter URLs

Commits `854d150` to `eaa4cb2`; Akasha `6b14df1f13b4e577a6d1a5a8` (done). Full Talaria with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. `resolveChapterUrl` now takes `currentChapter`, then `url`, only when `java.net.URL` accepts it with an http or https protocol and a host; otherwise the row is skipped with a warning carrying its row id and no URL. Three unit tests added (252 to 255). Nothing was compiled or run on the laptop. server2: `c957ac8` passed 255/255 (run `2842437e-a64b-4879-a312-23d37b56a564`); the new tests on the old code failed, two of three as intended (run `fcda5738-c800-4ead-a12c-6c1046b7bb1a`). The Overlord rejected one Spec round after both peers approved it, because it modified the never-committed bulk spec. The checklist was run by hand with the implementer stopped, so the driver's test step could not run on the laptop.

Proof of green tests: none for the whole repository. The unit suite has proof at `c957ac8` (run above); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-11 (chg_lightnovelreader_011: the offline queue follows the default network; emulator check still owed)

## 2026-12-11 chg_lightnovelreader_011: the offline queue follows the default network

Commits `77d0acf` to `099d421`; Akasha `6b12cab6917c474d85ebc922` (left open for the emulator check). Talit hotfix with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Cause, from source reading: the queue listened to every internet-capable network and marked itself disconnected when any one was lost. It now uses `registerDefaultNetworkCallback` and resets to disconnected at start. Nothing was compiled or run on the laptop. server2: `099d421` passed 252/252 (run `b761fa9f-7993-438d-b0f4-68572e689945`); the new tests on the old code failed (run `bcb1f918-d9e0-4b67-94fa-26a643e4702c`); the first run on `48bd054` failed to compile although both peers had approved. The emulator check waits for `6b1ba890b8214b1d887422b5`.

Proof of green tests: none for the whole repository. The unit suite has proof at `099d421` (run above); the instrumented suite has no covering run (`6b139597574c6df5ba49d4a4`).

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-08 (chg_lightnovelreader_010: the assemble build leaves 859 MB of its 1 GiB /tmp free)

## 2026-12-08 chg_lightnovelreader_010: more /tmp room for the assemble build

Commits `03a6ebb` to `c08a642`, merge `71c7250`; Akasha `6b16b67427c59902006acee9`. Talit with a director, `gpt-6-luna` for all roles, Overlord `overlord-janus-1157`. Jean set the target at 200 MB free and allowed assemble runs on server2's Docker route for this change. Measurement run `4465b61a-1aa4-4d91-9750-df4c1c4887cf` (commit `46b2ad9`): peak 1,053,753,344 bytes, of which Gradle dependency transforms 840,261,632. The image now runs a second offline strict assemble and keeps those transforms read-only; the entry links to them. Run `af327050-d68e-48ff-9d8c-970b902f0f96` (commit `0a2f086`): peak 214,298,624 bytes (859,443,200 free), 3145 of 3145 workspaces reused, APK 30,205,741 bytes, Gradle 40 s (was 2m13s), image build 381 s (was 308 s). The image is larger (size not measured); nothing has run on the Janus builder. Proof of green: carried forward, server2 unit run `f4705212-7d3b-482b-beaa-54ee2332c6a2` on `cc4b091` (no app or unit-test route file changed since); Python tests 36 passed on the laptop at `71c7250`; instrumented suite not run. The bounded pytest wrapper refused (`6b188083a1a135da848620b2`), so these ran with plain pytest. Evidence: `~/.talaria/overlord-runs/lnr-assemble-tmp-6b16b674-20261208/`.

## 2026-12-07 chg_lightnovelreader_009: a replaced chapter plays its new audio

Commits `bf4b75e`, `851d402`, `cc4b091`, driver `025d24e`, closeout after it. Akasha `6b1224cf82579c0b8b0226c8` (done; the phone checks are in T007 `6b1224e782579c0b8b0226c9`). Full Talaria with a director, `gpt-6-luna` for all roles, Overlord `overlord-lightnovelreader-cbc2`. Jean chose "Cap the check at 3 s". The Overlord's diff review sent back five defects before the first commit (a playback check queued behind background downloads, the 3 s timer on a thread running blocking requests, a timeout logged as a failure, a stuck "Checking cached audio..." message, tests of unused code). Proof of green: server2 run `f4705212-7d3b-482b-beaa-54ee2332c6a2` on `cc4b091`, 250/250, `/tmp` peak 836,788,224 of 1,073,741,824 bytes, cleanup complete. Emulator check against a local stub passed, including an upgrade over a cache written by the old build; no physical phone was used. The checklist driver failed steps 8 and 17, done by hand. Evidence: `openspec/changes/archive/2026-12-07-revalidate-cached-audio/evidence/`.

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-07 (chg_lightnovelreader_008: assemble-debug build declaration for the Janus builder; app code unchanged)

## 2026-12-07 chg_lightnovelreader_008: assemble-debug build declaration for the Janus builder

Commits `fc0dbd0`, `d0a9ec6`, `c7181d9`, `a2c23ae`, merge `39a98ec`; Akasha `6b142eca8a9434ae7fac7784`. Talit with a director, `gpt-6-luna` for all roles, Overlord `overlord-janus-240b`. Adds the named pair `docker-vm-builder/declarations/assemble-debug/`, `Dockerfile.assemble`, SDK pins (`scripts/android-sdk-pins.json`: platform-36 r02 and build-tools 36.0.0 by SHA-256, verified before extraction) and a checksum generator (`Dockerfile.assemble-generate`). The unit-test route files and shared checksum parts are unchanged: the generator output was byte-identical to them. Jean allowed, once, running throwaway commits on server2's Docker route for this proof ("Server2 route"). Generator run `72e347a0-4ea0-4420-88f7-5b88323b7733`; strict offline assemble run `94b75476-305e-4741-aaa4-046371d11fb0`: passed, APK 30,189,357 bytes, memory peak 4,577,148,928 bytes, `/tmp` peak 1,053,306,880 of 1,073,741,824. No APK was returned and nothing has run on the Janus builder, which is not installed. The Overlord sent back one bug before the first server2 run (a build-tools executable count that would have refused the real zip). Proof of green for the unit suite: server2 run `6171c74b-243b-4063-a286-0ec767055939`, 214/214 on `39a98ec`; Python tests 29 passed on the laptop; instrumented suite not run. Evidence: `~/.talaria/overlord-runs/lnr-assemble-6b142eca-20261207/`.

Earlier `Last updated` line of status.md: **Last updated:** 2026-12-05 (chg_lightnovelreader_007: Royal Road chapters sync under the novel address)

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
