# Tasks: Replay-copy playback identity

## Deliverables

- `openspec/changes/replay-copy-playback-identity/tasks.md` update completed task checkboxes only during Implementation and commit that path by itself before ownership capture
- `app/src/main/java/com/jeannius/lightnovelreader/tts/NextChapterCandidate.java` carry immutable canonical or replay-copy identity on each candidate
- `app/src/main/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcher.java` preserve the supplied reader or playback identity on confirmed candidates
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java` bind candidate acceptance, playback identity, copy-only position saves, and service-owned prefetch to the replay row ID
- `app/src/main/java/com/jeannius/lightnovelreader/reader/ReaderSession.java` accept and deliver only candidates matching the session identity
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java` coordinate identity handoff, pre-load invalidation, copy-load gating, and identity-aware candidate delivery
- `app/src/test/java/com/jeannius/lightnovelreader/reader/ReaderSessionTest.java` cover canonical-zero and exact positive-ID session decisions
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcherTest.java` cover replay identity on confirmed prefetch candidates
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterAutoAdvancePolicyTest.java` cover service identity, confirmed saves, and copy continuation
- `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java` update source-text marker checks for changed reader and service code
- `app/src/test/java/com/jeannius/lightnovelreader/utils/BackupRestoreDocumentationTest.java` update README inventory and verification-boundary assertions
- `scripts/server2_result_gate.py` set the executed-test floor to the final declared test count
- `README.md` (checklist: readme) describe copy playback and the JVM versus phone verification boundary
- `openspec/changes/replay-copy-playback-identity/evidence/derived-akasha-reconciliation.json` record the supplied origin, destination, and empty findings
- `openspec/changes/replay-copy-playback-identity/evidence/checklist-owned-paths.json` contain the exact canonical ownership-capture record

## Tasks

