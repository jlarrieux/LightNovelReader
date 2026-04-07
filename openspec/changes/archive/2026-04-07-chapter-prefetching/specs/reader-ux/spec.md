# reader-ux Specification (Delta)

## Purpose
Extends the reader-ux spec with prefetch trigger and lifecycle integration.

## MODIFIED Requirements

### Requirement: ReaderFragment cleanup on destroy
#### Scenario: Prefetcher shutdown on destroy
- **WHEN** onDestroyView() is called
- **THEN** teardown order: (1) `prefetcher.shutdown()` (cancels prefetch + shuts down executor), (2) `removeStateListener()`, (3) `cancelAll()`, (4) `shutdownOfflineQueue()`. Prefetcher is shut down first to prevent it from submitting new work during teardown

### Requirement: Offline queue lifecycle in fragment
#### Scenario: Prefetcher created in onViewCreated
- **WHEN** onViewCreated() runs
- **THEN** `ChapterPrefetcher` is instantiated (after startOfflineQueue + addStateListener)

#### Scenario: Prefetch triggered after content load
- **WHEN** loadNovelContent() completes successfully and nextLink is non-empty
- **THEN** `if (prefetcher != null) prefetcher.prefetch(nextLink, freeNovelSynonyms, blockedStringsSet)` is called. Null guard ensures safety regardless of initialization timing
