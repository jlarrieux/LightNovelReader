# LightNovelReader — Project Status

**Last updated:** 2026-12-04 (closeout of chg_lightnovelreader_001: T002 30-second skip merged; next tasks and findings refreshed)
**Anchor:** main @ 6b50794
**Status:** active

> Descriptive, not normative. Specs/ADRs/README/Akasha win on conflict;
> disagreement means THIS file is stale.

## At a glance

| Question | State |
| --- | --- |
| MVP | `pre_mvp` (declared by Jean) · evidence: Akasha project "LightNovelReader Android: listening and management" `69cc51b276e7c259b1918250` (definition of done), increment "MVP: listen to multi-voice chapters on the Pixel" `6b1224bf82579c0b8b0226c6` · as of 2026-12-03 |
| Works? | Plays pre-rendered chapter audio; 30-second skip back and forward from the reader, notification, lock screen and media keys (API 35 emulator, 2026-12-03). On-demand submissions from the app are refused by the server (Akasha `6b121c8282579c0b8b0226ad`, split into T006a/T006b). |
| Deployed? | Installed on Jean's Pixel 10 per the Akasha project description; installed build not checked. No build containing the 30-second skip has been installed there. `app/build.gradle`: versionName 2.0-preview, versionCode 2. |
| Current stage | MVP path: T002 done 2026-12-04; T005 and T006a are next. |
| Tests | `ChapterSkipPolicyTest` 6/6 and an emulator run of the skip controls (2026-12-03 CST). Full unit and instrumented suites not run (server2 cannot run Gradle, Akasha `6b11c27f64d3a4881ad02352`). |
| Top risk | The MVP depends on the pipeline side: published multi-voice chapters, chapter fetching (Jean's Nomad job, in progress per Jean 2026-12-03; no task seen), and the tts-api move to server1 without breaking the app's address. |

## What this project is

The Android reader and listening app on Jean's Pixel 10. Chapter fetching and rendering
belong to the pipeline (Akasha project "TTS Rendering Pipeline V2"
`69ea98f833186e158319001e`). The authoritative definition of done is on Akasha project
`69cc51b276e7c259b1918250`.

## Completed stage

T002 30-second chapter skip (`chg_lightnovelreader_001`, code e2ea27f, archived as
`openspec/changes/archive/2026-12-04-add-thirty-second-skip/`). Verified on the
`Medium_Phone_API_35` emulator against a loopback stub; not on a physical device or a
real Bluetooth control. A forward skip past the end of a chapter ends playback.

Before it: Compose, Kotlin and Material 3 foundation; pre-rendered-audio lookup in the
TTS job path; playback speed picker; reading-list bootstrap sync.

## Next tasks

| Order | Task | State |
| --- | --- | --- |
| 1 | T005 Royal Road novel URL `6b0e4fecd9d3a639dc33205b` | unblocked |
| 2 | T006a play never submits, show "not ready yet" `6b123b41e4eab86c17c9a53f` | unblocked |
| 3 | T006b prefetch and offline queue never submit `6b123b41e4eab86c17c9a540` | blocked by T006a |
| 4 | T001a server validator `6b1224c982579c0b8b0226c7` (pipeline project) | unblocked |
| 5 | T001b revalidate cached audio `6b1224cf82579c0b8b0226c8` | blocked by T001a |
| — | T218b tts-api cut-over to server1 `6b116c711f1b9dd0b7047f96` (pipeline project) | in progress, another Overlord |
| last | T007 MVP acceptance by Jean `6b1224e782579c0b8b0226c9` | blocked by T005, T006a, T006b, T001b, T218b |

## Findings and risks

1. `onFallThrough` is still in `tts/TtsJobClient.java` at 6b50794, although Akasha
   `69e14a5eeb7cabb6bae614af` (remove on-demand fallback) is done. T006a covers it.
2. When Android purges the app cache, `cache/tts_audio` is not recreated and downloads
   fail (seen on a nearly full emulator; Akasha `6b125be15eedd0536cf955df`).
3. Unverified: playback appears not to survive leaving the reader, and a re-created
   reader showed `0:00 / --:--` while paused (Akasha `6b125be45eedd0536cf955e0`).
4. Three canonical specs fail `openspec validate --strict`, and
   `openspec/specs/exoplayer-playback/spec.md` describes auto-advance that
   `handleChapterCompletion()` does not do (Akasha `6b125be85eedd0536cf955e1`).
5. Untracked in the working tree: `openspec/changes/remove-ondemand-fallback/`,
   `openspec/changes/archive/2026-04-14-bulk-reading-list-sync/`,
   `openspec/specs/bulk-reading-list-sync/`.

Closed since last revision: local `main` was far ahead of `origin`; it has been pushed.

## How to update this document

Sources of truth, in order: Akasha, `openspec/specs/`, `README.md`, this file. Refresh with
`git log`, `git ls-remote origin` and the Akasha task list for the project. Revisit on any
merge, install on the Pixel, MVP task change or new declaration from Jean.
