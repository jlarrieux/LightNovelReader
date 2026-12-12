## MODIFIED Requirements

### Requirement: ReaderFragment state persistence across lifecycle transitions
`ReaderFragment` SHALL persist navigation state (`currentLink`, `nextLink`, `previousLink`) in `onSaveInstanceState()` and rendered chapter text in a local cache file via `SaverLoaderUtils`. When saving instance state, it SHALL also capture the displayed chapter's positive `Novel.id` and its `lastReadDate` when available. On restoration (`onViewStateRestored()`), the fragment SHALL first restore UI state from the Bundle and cache file, then rebind `currentNovel` and the title value used for its notes from the local database row identified by the captured `Novel.id`, without triggering restoration-specific cloud backup side effects. This ID-based binding SHALL be independent of the restored chapter URL, because that URL may no longer match the novel row after the saved reading position advances. It SHALL be established before saved-position reconciliation and retained when reconciliation does not qualify or its one load attempt fails. Ordinary restoration SHALL NOT call `loadNovelContent()` or make a network request. The sole exception is saved-position reconciliation: after restoring the displayed chapter and its novel binding, the fragment MAY open the saved-position URL through the ordinary content-load path exactly once when that URL differs from the restored chapter URL, the positive `Novel.id` captured with the restored chapter matches the positive ID resolved for the saved-position URL, and the saved-position row's `lastReadDate` is strictly later than the timestamp captured for the restored chapter. If the saved position is absent or cannot be resolved to a novel row, the identity or timestamp metadata is unavailable, the IDs differ, the URLs are equal, or the saved-position timestamp is not later, the fragment SHALL keep the restored chapter and make no request. A selected URL SHALL be attempted once; if loading fails, returns no content, or cannot complete while offline, the fragment SHALL restore the saved URL, links, ID-based novel binding when available, and cached text without retry. Reconciliation SHALL NOT add a separate position write or cloud-backup action; a successful ordinary content load SHALL use only its existing position-save path and ordinary behavior. If the captured ID is absent (including in legacy saved state) or no row with that ID exists, the fragment SHALL still restore the saved chapter offline but SHALL NOT guess a novel binding from its possibly stale URL, title, or host; notes remain unbound in that case. A fresh launch with an explicit `url` argument SHALL continue to open that requested URL without saved-position reconciliation.

#### Scenario: Content restored after activity recreation
- **WHEN** ReaderFragment is displaying chapter content and the activity is recreated, with no qualifying newer saved position for the same novel
- **THEN** the fragment displays the same chapter text, URL, and navigation buttons from saved state without a network fetch

#### Scenario: Recreation opens a newer saved position for the same novel
- **WHEN** the restored chapter URL differs from the saved-position URL, their positive novel IDs match, and the saved-position row has a strictly later `lastReadDate`
- **THEN** the fragment restores the saved chapter first and opens the saved-position URL once through the ordinary content-load path
- **AND** the reconciliation adds no separate position write or cloud-backup action

#### Scenario: Reconciliation load fails or is offline
- **WHEN** the recreated reader selects a newer same-novel saved position but its one ordinary content-load attempt fails, returns no content, or cannot complete offline
- **THEN** the fragment restores the saved-instance chapter URL, navigation links, cached text, and the database row bound by the captured `Novel.id` when that row is available
- **AND** it does not retry or perform an additional position write or cloud-backup action

#### Scenario: Restoration metadata does not qualify
- **WHEN** the saved position is absent or cannot be resolved to a novel row, identity or timestamp metadata is unavailable, the novel IDs differ, the URLs are equal, or the saved-position timestamp is equal to or older than the restored chapter timestamp
- **THEN** the fragment keeps the URL, navigation links, and cached text from saved instance state without a network fetch
- **AND** it retains the notes binding resolved by captured `Novel.id` when that database row exists
- **AND** when the ID or row is unavailable, it leaves notes unbound instead of guessing from the restored URL, title, or host

#### Scenario: onCreateView skips auto-load on restore
- **WHEN** ReaderFragment's `onCreateView()` runs with a non-null `savedInstanceState` and fragment arguments contain a URL
- **THEN** `loadNovelContent()` is NOT called in `onCreateView()` — restoration and any qualifying reconciliation happen later in `onViewStateRestored()`

#### Scenario: Personal notes functional after restore
- **WHEN** ReaderFragment is restored from saved state containing a positive `Novel.id` whose database row still exists, even if the restored chapter URL no longer matches that row's current URL
- **THEN** `currentNovel` and the notes title value are rebound from that row by ID and "Save Notes" operates on the correct novel

#### Scenario: Restored chapter URL no longer resolves to its novel row
- **WHEN** the displayed chapter URL in saved instance state is older than the URL stored in the novel row, and the saved state contains that row's positive `Novel.id`
- **THEN** the fragment binds `currentNovel` and its notes data from the database by the captured ID without requiring an exact match for the old chapter URL
- **AND** the binding remains available whether saved-position reconciliation is skipped, succeeds, or falls back after its one failed load attempt
- **AND** restoration makes no network request unless the saved-position reconciliation conditions independently qualify

#### Scenario: Fresh navigation auto-loads content
- **WHEN** ReaderFragment's `onCreateView()` runs with a null `savedInstanceState` and fragment arguments contain a URL
- **THEN** `loadNovelContent()` is called to fetch and display the chapter

#### Scenario: Fresh launch honors an explicit chapter URL
- **WHEN** the reader is launched fresh from the library with an explicit `url` argument
- **THEN** it opens the requested URL regardless of the locally saved position

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"ReaderFragment state persistence across lifecycle transitions","scenario":null,"sentence":"On restoration (`onViewStateRestored()`), the fragment SHALL restore UI state from the Bundle and cache file without calling `loadNovelContent()`, without making network requests, and without triggering cloud backup side effects.","replacement":"On restoration (`onViewStateRestored()`), the fragment SHALL first restore UI state from the Bundle and cache file, then rebind `currentNovel` and the title value used for its notes from the local database row identified by the captured `Novel.id`, without triggering restoration-specific cloud backup side effects."} -->