- [x] Add immutable `replayCopyId` to each next-chapter candidate, using zero for canonical playback and a positive replay-row ID for a copy; preserve the existing constructor as the canonical form, add the ID-aware form, and reject negative IDs. Pass the reader session ID through reader-owned prefetch and the started candidate's ID through service-owned prefetch. Update `ReaderSession` candidate decisions to require an exact identity match, including same-URL cases.
- [x] Track the bound-reader identity separately from the identity of audio currently playing. Keep unset distinct from canonical zero and fail closed until a reader installs an identity in a new service lifetime. Clear the accepted candidate, pending position candidate, and service-owned prefetch before installing a different reader identity; cover canonical-to-copy, copy-to-canonical, and copy-to-copy switches. Stamp playback identity only after manual or accepted-candidate playback actually starts; retain it on pause/resume and reset it on the existing stop, error, audio-replacement, and destruction paths. Preserve identities and service-owned work across reader unbind, and keep copy loading gated on clear and identity acknowledgement while canonical loads remain independent of service binding.
- [x] Route a position save only after the service confirms that the accepted candidate actually started. For a positive ID, call only the existing replay-row save by row ID with the candidate URL, label, timestamp, and neighbor links. A zero-row result logs and returns without a canonical fallback. Keep the zero-ID canonical repository path unchanged, including its existing sync behavior; the copy path must not call the repository or sync client, access shared position files, update canonical state or notes, or trigger backup.
- [x] Continue the existing service-owned one-chapter-ahead prefetch inside a copy session by propagating the started candidate's ID to every candidate it creates. Preserve direct-next-only lookup, cache confirmation, independent reader and service owners, and all existing cancellation, generation, queue-lease, and stop-path behavior. Keep manual playback on the shared URL, text, and voice cache identity, leave the visible reader on its loaded chapter, and keep canonical-only notification-title lookup with the existing generic fallback. Do not add a setting, call kind, queue, database version, dependency, Gradle change, androidTest, or Robolectric; leave sync, backup/export, paused auto-play follow-ups, and queued prefetch S2 out of scope.
- [x] Add exactly ten new JVM test declarations: `ChapterPrefetcherTest#chapterPrefetcherPreservesReplayCopyIdentityOnConfirmedCandidate`; and in `ChapterAutoAdvancePolicyTest`, `copyPlaybackRejectsCanonicalCandidateForSameChapterUrl`, `canonicalPlaybackRejectsCopyCandidateForSameChapterUrl`, `copyPlaybackRejectsOtherCopyCandidateForSameChapterUrl`, `serviceOwnedCandidateIsAcceptedAfterReaderUnbindWhenIdentityMatchesPlayingSession`, `serviceOwnedCandidateIsRejectedAfterReaderUnbindWhenInheritedIdentityDiffersFromPlayingSession`, `openingAnotherIdentityDoesNotRelabelAudioUntilManualPlaybackStarts`, `copyCandidateSaveUsesReplayRowOnlyAndZeroRowsDoNotFallBack`, `canonicalCandidateStillSavesThroughReadingPositionRepository`, and `serviceOwnedPrefetchCarriesCopyIdentityToNextCandidate`. Update the existing `ReaderSessionTest#rejectsCopyPrefetchCandidatesAndDelivery` test to exercise exact-match acceptance and mismatch rejection without adding a declaration. Extend `ChapterAutoAdvancePolicyTest#serviceCommitsStartedCandidateOnceAndContainsPositionWriteFailure` to prove preparation and play request do not save, then the actual-start callback saves once. Use production seams; these JVM tests do not execute the real playback service, actual SQLite copy-row save, or screen-off listening.
- [x] Update `ReaderFragmentIntegrationOrderTest` source checks for identity-aware prefetch and the canonical-only reader save branch; symmetric identity-switch invalidation; copy-load acknowledgement versus non-blocking canonical loads; and the service's bound-reader, playing-session, source, and cache checks. Extend its copy-position check to inspect the bounded service save branch for row-ID-only persistence and logged zero-row no-op with no repository fallback. Re-read every source-text marker pair and ensure each end marker is declared after its start marker. `BackupRestoreDocumentationTest#settingsRestoreSuccessUsesExactMessageAndClearsTransientReaderNavigation` still reads `ReaderFragment.java`, but its saved-copy-ID substring remains unchanged; update `BackupRestoreDocumentationTest#readmeStatesInventoryAndSQLiteVerificationBoundary` for the new count and phone-only wording, checking every asserted phrase as a substring of the README text it reads.
- [x] Update the README with the shipped copy auto-advance behavior and state plainly that the server2 JVM suite does not execute the real playback service, actual SQLite copy-row save, or screen-off listening; only phone checks cover those behaviors, which the Overlord adds to T007. Keep the already-approved spec's boundary statement intact and repeat it in every handoff. Recount all Java and Kotlin test sources with the exact gate expression `re.compile(r'(?m)^[ \t]*@Test\b')`: the current inventory is 357 declarations in 34 files and the ten planned additions make the expected floor 367. Set `MIN_EXECUTED_TESTS` to 367 and keep the README inventory and documentation-test assertion at 367. Use `PYTHONDONTWRITEBYTECODE=1` or plain grep for the recount; do not run Gradle or tests on this laptop.
- [x] Write `evidence/derived-akasha-reconciliation.json` as valid JSON with a trailing newline and exactly this document, then validate it with `python3 -m json.tool` and post it once. Do not infer or change the supplied Akasha facts.

  ```json
  {
    "schema_version": 1,
    "change_id": "chg_lightnovelreader_028",
    "origin": {
      "reference_state": "present",
      "task_id": "6b1d770febaf4ed0511870f7",
      "closeout_outcome": {"kind": "delivered"}
    },
    "destination": {
      "scope": "project",
      "project_id": "69cc51b276e7c259b1918250"
    },
    "findings": []
  }
  ```
