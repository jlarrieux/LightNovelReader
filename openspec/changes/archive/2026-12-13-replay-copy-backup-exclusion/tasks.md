# Tasks: Replay copy backup exclusion

## Deliverables

- `README.md` (checklist: readme) describe JSON and Google Drive replay-copy exclusions, Android file-level backup behavior, the JVM and SQLite verification boundary, real-device verification status, and the exact test inventory
- `app/src/main/java/com/jeannius/lightnovelreader/utils/ReplayCopyBackupPolicy.java` provide the shared pure replay-row export selection, exact import-suffix decision, and import result counts
- `app/src/main/java/com/jeannius/lightnovelreader/utils/ReplayCopyDatabaseSnapshot.java` build and own cleanup of a verified temporary SQLite snapshot through a production SQLite adapter seam
- `app/src/main/java/com/jeannius/lightnovelreader/utils/BackupHelper.java` filter JSON export rows, skip and count ambiguous replay-label imports before upsert, and preserve format version 2 and its fields
- `app/src/main/java/com/jeannius/lightnovelreader/database/NovelDatabaseHelper.java` create the Drive snapshot from the closed live database and migrate a restored file before integrity verification
- `app/src/main/java/com/jeannius/lightnovelreader/utils/CloudBackupManager.java` upload the snapshot asynchronously and report one terminal callback after cleanup
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/SettingsFragment.java` show both JSON import counts and the approved Drive restore message
- `app/src/main/res/values/strings.xml` hold the JSON import counts and Drive restore message
- `app/src/main/res/xml/backup_rules.xml` document Android file-level database backup behavior in comments only
- `app/src/main/res/xml/data_extraction_rules.xml` document Android file-level database backup behavior in comments only
- `app/src/test/java/com/jeannius/lightnovelreader/utils/ReplayCopyBackupPolicyTest.java` exercise production JSON selection, exact suffix decisions, and import counts
- `app/src/test/java/com/jeannius/lightnovelreader/utils/ReplayCopyDatabaseSnapshotTest.java` exercise the production snapshot builder and its SQLite operations seam with temporary files
- `app/src/test/java/com/jeannius/lightnovelreader/utils/CloudBackupManagerReplayCopyTest.java` exercise upload completion, failure, admission, and cleanup callback ordering through production seams
- `app/src/test/java/com/jeannius/lightnovelreader/utils/BackupRestoreDocumentationTest.java` check backup-rule semantics, restore messaging, and README evidence wording
- `app/src/test/java/com/jeannius/lightnovelreader/database/NovelDatabaseHelperReplayCopyTest.java` extend production SQL, schema, identity, lookup, and restore-order seam coverage
- `scripts/server2_result_gate.py` raise the exact minimum executed test count to 357
- `openspec/changes/replay-copy-backup-exclusion/evidence/derived-akasha-reconciliation.json` record the supplied origin, destination, delivered outcome, and empty findings for final Implementation handoff
- `openspec/changes/replay-copy-backup-exclusion/evidence/checklist-owned-paths.json` contain the exact canonical Git ownership record captured for final Implementation review

## Tasks

- [x] 1. Add one production backup policy for JSON selection and ambiguous import titles. JSON export uses replay-parent identity and keeps canonical novels even when their titles end in ` (replay)`. Import skips an exact, case-sensitive ` (replay)` suffix before title-based insert-or-update, reports imported and skipped counts including zero, and does not create or update a replay copy or mutate a canonical row from a skipped record. Preserve JSON version 2 and its existing field set. Settings displays both counts.
- [x] 2. Build a filtered Google Drive snapshot without modifying the live database. Checkpoint and close the live database first; create a unique sibling `novels-drive-backup-*.db` copy; enable foreign keys on the snapshot connection; delete replay rows inside a transaction; commit; verify that no replay rows remain and the database is intact; close and checkpoint before exposing the snapshot file. The upload source is the closed snapshot main file, never the live database or its uncheckpointed sidecars. On every preparation failure, do not start upload and attempt cleanup of the partial snapshot and only its owned sidecars.
- [x] 3. Keep snapshot ownership through the asynchronous Drive upload. Cleanup follows both upload success and failure, synchronous admission failure, and executor-submission failure. Deliver exactly one terminal callback after cleanup; cleanup failure converts a would-be success to an error. Preserve the local live database bytes throughout snapshot creation and filtering.
- [x] 4. Migrate Google Drive restores before reporting success. After Drive replaces the local database, reopen through `NovelDatabaseHelper.getWritableDatabase()` so foreign-key configuration and the existing ordered migrations run before integrity verification. Keep the local safety copy until migration and integrity checks pass; on either failure use the existing rollback path. After a successful restore from Settings, show exactly: “New Google Drive backups omit replay copies. Older backups may still include them; you can recreate missing copies from the Library menu.” No durable app-wide position file or saved reader state may retain an ID for an omitted copy; preserve the existing Settings navigation cleanup and copy-session state model.
- [x] 5. Keep Android Auto Backup and device transfer file-level. Add XML comments only to both rule files, leaving all elements semantically unchanged and well-formed. Document in README that Android may carry replay rows because it backs up the database file, that a returned copy remains linked and usable, and that no custom BackupAgent filters rows. Keep the existing schema version, foreign key, unique parent index, canonical-only lookup predicates, and Novel replay identity. Do not add a BackupAgent, dependency, Gradle change, or androidTest.
- [x] 6. Add the planned JVM regression coverage using real production seams and no duplicate test-only filtering logic. Declare exactly 23 new `@Test` methods: four in `ReplayCopyBackupPolicyTest`, six in `ReplayCopyDatabaseSnapshotTest`, five in `CloudBackupManagerReplayCopyTest`, three in `BackupRestoreDocumentationTest`, and five in the existing `NovelDatabaseHelperReplayCopyTest`. The paired-row regression must pass a canonical row and its replay copy through production JSON serialization/selection and the production snapshot builder. Its fake SQLite adapter models the canonical and copy rows in the copied fixture, applies the builder's production replay-delete request, and confirms the represented upload-source file contains only the canonical row; this is a seam test and makes no SQLite-engine claim. The Android-file-backup test must check the production schema SQL for `REFERENCES ... ON DELETE CASCADE` and the unique parent index, `canonicalRowsOnly` predicates for title and URL lookups, and replay identity from `Novel`. The JVM suite does not execute actual SQLite behavior.
- [x] 7. Set `MIN_EXECUTED_TESTS` and the README inventory to exactly 357 declarations across 34 Java/Kotlin test files: the current 334 declarations plus the 23 declared additions. Count with the same `(?m)^[ \t]*@Test\b` expression used by `scripts/server2_result_gate.py` over the complete `app/src/test` tree. Do not lower the floor or add exclusions. README and the final handoff state that the JVM suite does not execute SQLite filtering, Android file restore, foreign-key cascade, or old-Drive migration, and state plainly that real-device behavior is unverified.
- [x] 8. Re-read every source-text test marker pair and confirm every end marker occurs after its start marker; for any marker-based extraction, confirm the selected end marker is declared after the start marker and both are present. Audit `ReaderFragmentIntegrationOrderTest.java` as the existing source-text test; it reads ReaderFragment, NovelListFragment, NovelAdapter, MainActivityWithBottomNav, ReadingPositionRepository, and TtsPlaybackService, none of which this slice changes. The existing `NovelDatabaseHelperReplayCopyTest.java` directly calls changed production seams and is the existing test file to extend. `ChapterAutoAdvancePolicyTest.java` only mocks `NovelDatabaseHelper`; no existing source-text test reads BackupHelper, CloudBackupManager, SettingsFragment, or either XML rules file. Any test helper called more than once uses unnamed `TemporaryFolder.newFolder()` or `newFile()` calls. Use static imports for every assertion and mock helper.
- [x] 9. Create the supplied `derived-akasha-reconciliation.json` at the declared evidence path with schema version 1, change ID `chg_lightnovelreader_027`, origin task `6b1d7713ebaf4ed0511870f8`, delivered outcome, destination project `69cc51b276e7c259b1918250`, and an empty findings array. Write valid JSON with a trailing newline, validate it with `python3 -m json.tool`, and post it once as the Implementation artifact. Do not claim phone checks or SQLite engine behavior.
- [x] 10. After all implementation and evidence files are final and committed, call `capture_commit_ownership(repo_root, "chg_lightnovelreader_027", known_mixed_paths=())` from `implementer_core.checklist.commit_ownership`. Resolve any identified same-file sharing only through negative-only `known_mixed_paths`; do not stage, commit, or alter refs through the capture call. Publish the exact canonical bytes from `result.record_path` as `evidence/checklist-owned-paths.json`, commit that artifact file in its own commit with only that path staged, and post those exact bytes once as the current Implementation artifact before final review. If capture refuses, do not substitute a handwritten path list or hash; report the refusal to the Overlord.

## Regression test plan

| Spec requirement and scenario | Named test |
| --- | --- |
| Copy position changes do not use canonical sync or backup paths; Save a copy position | Existing `ReaderFragmentIntegrationOrderTest.copySessionDoesNotTouchSharedPositionFiles` |
| JSON export omits replay copies; Export a canonical novel and its replay copy | `ReplayCopyBackupPolicyTest.jsonExportFiltersByReplayIdentityAndKeepsCanonicalReplaySuffix` |
| JSON import skips exact replay suffix; Import an exact replay-label suffix | `ReplayCopyBackupPolicyTest.importSkipsExactReplaySuffixBeforeUpsertAndCountsIt` |
| JSON import keeps different suffix casing; Import a title with different suffix casing | `ReplayCopyBackupPolicyTest.importSuffixDecisionIsCaseSensitive` |
| Google Drive filtered snapshot; Upload a database containing a canonical novel and a replay copy; Exercise production JSON and Drive paths | `ReplayCopyDatabaseSnapshotTest.canonicalCopyPairProducesJsonAndFilteredSnapshotUploadSource` |
| Google Drive snapshot preparation failure; Snapshot preparation fails before upload | `ReplayCopyDatabaseSnapshotTest.snapshotPreparationFailureNeverStartsUploadAndCleansPartialFiles` |
| Google Drive network failure; Network upload fails | `CloudBackupManagerReplayCopyTest.uploadFailureCleansSnapshotBeforeOneErrorCallback` |
| Google Drive cleanup failure; Snapshot cleanup fails | `CloudBackupManagerReplayCopyTest.cleanupFailureAfterUploadSuccessReturnsOneErrorCallback` |
| Google Drive restore migration; Restore a backup older than database version 5 | `NovelDatabaseHelperReplayCopyTest.driveRestoreUsesWritableMigrationPathBeforeIntegrityVerification` |
| Successful Drive restore; Successfully restore a Drive backup | `BackupRestoreDocumentationTest.settingsRestoreSuccessUsesExactMessageAndClearsTransientReaderNavigation` |
| Android file-level restore; Restore an Android device backup containing a replay copy | `NovelDatabaseHelperReplayCopyTest.androidRestoredCopyRemainsLinkedThroughSchemaAndNovelIdentity` |
| Android parent deletion; Delete a canonical parent after Android restore | `NovelDatabaseHelperReplayCopyTest.parentDeletionCascadeAndUniqueReplayParentIndexRemainInSchema` |
| Android rule documentation; Android backup documentation preserves runtime rules | `BackupRestoreDocumentationTest.androidBackupRuleFilesDocumentFileBackupWithoutChangingRules` |
| JVM and SQLite evidence boundary; Exercise production JSON and Drive paths; Report JVM suite evidence accurately | `ReplayCopyDatabaseSnapshotTest.canonicalCopyPairProducesJsonAndFilteredSnapshotUploadSource` and `BackupRestoreDocumentationTest.readmeStatesInventoryAndSQLiteVerificationBoundary` |

The 23 declared additions are these exact methods:

- `ReplayCopyBackupPolicyTest.jsonExportFiltersByReplayIdentityAndKeepsCanonicalReplaySuffix`
- `ReplayCopyBackupPolicyTest.importSkipsExactReplaySuffixBeforeUpsertAndCountsIt`
- `ReplayCopyBackupPolicyTest.importSuffixDecisionIsCaseSensitive`
- `ReplayCopyBackupPolicyTest.importSummaryIncludesImportedAndSkippedCountsWhenZeroOrNonzero`
- `ReplayCopyDatabaseSnapshotTest.canonicalCopyPairProducesJsonAndFilteredSnapshotUploadSource`
- `ReplayCopyDatabaseSnapshotTest.snapshotPreparationFailureNeverStartsUploadAndCleansPartialFiles`
- `ReplayCopyDatabaseSnapshotTest.snapshotHandleDeletesOnlyItsDatabaseAndOwnedSidecars`
- `ReplayCopyDatabaseSnapshotTest.snapshotUsesUniqueSiblingDatabaseFileWithRequiredName`
- `ReplayCopyDatabaseSnapshotTest.snapshotEnablesForeignKeysAndFiltersInsideVerifiedCheckpointedTransaction`
- `ReplayCopyDatabaseSnapshotTest.snapshotFailureLeavesLiveDatabaseBytesUnchanged`
- `CloudBackupManagerReplayCopyTest.successfulUploadCleansSnapshotBeforeOneSuccessCallback`
- `CloudBackupManagerReplayCopyTest.uploadFailureCleansSnapshotBeforeOneErrorCallback`
- `CloudBackupManagerReplayCopyTest.cleanupFailureAfterUploadSuccessReturnsOneErrorCallback`
- `CloudBackupManagerReplayCopyTest.synchronousAdmissionFailureCleansSnapshot`
- `CloudBackupManagerReplayCopyTest.executorSubmissionFailureCleansSnapshot`
- `BackupRestoreDocumentationTest.androidBackupRuleFilesDocumentFileBackupWithoutChangingRules`
- `BackupRestoreDocumentationTest.settingsRestoreSuccessUsesExactMessageAndClearsTransientReaderNavigation`
- `BackupRestoreDocumentationTest.readmeStatesInventoryAndSQLiteVerificationBoundary`
- `NovelDatabaseHelperReplayCopyTest.snapshotDeleteAndVerificationSqlUseReplayParentPredicate`
- `NovelDatabaseHelperReplayCopyTest.canonicalTitleAndUrlLookupsExcludeReplayRows`
- `NovelDatabaseHelperReplayCopyTest.androidRestoredCopyRemainsLinkedThroughSchemaAndNovelIdentity`
- `NovelDatabaseHelperReplayCopyTest.parentDeletionCascadeAndUniqueReplayParentIndexRemainInSchema`
- `NovelDatabaseHelperReplayCopyTest.driveRestoreUsesWritableMigrationPathBeforeIntegrityVerification`

## Scope and verification notes

The approved Design and Spec already contain the JSON, Google Drive, Android file-backup, restore-message, and JVM-verification contracts. Do not edit the sealed Proposal, Design, or Spec artifacts in this phase. No schema/version change, reader/playback/position-repository/bootstrap-sync change, setting, custom Android BackupAgent, dependency, Gradle change, or androidTest is part of this task. The Overlord adds the phone checks to the T007 acceptance task at closeout; they are not implementer work in this tasks.md. Run no Gradle, test, emulator, or adb command on this laptop; nothing is compiled here. The Overlord runs the full JVM suite on server2 against the exact implementation head.
