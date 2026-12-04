# LightNovelReader — Project Status

**Last updated:** 2026-12-04 (closeout of (chg_lightnovelreader_002): Play never submits; tests, next tasks and findings refreshed)
**Anchor:** main @ e11b44b
**Status:** active

> Descriptive, not normative. Specs/ADRs/README/Akasha win on conflict;
> disagreement means THIS file is stale.

## At a glance

| Question | State |
| --- | --- |
| MVP | `pre_mvp` (declared by Jean) · evidence: Akasha project "LightNovelReader Android: listening and management" `69cc51b276e7c259b1918250` (definition of done), increment "MVP: listen to multi-voice chapters on the Pixel" `6b1224bf82579c0b8b0226c6` · as of 2026-12-03 |
| Works? | Play uses cached or pre-rendered audio and says "not ready yet" otherwise, without submitting text; 30-second skips work (API 35 emulator, 2026-12-04). Prefetch and the offline queue still submit (T006b). |
| Deployed? | Installed on Jean's Pixel 10 per the Akasha project description; installed build not checked. No build containing the 30-second skip or T006a has been installed there. `app/build.gradle`: versionName 2.0-preview, versionCode 2. |
| Current stage | MVP path: T002 and T006a done 2026-12-04; T005 and T006b are next. |
| Tests | Unit suite 2026-12-04 at 95f626a app sources: 235 tests, 17 failures, all in `SpeedFormatterTest` and `TtsPlaybackServiceClampTest` (Akasha `6b12d6c6917c474d85ebc929`). Focused TTS selection 120/120. Instrumented suite not run. |
| Top risk | The MVP depends on the pipeline side: published multi-voice chapters, chapter fetching (Jean's Nomad job, in progress per Jean 2026-12-03; no task seen), and the tts-api move to server1 without breaking the app's address. |

## What this project is

The Android reader and listening app on Jean's Pixel 10. Chapter fetching and rendering
belong to the pipeline (Akasha project "TTS Rendering Pipeline V2"
`69ea98f833186e158319001e`). The authoritative definition of done is on Akasha project
`69cc51b276e7c259b1918250`.

## Completed stage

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
| 1 | Fix the 17 failing unit tests `6b12d6c6917c474d85ebc929` | unblocked |
| 2 | T006b prefetch and offline queue never submit `6b123b41e4eab86c17c9a540` | unblocked |
| 3 | Offline queue stays disconnected after airplane mode `6b12cab6917c474d85ebc922` | unblocked |
| 4 | T005 Royal Road novel URL `6b0e4fecd9d3a639dc33205b` | unblocked |
| 5 | T001a server validator `6b1224c982579c0b8b0226c7` (pipeline project) | blocked by `6b12c263c32124220d24213f` |
| 6 | T001b revalidate cached audio `6b1224cf82579c0b8b0226c8` | blocked by T001a |
| last | T007 MVP acceptance by Jean `6b1224e782579c0b8b0226c9` | blocked by T005, T006b, T001b, `6b12a8b8106fd0856c0f83fb` |

## Findings and risks

1. The unit suite is red: 17 failures since e2ea27f, by source reading
   (`6b12d6c6917c474d85ebc929`).
2. After airplane mode is switched off the offline queue stayed disconnected
   until the reader was re-created, so Play said "not ready yet" for a rendered
   chapter (emulator, 2 of 2; `6b12cab6917c474d85ebc922`).
3. When Android purges the app cache, `cache/tts_audio` is not recreated and
   downloads fail (seen on a nearly full emulator; `6b125be15eedd0536cf955df`).
4. Unverified: playback appears not to survive leaving the reader, and a
   re-created reader showed `0:00 / --:--` while paused
   (`6b125be45eedd0536cf955e0`).
5. Three canonical specs fail `openspec validate --strict`
   (`chapter-prefetch`, `compose-foundation`, `instrumented-testing`), and
   `exoplayer-playback` describes auto-advance the code does not do
   (`6b125be85eedd0536cf955e1`).
6. Untracked in the working tree: `openspec/changes/remove-ondemand-fallback/`
   (stale: its play path is delivered, with different messages),
   `openspec/changes/archive/2026-04-14-bulk-reading-list-sync/`,
   `openspec/specs/bulk-reading-list-sync/`.

Closed since last revision: `onFallThrough` and the play submission path are
removed.

## How to update this document

Sources of truth, in order: Akasha, `openspec/specs/`, `README.md`, this file. Refresh with
`git log`, `git ls-remote origin` and the Akasha task list for the project. Revisit on any
merge, install on the Pixel, MVP task change or new declaration from Jean.