- [x] Before handoff, statically review imports, signatures, and Android resource IDs; use static imports for every assertion and mock helper. Any test helper called more than once must use unnamed `TemporaryFolder.newFolder()` or `newFile()` calls. Do not run Gradle, unit tests, emulator, or adb locally; report tests as not run, and state that nothing was compiled and real-device behavior is unverified. After implementation tasks are complete, change only completed task markers from `- [ ]` to `- [x]`, then commit `tasks.md` in its own commit, staging that exact path only. Complete this checkbox-only commit before ownership capture and leave Task 10 unchecked.

## Overlord-only ownership closeout

- [ ] Task 10 — On the final tree after the completed-task checkbox commit, run `capture_commit_ownership(repo_root, change_id, known_mixed_paths=())` through the existing library seam, reporting any identified sharing only through `known_mixed_paths`. Publish the exact canonical bytes from `result.record_path` as `evidence/checklist-owned-paths.json`. The implementer performs capture and publication before final review; the Overlord checks this closeout row only when checking it leaves the captured record valid, otherwise it remains unchecked.

## Scenario-to-test map

These mappings cover every scenario in the approved `replay-copy-library` and `exoplayer-playback` spec deltas. Source-text and JVM tests cover only their inspected source and production seams; they are not evidence of real-device or SQLite execution.

### replay-copy-library — Requirement: Copy sessions cannot auto-advance through playback candidates

| Scenario | Named test |
| --- | --- |
| Copy starts while a playback candidate exists | `ReaderFragmentIntegrationOrderTest#copyEntryClearsServiceCandidateBeforeLoading`; `ChapterAutoAdvancePolicyTest#openingAnotherIdentityDoesNotRelabelAudioUntilManualPlaybackStarts` |
| Play a chapter manually in a copy session | `ReaderSessionTest#manualPlaybackRemainsAvailableWithoutCandidateHandoff`; `ChapterAutoAdvancePolicyTest#openingAnotherIdentityDoesNotRelabelAudioUntilManualPlaybackStarts` |
| A deleted copy row makes an auto-advance save a logged no-op | `ChapterAutoAdvancePolicyTest#copyCandidateSaveUsesReplayRowOnlyAndZeroRowsDoNotFallBack` |
| Copy playback rejects a canonical candidate for the same chapter URL | `ChapterAutoAdvancePolicyTest#copyPlaybackRejectsCanonicalCandidateForSameChapterUrl` |
| Canonical playback rejects a copy candidate for the same chapter URL | `ChapterAutoAdvancePolicyTest#canonicalPlaybackRejectsCopyCandidateForSameChapterUrl` |
| Copy playback rejects another copy candidate for the same chapter URL | `ChapterAutoAdvancePolicyTest#copyPlaybackRejectsOtherCopyCandidateForSameChapterUrl` |
| Opening another identity does not relabel current audio | `ChapterAutoAdvancePolicyTest#openingAnotherIdentityDoesNotRelabelAudioUntilManualPlaybackStarts` |
| Unbinding preserves the service-owned copy chain | `ChapterAutoAdvancePolicyTest#serviceOwnedCandidateIsAcceptedAfterReaderUnbindWhenIdentityMatchesPlayingSession`; `ChapterAutoAdvancePolicyTest#serviceOwnedCandidateIsRejectedAfterReaderUnbindWhenInheritedIdentityDiffersFromPlayingSession`; `ReaderFragmentIntegrationOrderTest#readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges` |
| Report the phone-only playback verification boundary | `BackupRestoreDocumentationTest#readmeStatesInventoryAndSQLiteVerificationBoundary` |

### exoplayer-playback — Requirement: Reader-owned revision-bound next-chapter handoff

