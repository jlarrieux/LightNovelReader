# Design: Replay-copy playback identity

## Decisions

### Carry the replay-row ID on every playback candidate

Add an immutable `replayCopyId` field to `NextChapterCandidate`. Use `0` for a canonical candidate and a positive database row ID for a replay-copy candidate; reject negative IDs. Keep the existing constructor as the canonical (`0`) form and add an ID-aware form so existing canonical call sites remain explicit and simple. Chapter URLs, titles, and hosts are playback metadata and never identify a copy.

Pass the active reader session ID into the existing `ChapterPrefetcher` candidate-building path. `ReaderFragment` supplies `ReaderSession.getReplayCopyId()` (zero for canonical sessions); the service-owned prefetch supplies the ID from the candidate that just began playing. `ChapterPrefetcher` puts that value on the immutable candidate it creates. Existing source URL, reader-load generation, service-prefetch generation, and cache-snapshot checks remain in force.

Change `ReaderSession.shouldAcceptPrefetchedCandidate` and `shouldDeliverPrefetchedCandidate` to require the candidate ID and accept only an exact match with the session ID. A canonical session accepts only zero; a copy accepts only its own positive ID. A URL match cannot make a candidate from another identity acceptable.

The service tracks two identities: the identity of the last reader bound to the service and the identity of the playback session currently producing audio. An unset reader identity is distinct from canonical ID `0`; the service rejects candidates until a reader identity has been explicitly installed. On every actual reader-identity switch, the setter clears the accepted candidate, pending position candidate, and service-owned prefetch before adopting the new ID. This is symmetric for canonical-to-copy, copy-to-canonical, and copy-to-copy switches. Keep the existing copy-load clear even when reopening the same copy.

`ReaderFragment` invalidates its reader-owned handoff and prefetch before requesting the binding/identity handoff. Candidate delivery stays disabled until the service confirms the reader identity and the clear is complete. The copy load remains gated as it is today: it opens only after the service is bound and the copy candidate clear succeeds; on failure it remains unopened and uses the existing bounded copy/service error. Canonical chapter loads are never held for service binding or identity acknowledgement, including on a copy-to-canonical switch. A canonical reader loads, restores, and reads through the existing path even if binding is absent or slow. It hands no automatic-advance candidate to the service until the service has bound and acknowledged canonical ID `0`; if binding never comes, the reader retains its existing manual-play path and has no auto-advance candidate.

A reader's manual play request carries that reader's ID. The service stamps `playingSessionIdentity` only when that request actually starts playing. When an accepted next-chapter candidate starts playing, the service stamps the candidate's ID instead. Binding a different reader never relabels audio already playing: while copy A audio plays, opening the canonical reader or copy B changes the bound-reader identity and clears the old candidate/prefetch, but leaves the playback-session identity as copy A. A new reader's candidate is accepted, advanced, and saved only when its ID matches both the explicitly bound reader identity and `playingSessionIdentity`, and the existing current-source and cache-snapshot checks pass. An unset or mismatched identity fails closed with a bounded log line and no candidate installation, advance, or save.

This prevents a same-URL handoff from transferring ownership just because the source URL still matches. With copy audio playing, a canonical reader may show the player state, but its same-URL candidate is rejected; the same holds for canonical audio with a copy reader and copy A audio with copy B. The user can tap Play in the newly bound reader to issue a new play request; only after that request actually starts does playback ownership move to the new reader identity. Until then the old audio remains associated with its original identity and cannot be advanced or saved through the new reader. Pause/resume retain the current playback identity. Explicit stop, end of chapter without an eligible candidate, player error, loaded-audio release/replacement, and service destruction reset it; an accepted candidate that starts playing establishes its own identity.

A service-prefetch callback must still match its captured generation and source chapter, and its candidate ID must match the playing session and current reader identities before it can be installed. The accepted candidate's ID is also used for its save and the next service-prefetch request. Reader-generation checks reject late reader callbacks; service generation and both identity checks reject late service callbacks. Canonical and replay rows therefore cannot authorize one another's candidate even when they refer to the same chapter URL.

### Route a confirmed copy advance only to its row

Keep the existing player callback as the point where a position is saved: `pendingReadingPositionCandidate` is written only after the accepted candidate reports that playback actually started. In `onReadingPositionAdvanced`, branch on the candidate ID before obtaining or calling `ReadingPositionRepository`:

