# Design: Replay-copy playback identity

## Decisions

### Carry the replay-row ID on every playback candidate

Add an immutable `replayCopyId` field to `NextChapterCandidate`. Use `0` for a canonical candidate and a positive database row ID for a replay-copy candidate; reject negative IDs. Keep the existing constructor as the canonical (`0`) form and add an ID-aware form so existing canonical call sites remain explicit and simple. Chapter URLs, titles, and hosts are playback metadata and never identify a copy.

Pass the active reader session ID into the existing `ChapterPrefetcher` candidate-building path. `ReaderFragment` supplies `ReaderSession.getReplayCopyId()` (zero for canonical sessions); the service-owned prefetch supplies the ID from the candidate that just began playing. `ChapterPrefetcher` puts that value on the immutable candidate it creates. Existing source URL, reader-load generation, service-prefetch generation, and cache-snapshot checks remain in force.

Change `ReaderSession.shouldAcceptPrefetchedCandidate` and `shouldDeliverPrefetchedCandidate` to require the candidate ID and accept only an exact match with the session ID. A canonical session accepts only zero; a copy accepts only its own positive ID. A URL match cannot make a candidate from another identity acceptable.

The service keeps its active reader identity, also using zero for canonical playback. `ReaderFragment` resolves the session ID before its first load, requests the existing service binding, and calls a small service identity setter before allowing that load to proceed. If the ID changes, the setter calls `clearNextChapterCandidate()` before adopting the new ID. That existing clear path cancels the service-prefetch generation and drops the accepted candidate and pending position candidate. Keep the current copy-load clear even when reopening the same copy. If binding or the identity handoff fails, leave the pending load unopened and show the existing bounded service error rather than loading under uncertain identity.

Service candidate acceptance and auto-advance also require the candidate ID to match the active service identity, in addition to the existing current-source and cache-snapshot checks. The accepted candidate's own ID is the identity used for its later save and for the next service-prefetch request. A prefetch callback must still match its captured generation, source chapter, and copy ID before it can install a candidate.

This closes the same-URL case in both directions. Before a reader changes identity, the old reader generation is invalidated and the service clears its candidate and service-owned prefetch before the new chapter load. A late reader callback fails the reader-generation/session-ID checks; a late service callback fails the service generation/identity checks. The canonical row and replay row therefore cannot authorize one another's candidate even when they refer to the same chapter URL.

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

Remove the copy-session refusal from `ReaderSession.shouldAcceptPrefetchedCandidate` and `shouldDeliverPrefetchedCandidate`, replacing it with the exact identity checks above. In `ReaderFragment`, pass the copy ID to its existing reader-owned prefetch and candidate handoff. Preserve `ChapterHandoff` source/next URL and generation checks, the confirmed cache snapshot requirement, and the service's identity check. Copy loads still wait for the service clear before loading; make the same identity-switch barrier apply when moving from a copy to a canonical reader or between different copies.

The copy session's chapter display remains on its loaded chapter while audio advances. The service does not navigate the visible fragment. Existing manual playback remains unchanged.

### Keep notification and neighbor-link behavior

Keep the current canonical-only notification-title lookup by chapter URL. For a copy this may display the canonical novel's title, which is acceptable and avoids adding a copy-title lookup to the service. Retain the existing `Light Novel Reader` fallback.

`NextChapterCandidate` continues carrying the parser's previous and next neighbor URLs. A confirmed copy advance passes those values to `saveReplayCopyPosition`, which writes the copy row's replay previous/next columns. The row's remembered start, canonical row, and canonical neighbor fields are untouched.

No database schema/version, `ReadingPositionRepository`, reading-position sync, bootstrap sync, backup/export, or paused auto-play follow-up changes are part of this design. In particular, the seek/skip/timed-sleep restart gap and queued-prefetch S2 remain out of scope.

## Spec delta