| Scenario | Named test |
| --- | --- |
| Copy candidate preserves replay identity | `ChapterPrefetcherTest#chapterPrefetcherPreservesReplayCopyIdentityOnConfirmedCandidate`; `ReaderSessionTest#rejectsCopyPrefetchCandidatesAndDelivery` |
| Reader prefetch and service continuation have separate owners | `ChapterAutoAdvancePolicyTest#serviceStartsOneDirectPrefetchOnlyAfterAcceptedChapterStartsPlaying`; `ReaderFragmentIntegrationOrderTest#readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges` |
| Service prefetch starts only after actual auto-advanced playback | `ChapterAutoAdvancePolicyTest#serviceStartsOneDirectPrefetchOnlyAfterAcceptedChapterStartsPlaying`; `ChapterAutoAdvancePolicyTest#serviceCommitsStartedCandidateOnceAndContainsPositionWriteFailure` |
| Direct next chapter is absent or not ready | `ChapterAutoAdvancePolicyTest#serviceStopsAtCurrentChapterWhenDirectNextAudioIsNotReady` |
| Reader view closes during service-owned prefetch | `ChapterAutoAdvancePolicyTest#serviceOwnedCandidateIsAcceptedAfterReaderUnbindWhenIdentityMatchesPlayingSession`; `ReaderFragmentIntegrationOrderTest#readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges` |
| Seek or within-chapter skip invalidates an unfinished request | `ChapterAutoAdvancePolicyTest#servicePrefetchCancellationFollowsSeekSleepAndExplicitContextChange` |
| Chapter or voice/provider replacement invalidates old service context | `ChapterAutoAdvancePolicyTest#servicePrefetchCancellationFollowsSeekSleepAndExplicitContextChange`; `ReaderFragmentIntegrationOrderTest#readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges` |
| End-of-chapter sleep prevents service prefetch from continuing | `ChapterAutoAdvancePolicyTest#servicePrefetchCancellationFollowsSeekSleepAndExplicitContextChange` |
| Every stopped service releases its prefetch owner | `ChapterAutoAdvancePolicyTest#serviceReleasesPrefetchOwnerAndQueueLeaseForEveryTerminalPath` |
| Wi-Fi-only setting applies to service-owned prefetch | `ChapterPrefetcherTest#wifiOnlyPreferenceSkipsPrefetchOffWifi` |
| Service-owned prefetch does not turn the visible reader | `ChapterAutoAdvancePolicyTest#serviceAdvancesPlayerMetadataAndPlaybackCallbacks`; `ReaderFragmentIntegrationOrderTest#copyEntryClearsServiceCandidateBeforeLoading` |
| Confirmed cached audio reaches the service | `ChapterPrefetcherTest#prefetchDeliversTheConfirmedSnapshotAndChapterMetadata`; `ReaderFragmentIntegrationOrderTest#copyEntryClearsServiceCandidateBeforeLoading` |
| Prefetch completion belongs to an old reader load | `ChapterPrefetcherTest#cancelDuringLookupCancelsOnlyThatLookupAndDoesNotSubmit`; `ReaderFragmentIntegrationOrderTest#readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges` |
| Next audio is not confirmed in the cache | `ChapterPrefetcherTest#offlineLookupMissAndErrorDoNotCreateQueueEntries`; `ChapterAutoAdvancePolicyTest#serviceStopsAtCurrentChapterWhenDirectNextAudioIsNotReady` |

### exoplayer-playback — Requirement: Candidate source and cache revision govern natural advance

| Scenario | Named test |
| --- | --- |
| Confirmed revision remains current at natural completion | `ChapterAutoAdvancePolicyTest#naturalEndAdvancesForMatchingCandidateWithoutSleep` |
| Same-key cache revision changed after handoff | `ChapterAutoAdvancePolicyTest#serviceStopsWhenCandidateSnapshotChangesBeforeNaturalEnd` |
| Reader has moved to a different source chapter | `ChapterAutoAdvancePolicyTest#naturalEndStopsWhenCandidateBelongsToAnotherSource` |
| Copy playback rejects a canonical candidate for the same chapter URL | `ChapterAutoAdvancePolicyTest#copyPlaybackRejectsCanonicalCandidateForSameChapterUrl` |
| Canonical playback rejects a copy candidate for the same chapter URL | `ChapterAutoAdvancePolicyTest#canonicalPlaybackRejectsCopyCandidateForSameChapterUrl` |
| Copy playback rejects another copy candidate for the same chapter URL | `ChapterAutoAdvancePolicyTest#copyPlaybackRejectsOtherCopyCandidateForSameChapterUrl` |
| Service-owned candidate remains eligible after reader unbind | `ChapterAutoAdvancePolicyTest#serviceOwnedCandidateIsAcceptedAfterReaderUnbindWhenIdentityMatchesPlayingSession`; `ChapterAutoAdvancePolicyTest#serviceOwnedCandidateIsRejectedAfterReaderUnbindWhenInheritedIdentityDiffersFromPlayingSession` |