- A positive copy ID calls `NovelDatabaseHelper.saveReplayCopyPosition` with that ID, the candidate chapter URL and label, the current timestamp, and the candidate's previous/next neighbor URLs.
- A zero ID follows the current `ReadingPositionRepository.saveReadingPosition` path unchanged.

The replay-row method already updates by row ID while requiring a linked, initialized copy. Its integer result is the affected-row count. A result of zero means no eligible copy row was updated (including deletion while audio was playing): log one line and return. Do not create a repository, fall through to the canonical save, or retry by title or URL. Runtime failures remain contained by the service's existing callback error handling and also do not fall back.

The copy branch never calls `ReadingPositionRepository`, so it cannot touch the shared position files, canonical row or notes, server position sync, or cloud/Drive backup. It changes only the copy's current URL, label when available, last-read timestamp, and replay previous/next-link columns. It leaves the remembered start URL unchanged. A canonical candidate continues to save exactly as before.

### Continue one-ahead prefetch inside a copy

Keep the existing service-owned `ChapterPrefetcher` lifecycle and limit. It starts only after an accepted auto-advance candidate actually begins playing, follows only that candidate's direct `nextNeighborUrl`, and offers at most one confirmed cached candidate. Carry the playing candidate's `replayCopyId` through this request and onto the next candidate. Do not add synthesis work, a server call kind, a queue, deeper prefetch, or a setting.

Preserve cancellation and release on explicit navigation or identity change, provider replacement, end-of-chapter sleep, timed sleep, stop, no-ready-candidate completion, player error, loaded-audio replacement, and service destruction. Reader and service prefetchers remain separate owners with independent generations; destroying the reader does not cancel the screen-off service request.

### Let copy readers hand off candidates

Remove the copy-session refusal from `ReaderSession.shouldAcceptPrefetchedCandidate` and `shouldDeliverPrefetchedCandidate`, replacing it with exact candidate/session identity checks; delivery also requires a bound service and completed identity handoff. In `ReaderFragment`, pass the session ID to its existing reader-owned prefetch and candidate handoff. Preserve `ChapterHandoff` source/next URL and generation checks, the confirmed cache snapshot requirement, and the service's bound-reader plus playing-session checks. Copy loads still wait for the service clear before loading. On any identity switch, candidate delivery waits for the service handoff, but a canonical chapter content load never waits for service binding; moving to a copy retains the existing copy-load gate. The copy session can now hand off a candidate because the candidate's immutable ID selects the copy-row save after playback actually starts, while the service refuses a different identity even when its URL matches.

The copy session's chapter display remains on its loaded chapter while audio advances. The service does not navigate the visible fragment. Existing manual playback remains unchanged.

### Keep notification and neighbor-link behavior

Keep the current canonical-only notification-title lookup by chapter URL. For a copy this may display the canonical novel's title, which is acceptable and avoids adding a copy-title lookup to the service. Retain the existing `Light Novel Reader` fallback.

`NextChapterCandidate` continues carrying the parser's previous and next neighbor URLs. A confirmed copy advance passes those values to `saveReplayCopyPosition`, which writes the copy row's replay previous/next columns. The row's remembered start, canonical row, and canonical neighbor fields are untouched.

No database schema/version, `ReadingPositionRepository`, reading-position sync, bootstrap sync, backup/export, or paused auto-play follow-up changes are part of this design. In particular, the seek/skip/timed-sleep restart gap and queued-prefetch S2 remain out of scope.

## Spec delta

Update `replay-copy-library` requirement **Copy sessions cannot auto-advance through playback candidates** to permit the existing confirmed candidate flow only when reader, candidate, and service identities match. Specify the row-ID-only confirmed save, zero-row silent/logged no-op, symmetric identity-switch clear, and unchanged manual playback behavior.

Update `exoplayer-playback` requirements **Reader-owned revision-bound next-chapter handoff**, **Candidate source and cache revision govern natural advance**, and **Handoff lifetime and reader-position boundary** to carry and check the candidate identity, preserve the service-owned one-ahead chain inside a copy, and select the copy-only save after actual playback begins. Keep cache revision, direct-next, service lifecycle, visible-reader, and canonical-save requirements intact. Do not add a `reading-position-sync` or `bulk-reading-list-sync` delta.

