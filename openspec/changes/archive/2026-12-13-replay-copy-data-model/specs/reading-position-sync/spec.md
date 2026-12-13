## MODIFIED Requirements

### Requirement: Reading-list bootstrap selects and forwards a valid chapter URL
For each canonical READING novel, `ReadingListBootstrapSync` SHALL select a
chapter URL by evaluating `Novel.currentChapter` first and `Novel.url` second.
Before inspecting either candidate, it SHALL exclude replay-copy rows. This
exclusion SHALL happen before chapter-URL validation, URL extraction, key
coalescing, seeded-set lookup, and sync dispatch. A candidate is valid only
when it is non-null, its trimmed value can be constructed as a `java.net.URL`,
the resulting protocol is `http` or `https` (case-insensitive), and the
resulting host is non-null and non-empty. `java.net.URL` construction and its
protocol and host accessors are the complete validity check; bootstrap SHALL
NOT additionally require parsing as a `java.net.URI`. Bootstrap SHALL select
the trimmed `currentChapter` when it is valid, otherwise the trimmed `url`
when it is valid. When deriving `novel_url`, it SHALL use
`NovelUrlExtractor.extractRecognizedRoyalRoadNovelUrl()` for URLs recognized
as Royal Road and `NovelUrlExtractor.extractNovelBaseUrl()` for every other
URL. It SHALL use the selected trimmed string unchanged as
`current_chapter_url` in the existing reading-position sync payload.

If neither candidate is valid, bootstrap SHALL skip the row before
URL extraction or sync dispatch, emit one warning for that row containing its
database row ID and the fixed reason `no-valid-chapter-url`, and omit both
candidate values from the warning. It SHALL continue processing later rows.

The never-committed `bulk-reading-list-sync` text differs on this behavior; this requirement governs, with reconciliation tracked by Akasha task `6b14df2413b4e577a6d1a5a9`.

#### Scenario: Replay copy with a valid chapter URL is excluded before extraction
- **WHEN** a reading-list bootstrap contains a replay-copy row with a valid chapter URL that derives the same server key as its canonical novel
- **THEN** bootstrap skips the copy before validating or extracting its chapter URL
- **AND** the copy contributes no server key, seeded-set lookup, or sync request
- **AND** the canonical row remains eligible under the existing bootstrap rules

#### Scenario: Invalid currentChapter falls back to a valid url
- **WHEN** a READING novel has display text such as `Chapter 123` in `currentChapter` and a valid absolute HTTP or HTTPS URL in `url`
- **THEN** bootstrap selects the trimmed `url`, passes it to the novel URL extractor, and uses that same string as `current_chapter_url`

#### Scenario: Both candidates are invalid and a later row continues
- **WHEN** a READING novel has no valid absolute HTTP or HTTPS URL in either `currentChapter` or `url`, and a later READING row has a valid candidate
- **THEN** bootstrap skips the invalid row before URL extraction or sync, emits one warning with that row's database ID and `no-valid-chapter-url` but neither candidate value, and continues to process the later row

#### Scenario: java.net.URL-valid raw-space path is preserved
- **WHEN** a READING novel has a candidate such as `https://example.com/chapter one` that `java.net.URL` accepts with protocol `https` and a non-empty host, even though `java.net.URI` rejects it
- **THEN** the candidate is valid and bootstrap passes its trimmed original string unchanged to the extractor and as `current_chapter_url`, without encoding or repairing the path

#### Scenario: Valid currentChapter remains preferred
- **WHEN** a READING novel has valid absolute HTTP or HTTPS URLs in both `currentChapter` and `url`
- **THEN** bootstrap selects the trimmed `currentChapter` and uses that same unchanged string for URL extraction and `current_chapter_url`

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Reading-list bootstrap selects and forwards a valid chapter URL","scenario":null,"sentence":"For each READING novel, `ReadingListBootstrapSync` SHALL select a chapter URL by evaluating `Novel.currentChapter` first and `Novel.url` second.","replacement":"For each canonical READING novel, `ReadingListBootstrapSync` SHALL select a chapter URL by evaluating `Novel.currentChapter` first and `Novel.url` second."} -->