Update `replay-copy-library` requirement **Copy sessions cannot auto-advance through playback candidates** to permit the existing confirmed candidate flow only when reader, candidate, and service identities match. Specify the row-ID-only confirmed save, zero-row silent/logged no-op, symmetric identity-switch clear, and unchanged manual playback behavior.

Update `exoplayer-playback` requirements **Reader-owned revision-bound next-chapter handoff**, **Candidate source and cache revision govern natural advance**, and **Handoff lifetime and reader-position boundary** to carry and check the candidate identity, preserve the service-owned one-ahead chain inside a copy, and select the copy-only save after actual playback begins. Keep cache revision, direct-next, service lifecycle, visible-reader, and canonical-save requirements intact. Do not add a `reading-position-sync` or `bulk-reading-list-sync` delta.

The README and replay-copy specification will say that the server2 JVM suite does not execute the Android service, the actual SQLite copy-row save, or screen-off listening. Those behaviors are covered only by phone checks; real-device behavior remains unverified until those checks are performed.

## Verification plan

Use JVM unit tests only, against production decisions and seams. No new dependency, Gradle change, `androidTest`, or Robolectric is needed; `app/build.gradle` returns default values for `android.*` calls. Extend:

- `ReaderSessionTest` for canonical-zero and exact positive-ID acceptance/delivery, including same-URL mismatches.
- `ChapterPrefetcherTest` for preserving the supplied identity on a confirmed candidate.
- `ChapterAutoAdvancePolicyTest` for service identity changes and stale callback rejection, ID propagation through service-owned prefetch, save-after-actual-start ordering, copy-only `saveReplayCopyPosition` arguments, zero affected rows with no repository fallback, and unchanged canonical persistence.
- `ReaderFragmentIntegrationOrderTest` for pre-load identity clearing, candidate identity checks, and the separate reader-copy save from the canonical repository path.

`ReaderFragmentIntegrationOrderTest` is the source-text test that reads both `ReaderFragment.java` and `TtsPlaybackService.java`. Re-read its marker pairs after edits and keep each end marker after its start marker. Update these checks:

- `saveReadingPosition_calledAfterPrefetch_andBeforeNotesRestoration`: retain the prefetch → position persistence → notes order while recognizing the ID-aware prefetch call and the canonical-only repository branch.
- `readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges`: assert identity changes use the service clear/generation invalidation path, while view teardown still releases only reader-owned work.
- `copyEntryClearsServiceCandidateBeforeLoading`: cover copy-to-canonical, canonical-to-copy, and copy-to-copy barriers, including equal URLs; update the service acceptance block bounded by `public boolean setNextChapterCandidate(` and `public void clearNextChapterCandidate(` to require identity as well as source/cache validity.
- `copySessionDoesNotTouchSharedPositionFiles`: retain the reader's canonical-only repository and no-shared-files assertions; add a bounded service save-branch check proving the copy-ID branch calls the replay-row method and cannot reach the repository branch.

`BackupRestoreDocumentationTest.settingsRestoreSuccessUsesExactMessageAndClearsTransientReaderNavigation` also reads `ReaderFragment.java`, but only checks that the copy ID remains in saved instance state; that source location is unchanged and needs no marker update. The source-text search found no tests that read `ReaderSession.java` or `ChapterPrefetcher.java`; `ReaderSessionTest` and `ChapterPrefetcherTest` exercise production code directly.

The current source-count gate reports 357 declared JVM tests using `scripts/server2_result_gate.py`'s `TEST_ANNOTATION` expression. In Implementation, recount that same inventory after adding tests and set both `MIN_EXECUTED_TESTS` and the README count to the exact resulting value. The Overlord runs the full suite on server2 against the exact implementation commit. No Gradle task, test, emulator, or adb command runs on this laptop. Nothing is compiled here. The server2 suite does not prove real service behavior, SQLite row updates, or screen-off listening; those remain phone-check-only and are added to the T007 closeout checks by the Overlord.