The README and replay-copy specification will state plainly that the server2 JVM suite does not execute the real playback service, the actual SQLite copy-row save, or screen-off listening. These behaviors are covered only by phone checks that the Overlord adds to T007; they are not proven by the server2 suite.

## Verification plan

Use JVM unit tests only, against production decisions and seams. No new dependency, Gradle change, `androidTest`, or Robolectric is needed; `app/build.gradle` returns default values for `android.*` calls. Keep `ReaderSession.shouldAcceptPrefetchedCandidate` and `shouldDeliverPrefetchedCandidate` as the Android-free reader identity decision seams. Exercise the service identity boundary through `TtsPlaybackService.setReaderIdentity`, `setNextChapterCandidate`, the confirmed-playback callback, `onReadingPositionAdvanced`, and service-prefetch callback in the existing `ChapterAutoAdvancePolicyTest`; factor identity compatibility into a small pure policy only if needed to make that decision directly testable. Extend:

- `ReaderSessionTest` for canonical-zero and exact positive-ID acceptance/delivery, including same-URL mismatches.
- `ChapterPrefetcherTest` for preserving the supplied identity on a confirmed candidate.
- `ChapterAutoAdvancePolicyTest` for service identity changes and stale callback rejection, ID propagation through service-owned prefetch, save-after-actual-start ordering, copy-only `saveReplayCopyPosition` arguments, zero affected rows with no repository fallback, unchanged canonical persistence, and same-URL cross-identity rejection. Give the three cases explicit tests: `copyPlaybackRejectsCanonicalCandidateForSameChapterUrl`, `canonicalPlaybackRejectsCopyCandidateForSameChapterUrl`, and `copyPlaybackRejectsOtherCopyCandidateForSameChapterUrl`. Also verify that opening another identity does not relabel active audio, while a new manual play request changes the playback identity only after it starts.
- `ReaderFragmentIntegrationOrderTest` for pre-load identity clearing, candidate identity checks, and the separate reader-copy save from the canonical repository path.

The source-text audit found two existing tests that read changed paths. `ReaderFragmentIntegrationOrderTest` reads both `ReaderFragment.java` and `TtsPlaybackService.java`; re-read its marker pairs after edits and keep each end marker after its start marker. Update these checks:

- `saveReadingPosition_calledAfterPrefetch_andBeforeNotesRestoration`: retain the prefetch → position persistence → notes order while recognizing the ID-aware prefetch call and the canonical-only repository branch.
- `readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges`: assert identity changes use the service clear/generation invalidation path, while view teardown still releases only reader-owned work.
- `copyEntryClearsServiceCandidateBeforeLoading`: cover copy-to-canonical, canonical-to-copy, and copy-to-copy identity handoffs, including equal URLs; assert that copy loads still wait for the clear while canonical loads do not wait for binding; update the service acceptance block bounded by `public boolean setNextChapterCandidate(` and `public void clearNextChapterCandidate(` to require bound-reader and playing-session identity as well as source/cache validity.
- `copySessionDoesNotTouchSharedPositionFiles`: retain the reader's canonical-only repository and no-shared-files assertions; add a bounded service save-branch check proving the copy-ID branch calls the replay-row method, detects a zero affected-row count as a logged no-op, and cannot reach the repository branch.

`BackupRestoreDocumentationTest.settingsRestoreSuccessUsesExactMessageAndClearsTransientReaderNavigation` also reads `ReaderFragment.java`; its saved-copy-ID assertion remains on an unchanged source line and needs no marker change. Its `readmeStatesInventoryAndSQLiteVerificationBoundary` check reads the README and must be updated for the explicit server2-versus-phone verification wording and final declared-test inventory. The source-text search found no other tests that read the changed reader/service Java files; `ReaderSessionTest`, `ChapterPrefetcherTest`, and `ChapterAutoAdvancePolicyTest` exercise production code directly.

The current source-count gate reports 357 declared JVM tests using `scripts/server2_result_gate.py`'s `TEST_ANNOTATION` expression. In Implementation, recount that same inventory after adding tests and set both `MIN_EXECUTED_TESTS` and the README count to the exact resulting value. The Overlord runs the full suite on server2 against the exact implementation commit. No Gradle task, test, emulator, or adb command runs on this laptop. Nothing is compiled here. The server2 suite does not execute the real playback service, the actual SQLite copy-row save, or screen-off listening; only phone checks added by the Overlord to T007 cover those behaviors.
