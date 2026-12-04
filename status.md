# LightNovelReader — Project Status

**Last updated:** 2026-12-03 (first version: pre_mvp declaration, MVP task path, T002 launch prep)
**Anchor:** main @ 1a93fb5
**Status:** active

> Descriptive, not normative. Specs/ADRs/README/Akasha win on conflict;
> disagreement means THIS file is stale.

## At a glance

| Question | State |
| --- | --- |
| MVP | `pre_mvp` (declared by Jean) · evidence: Akasha project "LightNovelReader Android: listening and management" `69cc51b276e7c259b1918250` (definition of done), increment "MVP: listen to multi-voice chapters on the Pixel" `6b1224bf82579c0b8b0226c6` · as of 2026-12-03 |
| Works? | Plays pre-rendered chapter audio (source read; not exercised for this revision). On-demand submissions from the app are refused by the server (Akasha `6b121c8282579c0b8b0226ad`). |
| Deployed? | Installed on Jean's Pixel 10 per the Akasha project description; installed build not checked. `app/build.gradle`: versionName 2.0-preview, versionCode 2. |
| Current stage | MVP path defined 2026-12-03; no MVP task started. |
| Tests | Not run for this revision. |
| Top risk | The MVP depends on the pipeline side: published multi-voice chapters, chapter fetching (Jean's Nomad job, in progress per Jean 2026-12-03; no task seen), and the tts-api move to server1 without breaking the app's address. |

## What this project is

The Android reader and listening app on Jean's Pixel 10. Chapter fetching and rendering
belong to the pipeline (Akasha project "TTS Rendering Pipeline V2"
`69ea98f833186e158319001e`). The authoritative definition of done is on Akasha project
`69cc51b276e7c259b1918250`.

## Completed stage

At 1a93fb5: Compose, Kotlin and Material 3 foundation; pre-rendered-audio lookup in the
TTS job path; playback speed picker; reading-list bootstrap sync.

## Next tasks

| Order | Task | State |
| --- | --- | --- |
| 1 | T002 30-second skip `6b0e43d7d59ee7d856150ef3` | unblocked |
| 2 | T005 Royal Road novel URL `6b0e4fecd9d3a639dc33205b` | unblocked |
| 3 | T006 remove synthesis submissions, show "not ready yet" `6b121c8282579c0b8b0226ad` | unblocked |
| 4 | T001a server validator `6b1224c982579c0b8b0226c7` (pipeline project) | unblocked |
| 5 | T001b revalidate cached audio `6b1224cf82579c0b8b0226c8` | blocked by T001a |
| — | T218b tts-api cut-over to server1 `6b116c711f1b9dd0b7047f96` (pipeline project) | in progress, another Overlord |
| last | T007 MVP acceptance by Jean `6b1224e782579c0b8b0226c9` | blocked by T002, T005, T006, T001b, T218b |

## Findings and risks

1. `origin/main` is at 74fedc6; local main is 21 commits ahead (`git ls-remote`, 2026-12-03).
2. Akasha `69e14a5eeb7cabb6bae614af` (remove on-demand fallback) is done, but
   `onFallThrough` is still in `tts/TtsJobClient.java:482` at 1a93fb5. T006 covers it.
3. `openspec/specs/exoplayer-playback/spec.md` describes auto-advance;
   `TtsPlaybackService.handleChapterCompletion()` only stops the player at 1a93fb5.
4. Untracked in the working tree: `openspec/changes/remove-ondemand-fallback/`,
   `openspec/changes/archive/2026-04-14-bulk-reading-list-sync/`,
   `openspec/specs/bulk-reading-list-sync/`.

## How to update this document

Sources of truth, in order: Akasha, `openspec/specs/`, `README.md`, this file. Refresh with
`git log`, `git ls-remote origin` and the Akasha task list for the project. Revisit on any
merge, install on the Pixel, MVP task change or new declaration from Jean.
