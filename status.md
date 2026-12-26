# LightNovelReader — Project Status

**Last updated:** 2026-12-26 (chg_lightnovelreader__arcane_arsenal_logo_b_001: Jean's Arcane Arsenal logo in the launcher icon, start screen and About page)
**Anchor:** main @ 2e56e77
**Status:** active

> Descriptive, not normative. Specs/ADRs/README/Akasha win on conflict;
> disagreement means THIS file is stale.

## At a glance

| Question | State |
| --- | --- |
| MVP | `pre_mvp` (declared by Jean) · evidence: Akasha project "LightNovelReader Android: listening and management" `69cc51b276e7c259b1918250` (definition of done), increment "MVP: listen to multi-voice chapters on the Pixel" `6b1224bf82579c0b8b0226c6` · as of 2026-12-03 |
| Works? | The app submits no synthesis job: Play and prefetch use cached or pre-rendered audio, and the offline queue only finishes jobs submitted earlier. Cached S1-mini audio is now checked with the server before play: unchanged plays from cache with no download, replaced downloads and plays the new file, and no answer within 3 s or no connection plays the cached copy. 30-second skips work from the reader, the notification control and the headphone, Bluetooth and steering-wheel keys (next = +30 s, previous = -30 s, fast-forward and rewind too); on-screen car controls stay unavailable. When a chapter ends, the next one plays if its audio is already cached; the screen and saved position stay on the opened chapter. Playing audio is meant to keep playing after you leave the reader: tapping the in-app voice starts the playback service at once, with a cancellable "Preparing audio" notification while the cache check or download runs, and a Play still loading is not cancelled when the screen locks or you press Home; unit-tested only, not tried on a device. Royal Road chapters sync as the novel address. Verified on the API 35 emulator against a local stub, not on the Pixel (T007). |
| Deployed? | Installed on Jean's Pixel 10 per the Akasha project description; installed build not checked. No build containing the 30-second skip, the leave-the-reader fix, the saved-position-follows-auto-play change, T006a, T006b or T001b has been installed there. `app/build.gradle`: versionName 2.0-preview, versionCode 2. A debug APK of main 2e56e77 (the logo change; the same code as the older laptop build 9fe99dae) was built on server2 on 2026-12-26 by one direct Docker run Homelab approved, and signed on the laptop with the key of the installed v2 (certificate SHA-256 `1e7e51a9…25084f50`); the install on the phone is not done yet (see `history-log.md`). |
| Current stage | MVP path: T002, T006a, T006b, T005 and T001b done. Jean's acceptance on the Pixel (T007) waits for an APK from the Janus builder (`6b1ba894b8214b1d887422b6`). Emulator work goes to server2; the 2026-12-11 laptop run was a one-off Jean allowed. |
| Tests | Full `:app:testDebugUnitTest` PASSED on server2 2026-12-26: 380 of 380, none excluded, head 999a60ce (merged as 2e56e77, same tree), run `12bd8c0c-00a2-4655-8383-128d91a5d9c3`. Instrumented suite not run, so the repo is not fully green (`6b139597574c6df5ba49d4a4`). Rules: `AGENTS.md`, section "Tests and builds: server2". |
| Top risk | The MVP depends on the pipeline side: published multi-voice chapters, chapter fetching (Jean's Nomad job, in progress per Jean 2026-12-03; no task seen), and the tts-api move to server1 without breaking the app's address. |

## What this project is

The Android reader and listening app on Jean's Pixel 10. Chapter fetching and rendering
belong to the pipeline (Akasha project "TTS Rendering Pipeline V2"
`69ea98f833186e158319001e`). The authoritative definition of done is on Akasha project
`69cc51b276e7c259b1918250`.

## Completed stage

Jean's new logo (`chg_lightnovelreader__arcane_arsenal_logo_b_001`, Talit hotfix with a director, merge 2e56e77, Akasha `6b2fd47bed20812ecb2ecd3a`, Jean's request of 2026-12-26: "have codex re-design the logo for lightnovel reader please (I have moved to v2 now, but I want a much better logo)", his choice "Arcane arsenal!"): the launcher now has adaptive icons (`mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`, background `brand_arcane_purple` #270330, foreground `drawable-nodpi/ic_launcher_foreground.png`, the artwork on a colour-matched dark-purple square with a feathered edge, inside the central 66 dp); the ten density PNGs are regenerated (round ones circular-masked); the start screen uses the same foreground on the purple background; the About logo is `drawable-nodpi/brand_logo.webp` (lossy WebP, 1024x1024, quality 96). `brand_cyan` and its test are untouched, and no Kotlin changed. The spec `compose-foundation` was edited in place (Brand launcher icon and splash requirement, Minimal-touch list). The source picture (1254x1254 PNG, sha256 `800f691078b9fb496c5755865b86e89695800bf4046c6d34ba354195711c1870`) is NOT in the repository: with it the review diff needed 19 chunks and the limit is 16; it is kept outside, and task `6b2ffaa2ed20812ecb2ecd58` commits it in its own change. The images were generated on server2 in throwaway containers. Server2 unit suite: 380 of 380. Not looked at on a device: the splash on Android 12 and later. A first change (`chg_lightnovelreader__arcane_arsenal_logo_001`, heads b486153e and 436ddb9b) was abandoned after a review baseline fault and kept on branch `lightnovelreader--arcane-arsenal-logo`. Before it:

Bluetooth now-playing metadata (`chg_lightnovelreader_034`, Talit hotfix, e192d7c, Akasha `6b28f279d2f5182eb8d73d68`, Jean's request of 2026-12-21: "android app should send novel name and chapter via bluetooth"): the playback service used to load audio with no `MediaMetadata`, so a car or headset had nothing to show. A new `PlaybackMediaItemFactory` builds each `MediaItem` with title = chapter, artist and album = novel name, and track number = chapter number when one can be read; it is used on a manual start and on auto-advance, and resume keeps the playing item, so the metadata persists. On a manual start the novel name is derived from the reader's title-and-host text (chapter markers `chapter`, `ch.` and `ch ` are recognised and the host is dropped); a URL is never shown as a title (the novel name is used instead). On auto-advance the novel name is the saved novel's title. Not covered: artwork. Unit-tested on server2 (380 of 380, 4 new tests; the floor is now 380); NOT tried on a phone with a car or headset: that check is Jean's (task `6b2906efd2f5182eb8d73d7d`, added to T007). Before it:

Janus test declaration and inventory (`chg_lightnovelreader_033`, Talit hotfix, c54ba2e, Akasha `6b22bb41701b25b53c324548`): the `emulator-migration` pair now also carries `test-declaration.json` (janus-json-v1, no permitted skips), a canonical one-test inventory (`test-inventory.json`, the id `com.jeannius.lightnovelreader.DatabaseMigrationTest#v1ToV4Migration_addsAllColumns`) and a result file `build/test-results/janus-emulator-migration.json` that `scripts/emulator/run-test.sh` writes through `write_janus_result.py`: `passed` only for a clean `OK (1 test)` with exit 0, `failed` for any other instrumentation outcome, and `finished: false` for an unparseable log. This is what the Janus service needs to return a real verdict instead of `not_verified` (declaration_missing); the format follows Janus's `result-contract` spec, read only. The pair has still never run live: it waits for the Janus agent go-live (task `6b20a760e1f3d1b5a91ec026`; the supported route is the Janus agent, not a hand run). Tested by the extended `tests/test_emulator_declaration.py` (16 tests, one file on the laptop, not part of the server2 run); the server2 unit run is unchanged at 376 of 376. Before it:

Service lookup for a chapter opened by hand (`chg_lightnovelreader_032`, Talit hotfix, 4fefae0, Akasha `6b22915782963f2888f3195f`, the remainder of the skips item): for a chapter you start yourself, only the reader looks up the next chapter, and it stopped when the reader's view was closed. Now, when the reader view is destroyed during playback and no accepted next-chapter candidate has arrived, the reader hands the service the playing chapter's direct next link and replay-copy identity (`setManualPlaybackPrefetchSource`), and the service starts one lookup under its own prefetcher; the same source feeds the restart after a seek, skip or timed sleep from `chg_lightnovelreader_031`. Rules kept: one chapter ahead, no new server call kind, nothing submitted for synthesis; the handoff is refused when the chapter or replay-copy identity does not match what is playing or bound; an accepted reader candidate means no extra lookup; a new manual play, an identity change or any stop clears the stored source. The exoplayer-playback spec was reworded to match (a new scenario for the handoff; the old line "no service-owned prefetch starts for a manually opened chapter" now holds only while the chapter is shown). Not covered: locking the phone with the reader still open does not destroy the reader view, so that case relies on the reader's own lookup as before. Unit-tested on server2 (376 of 376, 1 new test; the class-level count floor is now 376); not tried on a device (to T007). Before it:

Auto-play restarts its next-chapter lookup (`chg_lightnovelreader_031`, Talit hotfix, fcbeb60, Akasha `6b1dc9a7b9ffab8c3104b01d`): while the service chains chapters on its own, a within-chapter seek or 30-second skip, or a timed sleep set while the lookup for the next chapter was still unfinished, used to cancel that lookup and start nothing, so playback could stop after the chapter even though the next one was ready. The service now remembers the started chapter's candidate and, after the seek or after setting a timed sleep, starts one fresh lookup for the same direct next link, unless an accepted candidate is still current, end-of-chapter sleep is on, playback is not playing, or there is no next link. The old cancel still runs first, in the old order. A new rule class `ServicePrefetchRestartPolicy` holds the decision; the stored source is cleared when manual playback starts or a different replay-copy identity binds, and kept across a rebind of the same identity. Not changed: a chapter you start by hand still has no service lookup if you leave the reader before the reader's own lookup finishes (the second gap in the task, left out on purpose). Unit-tested on server2 (375 of 375, 8 new tests); not tried on a device (to T007). Before it:

Janus emulator fixture (`chg_lightnovelreader_030`, Talit hotfix, 2e59e6d, Akasha `6b204e1d868cca7db44a550c`): the named declaration pair `docker-vm-builder/declarations/emulator-migration/` with `Dockerfile.emulator` and `scripts/emulator/` builds the app and instrumentation APKs, boots an Android 35 emulator (2 GB data partition) and runs `DatabaseMigrationTest` on a Janus builder VM. The run script parses the instrumentation "OK (N tests)" line and writes the executed-count record (`/tmp/docker-vm-builder-output/build/test-results/docker-vm-builder-executed-count.json`); zero tests, a failure line or an unparseable log gives no positive count. Nine Python tests cover the parser, the declaration shape and the unchanged assemble and test routes. Not run live: no Docker, emulator or Janus run has used it yet, so no executed count above 0 exists; the first live run is coordinated with janus-99. Never runs on the laptop.

APK build entry accepts a larger /tmp (`chg_lightnovelreader_029`, Talit hotfix, 7b26706, Akasha `6b1ec9b16f461d6528e0a1b3`): `scripts/assemble_debug_entry.py` used to stop unless `/tmp` was exactly 1 GiB, which the Janus builder (a 20 GiB `/tmp`) is not. It now fails only below 1 GiB, prints `ASSEMBLE_TMP_CAPACITY observed_bytes=... minimum_bytes=...` before the check, and `SERVER2_TMP_MEASUREMENTS` records the observed capacity. The exact check in `scripts/server2_test_entry.py` is unchanged, and tests pin both. This is build tooling; the Janus build of main has not been re-run, so no APK exists yet.

Replay copy keeps playing (`chg_lightnovelreader_028`, Full Talaria, daf9bc8, Akasha `6b1d770febaf4ed0511870f7`, slice C of the replay copy, archived as
`openspec/changes/archive/2026-12-13-replay-copy-playback-identity/`): a replay copy now auto-advances like the original novel, including with the screen off. Each next-chapter candidate carries the copy's row id (zero means the original novel). The playback service tracks which identity is bound to the reader and which identity started the audio that is playing; it accepts, advances and saves a candidate only when the candidate's identity matches both (a service-made candidate after the reader closes: the playing identity and the retained reader identity). So the same chapter link played in the original and in its copy can never move the other's position. When a chapter of a copy actually starts playing, the position goes only to the copy's own row (never the shared position files, the server, a backup or the original's row); if the copy was deleted meanwhile, the save is a logged no-op and does not fall back to the original. Reopening the same copy, switching between the original and a copy, and loading another chapter inside a copy all clear the service's waiting candidate and prefetch first; closing the reader does not (the screen-off chain survives), and canonical loads are never held for the service. Unit-tested on server2 (367 of 367); the tests do not run the real service, SQLite or screen-off listening: those are covered only by phone checks (T007). Not tried on a device. Before it:

Replay copies stay out of backups (`chg_lightnovelreader_027`, Full Talaria, 5465055, Akasha `6b1d7713ebaf4ed0511870f8`, slice D of the replay copy, archived as
`openspec/changes/archive/2026-12-13-replay-copy-backup-exclusion/`): the JSON export no longer writes a replay copy (it is chosen by its link to the original novel, not by its title), and the JSON import skips and counts any row whose title ends in the exact text " (replay)" (Settings shows both counts), so an old or edited file cannot turn a copy into an ordinary novel or overwrite one. The Google Drive backup uploads a temporary copy of the database file with the replay rows removed (the live database is not touched; the temporary copy is checked and then deleted whether the upload works or not). After a Drive restore the app opens the restored file through the normal upgrade path first, so a backup from before database version 5 still restores, and then says: "New Google Drive backups omit replay copies. Older backups may still include them; you can recreate missing copies from the Library menu." Android's own device backup is NOT filtered (it copies the database file; no row rule exists, and a filtering backup agent was left out on purpose, S24 amended by the Reading and media Strategist): a copy that returns that way is still linked to its original novel. Unit-tested on server2 (357 of 357); the tests check the filtering logic and the exact SQL text, NOT SQLite itself: the filtered snapshot's contents, a restored copy, the cascade delete and an old Drive backup's upgrade are covered only by phone checks (T007). Not tried on a device. Before it:

Replay copy in the reader (`chg_lightnovelreader_026`, Full Talaria, 60691b8, Akasha `6b1d770cebaf4ed0511870f6`, slice B of the replay copy, archived as
`openspec/changes/archive/2026-12-13-replay-copy-reader-identity/`): a replay copy can now be opened. The first time it is opened, the library asks for the starting chapter (the original novel's current chapter is offered, or paste a link), and the copy remembers it (database version 6); Start over returns to that chapter with no network call. Reading in a copy saves only to the copy's own row: it never uses the shared position files, the server sync, the cloud backup or the original novel's notes, and it clears the playback service's waiting next chapter before loading, so a copy did not auto-advance until slice C (chg_lightnovelreader_028). Unit-tested on server2 (334 of 334); not tried on a device. A first version of this change was retired and relaunched because two untracked report files its baseline tracked were edited (the reports now live outside the repository). Before it:

Replay copy data model (`chg_lightnovelreader_024`, Full Talaria, 2707380, Akasha `6b1d7708ebaf4ed0511870f5`, slice A of the replay copy, archived as
`openspec/changes/archive/2026-12-13-replay-copy-data-model/`): a library novel can have one replay copy, shown as "<title> (replay)", created from the long-press menu, reset with Start over (back to Chapter 1) and deleted without touching the canonical novel. The database is at version 5 (linked copy row with foreign keys, one copy per novel); title-based lookups and writers never select a copy; the server bootstrap skips copy rows. The copy cannot be opened yet: tapping it says so (the reader learns about copies in slice B). Unit-tested on server2 (315 of 315); not tried on a device. Before it:

Auto-play keeps going (`chg_lightnovelreader_023`, Full Talaria, 405cb7e, Akasha `6b1d6bf55533424b9ee90381`, archived as
`openspec/changes/archive/2026-12-12-service-owned-autoplay-prefetch/`): after an auto-advance actually starts playing, the playback service prefetches the one chapter after it (its own prefetcher, independent of the reader), so auto-play can continue chapter after chapter with the screen off while each next chapter is ready, and stops at the first one that is not. No new server call kind; the Wi-Fi-only setting still applies; the owner and its offline-queue lease are released on every stop path. The reader keeps its own prefetch for the chapter it shows. Unit-tested on server2 (306 of 306); not tried on a device. Before it:

Increment plan (Akasha `6b1bcfaddff15c102fb6900a`, option A ruled by the Reading and media Strategist): four planned increments after MVP, none started: Logging and observability `6b1d6b9f5533424b9ee9037d`, Backups and recovery `6b1d6ba15533424b9ee9037e`, Security `6b1d6ba45533424b9ee9037f`, Deployment `6b1d6ba75533424b9ee90380` (waits on the Janus builder `6b1ba894b8214b1d887422b6`). Alerting has none: gated until MVP. Before it:

Stale spec scenario reworded (`chg_lightnovelreader_022`, Talit, 83926a4, Akasha `6b1ca11937c5047ed71e8241`): the `exoplayer-playback` scenario "Service uses pre-computed cache key" now reads "Service claims the confirmed cache snapshot for auto-advance", matching the code (`markLoadedIfCurrent`, since chg_lightnovelreader_016). Wording only; no code or behaviour changed, no tests run. Before it:

Recreated reader opens on the saved chapter (`chg_lightnovelreader_021`, 8330b19, Akasha `6b1d0247524d0541f51cd60f`, archived as
`openspec/changes/archive/2026-12-12-reader-opens-on-saved-chapter/`): when the reader is recreated (for example after a rotate) and the saved position is a newer chapter of the same novel, it opens that chapter once through the normal open path; offline or on failure it keeps the restored chapter, with no retry. This is a narrow, written exception to the rule that restoring the reader makes no network request (Strategist ruling S21, reversible if Jean says "store chapter text offline instead"). A live reader still does not turn pages. Unit-tested on server2 (300 of 300); not tried on a device. Before it:

Backup and network decisions documented (`chg_lightnovelreader_020`, Talit, b0abff4, Akasha `6b1bce8edff15c102fb69006`): Android cloud backup stays on and cleartext traffic stays allowed (the default audio server is http on the private network); the manifest, both backup rule files and the README now say so. Comments and README only, no behaviour changed; nothing built or run. Not verified: whether any saved novel link is http, and what a real restore brings back. Before it:

Saved position follows auto-play (`chg_lightnovelreader_019`, a8399b9, Akasha `6b1c1ec2906e3b6f7bd6a325`, archived as
`openspec/changes/archive/2026-12-12-reading-position-follows-autoplay/`): when auto-play starts the next cached chapter and it is actually playing, the saved reading position (local records and the server sync) moves to that chapter, with no reader screen alive; a missing or not-ready next chapter stops auto-play on the last chapter that started, never skipping ahead. A failed server sync is logged and dropped once. The screen does not turn the page, so rotating the phone may show the old chapter while the saved place is ahead. Unit-tested on server2 (292 of 292); not tried on a device. Before it:

Leaving the reader (`chg_lightnovelreader_018`, 5fc05bb, Akasha `6b125be45eedd0536cf955e0`, archived as
`openspec/changes/archive/2026-12-12-keep-playback-after-reader-exit/`): the playback service is started when you tap the in-app voice, so audio that is playing survives the reader's last unbind; a refused background start is logged and shown as retry guidance. Unit-tested on server2 (291 of 291); real Android service lifetime across the final unbind, the notification and the refusal path are not verified on a device. Before it:

Headphone next/previous (`chg_lightnovelreader_017`, c38b3a3, Akasha `6b1c1ebe906e3b6f7bd6a324`, archived as
`openspec/changes/archive/2026-12-12-skip-keys-next-previous-30s/`): media NEXT and PREVIOUS key events skip 30 s forward and back within the chapter. Unit-tested on server2; not tried on a headset, a car or the Pixel. Before it:

Auto-play (`chg_lightnovelreader_016`, f380a17, Akasha `6b1bd00ddff15c102fb6900b`, archived as
`openspec/changes/archive/2026-12-11-autoplay-next-cached-chapter/`): the next cached chapter plays when one ends.
Checked on an emulator the same day together with the offline queue and the cache folder, not on the Pixel. Before it:

Status page (`chg_lightnovelreader_015`, 15d460e, Akasha `6b1ba90db8214b1d887422b7`): `status.html` at the repo root,
claim list in `docs/status-page-evidence.md`. Before it:

Audio cache folder (`chg_lightnovelreader_014`, 678c537, Akasha `6b125be15eedd0536cf955df`): the app recreates
`cache/tts_audio` before writing audio. Unit-tested; emulator check passed 2026-12-11. Before it:

Spec repair (`chg_lightnovelreader_013`, bf19fb1): all 20 canonical specs pass `openspec validate --specs --strict`.
Before it:

Bootstrap chapter URL (`chg_lightnovelreader_012`, c957ac8, Akasha `6b14df1f13b4e577a6d1a5a8`, archived as
`openspec/changes/archive/2026-12-11-bootstrap-sync-chapter-url/`): the reading-list bootstrap sends `currentChapter`
or else `url` only when it is an http or https address with a host; a row with neither is skipped with
a warning that names its row id. Unit-tested only. Before it:

Offline queue network state (`chg_lightnovelreader_011`, 099d421, Akasha `6b12cab6917c474d85ebc922`):
the queue registers only the default-network callback, so losing a spare network no longer marks it 
disconnected. Emulator check passed 2026-12-11. Before it:

Assemble `/tmp` margin (`chg_lightnovelreader_010`, merge 71c7250, Akasha `6b16b67427c59902006acee9`): the
assemble image prepares the Gradle dependency transforms and the build links to them, so the offline
`assembleDebug` peaks at 214,298,624 of 1,073,741,824 `/tmp` bytes (server2 run
`af327050-d68e-48ff-9d8c-970b902f0f96`). The paths name Gradle 9.3.1. Before it:

T001b revalidate cached audio (`chg_lightnovelreader_009`, code bf4b75e and 851d402, archived as
`openspec/changes/archive/2026-12-07-revalidate-cached-audio/`). Play and next-chapter prefetch send the
cached file's SHA-256 as `If-None-Match`; a new file is verified before it replaces the old one,
and a file loaded in the player is not replaced by prefetch. The 3 s limit (Jean's choice) covers the
answer up to the response headers; downloading a replaced file has no total time limit. Before it:

APK build declaration (`chg_lightnovelreader_008`, merge 39a98ec, Akasha `6b142eca8a9434ae7fac7784`):
`docker-vm-builder/declarations/assemble-debug/` builds `assembleDebug` from checksum-pinned SDK
archives and strict Gradle checksums. Proven once offline on server2 (run
`94b75476-305e-4741-aaa4-046371d11fb0`, 30,189,357-byte APK, not returned). The Janus builder that
would run it is not installed. Before it:

T005 Royal Road novel address (`chg_lightnovelreader_007`, code 321a3ee, archived as
`openspec/changes/archive/2026-12-06-royalroad-novel-url/`). `NovelUrlExtractor` maps six Royal Road
chapter and novel path shapes to `https://www.royalroad.com/fiction/<id>[/<slug>]` for both senders
(reader load and reading-list bootstrap); other hosts are unchanged. Bootstrap resends each Royal Road
novel once, from its most recently read local row. Nothing stored on the phone or server was
rewritten; the 77 chapter-shaped server positions are for T295 (`6b148808fe449a8c375125b4`). Before it:

T006b prefetch and offline queue never submit (`chg_lightnovelreader_006`, code
e6d6684, tests 2314670, archived as
`openspec/changes/archive/2026-12-05-prefetch-queue-never-submit/`). Upgrading clears
queued entries without sending them; already-submitted jobs still download. The
unit-test floor moved from 235 to 204 with the retired submission tests. Before it:

Rule for where builds and tests run (`chg_lightnovelreader_005`, f350b99, text approved by Jean):
full unit suite on server2; on the laptop only warm incremental APK builds, named tests in a
warm checkout and, until server2 has a route, targeted emulator checks. Before it:

Temporary server2 test route (`chg_lightnovelreader_004`, Akasha `6b11c27f64d3a4881ad02352`,
archived as `openspec/changes/archive/2026-12-05-server2-docker-test-route/`): pinned
images and downloads, strict route-only dependency checksums, a 235-test floor, and a passing
full suite on server2 (run `d4a0eeaf-ef3a-44a8-b944-ad4d0ca2f0c4`). Before it:

Unit-test repair (`chg_lightnovelreader_003`, 46e10fc): `TtsPlaybackService` loads in JVM tests again; skip controls rechecked on the API 35 emulator.

T006a Play never submits (`chg_lightnovelreader_002`, code 95f626a, archived as
`openspec/changes/archive/2026-12-04-play-never-submits/`). A miss, a lookup
failure or offline shows "not ready yet" with no spinner, submission or queue
write; playback requested before the service connects now waits for it.
Verified on the `Medium_Phone_API_35` emulator against a loopback stub; the
not-yet-connected path was not forced there, and no physical phone was used.

Before it: T002 30-second chapter skip (e2ea27f); Compose, Kotlin and Material 3
foundation; playback speed picker; reading-list bootstrap sync.

## Next tasks

| Order | Task | State |
| --- | --- | --- |
| 1 | Recheck the 0:00 display after re-creating the reader `6b1ce18ea46ab8e979b1cba6` | blocked by `6b1ba894b8214b1d887422b6` |
| 2 | T007 MVP acceptance by Jean `6b1224e782579c0b8b0226c9` | blocked by `6b1ba894b8214b1d887422b6` |
| 3 | Paused (Jean 2026-12-12 6:53 PM CST); the Reading and media Strategist asked to be asked first: auto-play restart after a skip `6b1dc9a7b9ffab8c3104b01d` and the queue and progress line (S2) `6b1d6bf85533424b9ee90382` | paused |
| 4 | Watch the server2 route's `/tmp` headroom `6b13950bc39990c7bbffc30d` | unblocked |

## Findings and risks

1. Cold or full APK builds still cannot be had: the declaration exists, but the Janus builder is
   not installed, so after a Gradle, Android plugin or Kotlin upgrade, or in a fresh clone or
   worktree, no new APK can be built. The declared build now leaves about 859 MB of its 1 GiB
   `/tmp` free on server2; nothing has run on the builder.
2. The server2 route leaves about 237 MB of the 1 GiB `/tmp` limit free
   (peak 836,788,224 bytes, 2026-12-07); a larger suite could exceed it. Dependency
   checksums are verified only in the server2 route, not in laptop or Android Studio builds.
3. The leave-the-reader fix is unit-tested only. Leaving before the service accepts the play is covered by the new tests, but real Android behaviour (service kept after the last unbind, background-start refusal, the notification) waits for a device build (`6b125be45eedd0536cf955e0`, `6b1224e782579c0b8b0226c9`).
4. Android Auto and car on-screen next/previous stay unavailable by design (Strategist S17, reversible with "add car skip buttons").
5. Auto-play now chains chapter after chapter through the service, the saved position follows it and a recreated reader opens on it (all unit-tested only, not tried on a device; the first chain after the reader closes while its own lookup is unfinished still ends at that chapter), but a reader that stays visible still shows its loaded chapter. Unit-tested only; device behaviour, including the one extra fetch after a rotate, is unverified (`6b1224e782579c0b8b0226c9`).
6. A reader re-created while paused showed `0:00 / --:--` once; not rechecked
   (`6b1ce18ea46ab8e979b1cba6`).
7. Before c957ac8 the reading-list bootstrap could send display text as a position; whether the server
   stored any such row was not checked (noted on `6b148808fe449a8c375125b4`).
8. Untracked in the working tree (decision and spec reconciliation `6b14df2413b4e577a6d1a5a9`): `openspec/changes/remove-ondemand-fallback/`
   (stale: its play path is delivered, with different messages),
   `openspec/changes/archive/2026-04-14-bulk-reading-list-sync/`,
   `openspec/specs/bulk-reading-list-sync/`.

Closed since last revision: offline queue after airplane mode and network handover, and the
purged cache folder (both checked on an emulator), and the auto-advance spec question.

## How to update this document

Sources of truth, in order: Akasha, `openspec/specs/`, `README.md`, this file. Refresh with
`git log`, `git ls-remote origin` and the Akasha task list for the project. Revisit on any
merge, install on the Pixel, MVP task change or new declaration from Jean.
