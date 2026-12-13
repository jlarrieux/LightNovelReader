# Replay-copy playback identity

## Why

Replay-copy reader sessions currently disable next-chapter prefetch and candidate handoff. That guard prevents a playback-service auto-advance from saving the replay chapter through `ReadingPositionRepository`, which selects canonical reading-position state. `NextChapterCandidate` has no replay-copy row ID, and `TtsPlaybackService.onReadingPositionAdvanced()` always takes the canonical save path. As a result, replay-copy playback can play a chapter manually but cannot continue through a confirmed cached next chapter without risking a write to the canonical novel.

The replay-copy row already owns its chapter URL, chapter label, timestamp, and previous/next links. Playback needs to retain that row identity across fragment-owned prefetch, the service's candidate handoff, and service-owned prefetch after an advance so an automatically started chapter updates only the same replay-copy row.

## What Changes

- Allow replay-copy sessions to use the existing one-chapter prefetch and auto-advance candidate flow.
- Carry the replay-copy row ID with replay-copy playback candidates, including candidates produced by the playback service while chaining through later chapters.
- After a replay-bound candidate actually starts playing, persist its position and neighboring links through the replay-specific database operation keyed by that row ID. Do not route replay-copy writes through canonical reading-position persistence or sync.
- Keep canonical playback on its current position-save path. Preserve the existing behavior when a next chapter has no confirmed cached audio: playback stops at the current chapter rather than generating audio or skipping ahead.
- Retain the existing candidate invalidation and generation checks so stale prefetch results cannot install a candidate for a different replay-copy session.

No database schema migration, audio-cache identity change, server endpoint, or new user control is needed. Manual replay-copy playback remains available as it is today.

## Capabilities

### Modified Capabilities

- `replay-copy-library` — replace the rule that forbids copy-session auto-advance with a rule that binds accepted playback candidates to the copy row and saves confirmed advances only to that row.
- `exoplayer-playback` — extend candidate identity and the confirmed auto-advance position write to support replay-copy sessions while preserving the canonical path.

## Impact

- `NextChapterCandidate` and the reader/service prefetch handoff need to retain optional replay-copy identity.
- `ReaderFragment` needs to permit copy-bound prefetch and handoff while retaining session and candidate invalidation guards.
- `TtsPlaybackService` needs to select replay-row persistence for a copy-bound candidate and preserve the identity for its own subsequent prefetch; canonical candidates continue using `ReadingPositionRepository`.
- Replay-copy and playback specs and regression coverage need to distinguish copy-row writes from canonical writes, including the reader's source-order assertions in `ReaderFragmentIntegrationOrderTest`.

## Out of Scope

- Changing manual playback, chapter parsing, cache keys, voice/provider selection, cache freshness, or audio generation behavior.
- Syncing replay-copy positions to the server or including them in canonical cloud/Drive position flows.
- Adding a playback queue, deeper-than-one-chapter prefetch, or new playback controls.