### exoplayer-playback — Requirement: Handoff lifetime and reader-position boundary

| Scenario | Named test |
| --- | --- |
| View is destroyed before and after candidate acceptance | `ReaderFragmentIntegrationOrderTest#readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges`; `ChapterAutoAdvancePolicyTest#serviceCommitsStartedCandidateOnceAndContainsPositionWriteFailure` |
| Reader position changes while the service is bound | `ReaderFragmentIntegrationOrderTest#copyEntryClearsServiceCandidateBeforeLoading` |
| Audio advances while the reader remains on its loaded chapter | `ChapterAutoAdvancePolicyTest#serviceAdvancesPlayerMetadataAndPlaybackCallbacks`; `ReaderFragmentIntegrationOrderTest#copyEntryClearsServiceCandidateBeforeLoading` |
| Missing or not-ready direct next chapter | `ChapterAutoAdvancePolicyTest#serviceStopsAtCurrentChapterWhenDirectNextAudioIsNotReady` |
| Prefetch or play request does not move the saved position | `ChapterAutoAdvancePolicyTest#serviceCommitsStartedCandidateOnceAndContainsPositionWriteFailure`; `ChapterAutoAdvancePolicyTest#copyCandidateSaveUsesReplayRowOnlyAndZeroRowsDoNotFallBack` |
| Server sync fails after local position update | `ChapterAutoAdvancePolicyTest#serviceCommitsStartedCandidateOnceAndContainsPositionWriteFailure` |
| Forward 30-second skip reaches chapter end | `ChapterAutoAdvancePolicyTest#forwardSkipToEndNeverAdvances` |
| Recreation opens a newer saved position for the same novel | `ReaderFragmentIntegrationOrderTest#restoredPositionLoadsOnceAndFallsBackWithoutRetry` |
| No applicable newer saved position exists | `ReaderFragmentIntegrationOrderTest#restoredPositionLoadsOnceAndFallsBackWithoutRetry` |
| Reconciliation load fails or is offline | `ReaderFragmentIntegrationOrderTest#restoredPositionLoadsOnceAndFallsBackWithoutRetry` |
| Restored chapter URL no longer resolves to its novel row | `ReaderFragmentIntegrationOrderTest#restoredPositionLoadsOnceAndFallsBackWithoutRetry` |
| Fresh launch honors an explicit chapter URL | `ReaderFragmentIntegrationOrderTest#restoredPositionLoadsOnceAndFallsBackWithoutRetry` |
| A different reader identity clears old service work before loading | `ReaderFragmentIntegrationOrderTest#copyEntryClearsServiceCandidateBeforeLoading`; `ChapterAutoAdvancePolicyTest#openingAnotherIdentityDoesNotRelabelAudioUntilManualPlaybackStarts` |
| Manual playback changes identity only after playback starts | `ChapterAutoAdvancePolicyTest#openingAnotherIdentityDoesNotRelabelAudioUntilManualPlaybackStarts` |
| Reader unbind keeps the service-owned prefetch identity | `ChapterAutoAdvancePolicyTest#serviceOwnedCandidateIsAcceptedAfterReaderUnbindWhenIdentityMatchesPlayingSession`; `ChapterAutoAdvancePolicyTest#serviceOwnedCandidateIsRejectedAfterReaderUnbindWhenInheritedIdentityDiffersFromPlayingSession`; `ReaderFragmentIntegrationOrderTest#readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges` |
