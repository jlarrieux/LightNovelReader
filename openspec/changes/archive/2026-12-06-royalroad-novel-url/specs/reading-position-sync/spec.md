# reading-position-sync Specification Delta

## ADDED Requirements

### Requirement: Canonical Royal Road novel URL extraction

The shared `NovelUrlExtractor.extractNovelBaseUrl()` SHALL derive a novel-level
URL for recognized Royal Road novel and chapter paths used by both
`ReaderFragment` content-load sync and `ReadingListBootstrapSync`. A recognized
URL SHALL use the canonical origin `https://www.royalroad.com`. Its output path
SHALL be `/fiction/<fiction-id>` with the source novel slug appended when
present. Query and fragment components and a single optional trailing slash
SHALL not appear in the result.

The host SHALL match case-insensitively when it is exactly `royalroad.com` or
ends in the DNS-label suffix `.royalroad.com`, including `www.royalroad.com`.
Look-alike hosts such as `royalroad.com.example` SHALL retain the existing
non-Royal-Road extraction behavior.

Royal Road path recognition SHALL use the raw path split only on literal `/`
characters. Fiction and chapter IDs SHALL be non-empty ASCII decimal digits.
Slugs SHALL be one non-empty raw path segment and SHALL be preserved without
percent-decoding. A percent-encoded slash inside a slug SHALL remain part of
that slug. The accepted paths, each with at most one optional trailing slash,
are:

| Input path | Output path |
| --- | --- |
| `/fiction/<id>` | `/fiction/<id>` |
| `/fiction/<id>/<novel-slug>` | `/fiction/<id>/<novel-slug>` |
| `/fiction/<id>/chapter/<chapter-id>` | `/fiction/<id>` |
| `/fiction/<id>/chapter/<chapter-id>/<chapter-slug>` | `/fiction/<id>` |
| `/fiction/<id>/<novel-slug>/chapter/<chapter-id>` | `/fiction/<id>/<novel-slug>` |
| `/fiction/<id>/<novel-slug>/chapter/<chapter-id>/<chapter-slug>` | `/fiction/<id>/<novel-slug>` |

Empty interior segments, missing required segments, non-numeric IDs, and extra
segments outside these forms SHALL be treated as unrecognized. For a
Royal-Road-host URL with an unrecognized path, or for an input that cannot be
parsed or reconstructed, the extractor SHALL return the original input
unchanged and SHALL NOT throw. For every non-Royal-Road host, extraction SHALL
retain its existing behavior, including generic and freewebnovel.com results.

#### Scenario: Royal Road chapter with and without a chapter slug
- **WHEN** the extractor receives either
  `https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408` or
  `https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement`
- **THEN** it returns `https://www.royalroad.com/fiction/22518/chrysalis`

#### Scenario: Royal Road chapter with trailing slash, query, and fragment
- **WHEN** the extractor receives
  `https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement/?ref=x#top`
- **THEN** it returns `https://www.royalroad.com/fiction/22518/chrysalis`

#### Scenario: Royal Road chapter path without a novel slug
- **WHEN** the extractor receives either
  `https://royalroad.com/fiction/22518/chapter/2857408` or
  `https://royalroad.com/fiction/22518/chapter/2857408/chapter-1709`
- **THEN** it returns `https://www.royalroad.com/fiction/22518`

#### Scenario: Royal Road URL already at novel level
- **WHEN** the extractor receives
  `https://www.royalroad.com/fiction/22518/chrysalis/`
- **THEN** it returns `https://www.royalroad.com/fiction/22518/chrysalis`

#### Scenario: Royal Road host matching respects DNS label boundaries
- **WHEN** the extractor receives a recognized path on `WWW.RoyalRoad.com:8443`
- **THEN** it recognizes the Royal Road host and emits the canonical HTTPS origin without the input port

#### Scenario: Royal Road look-alike host keeps generic extraction
- **WHEN** the extractor receives `https://royalroad.com.example/fiction/22518/chrysalis/chapter/2857408`
- **THEN** it applies the existing generic extraction behavior and returns `https://royalroad.com.example/fiction/22518/chrysalis/chapter`

#### Scenario: Royal Road raw slug preserves encoded separators
- **WHEN** the extractor receives a recognized path whose novel slug contains `%2F`
- **THEN** it preserves `%2F` in the output slug without treating it as a path separator

#### Scenario: Unsupported Royal Road path is returned unchanged
- **WHEN** the extractor receives a Royal Road path with a non-numeric ID, an empty interior segment, a missing required segment, or extra segments after the chapter route
- **THEN** it returns the original input unchanged without throwing

#### Scenario: Unparseable URL does not throw
- **WHEN** the extractor receives `https://www.royalroad.com/fiction/%ZZ/chrysalis/chapter/2857408`
- **THEN** it returns the original input unchanged without throwing

#### Scenario: Non-Royal-Road extraction remains unchanged
- **WHEN** the extractor receives `https://www.freewebnovel.com/novel/example/chapter-1` or `https://example.com/novel/my-story/ch-1`
- **THEN** it returns `https://www.freewebnovel.com/novel/example` or `https://example.com/novel/my-story`, respectively

### Requirement: Reading-list bootstrap syncs canonical Royal Road addresses

`ReadingListBootstrapSync` SHALL continue to apply its existing reading-status
and chapter-URL resolution rules and derive the `novel_url` from the resolved
chapter URL through the shared extractor. For a recognized Royal Road URL, the
payload SHALL use the canonical novel address as `novel_url` and retain the
selected row's resolved chapter URL as `current_chapter_url`, its title as
`novel_title`, and null previous/next chapter URLs.

The seeded set SHALL continue to contain successfully seeded `novel_url`
strings. If an existing seeded value is a chapter-shaped Royal Road URL, it
does not match the new canonical novel address; bootstrap SHALL therefore send
the canonical address once on the next run. A successful 2xx result SHALL seed
the canonical address while retaining the old value and local rows. A failed
request SHALL leave the canonical address unseeded for the existing later-run
retry behavior. This change SHALL NOT rewrite, re-key, or delete stored phone
or server reading positions, or remove old seeded values.

Within one bootstrap run, eligible rows that resolve to the same recognized
Royal Road canonical address SHALL produce at most one dispatch for that
address. Bootstrap SHALL choose the row with the greatest `lastReadDate`; when
dates tie, it SHALL choose the first row in the existing reading-list query
order. The selected row supplies the title and current chapter URL. The group
retains the first-seen dispatch position. A canonical address already present
in the seeded set skips the whole group. Rows whose inputs are not recognized
Royal Road routes, including unrecognized Royal Road paths that fall back
unchanged, and all non-Royal-Road rows SHALL retain the existing per-row
behavior.

Choosing the most recently read local row avoids sending multiple near-
simultaneous updates for the same canonical key where a newer request timestamp
could otherwise belong to an older local row. Server timestamp enforcement
continues to reject a request older than the stored update. Chapter number is
not a monotonicity rule: a later reread of an earlier chapter is the most
recently read position and is acceptable to sync.

#### Scenario: A changed Royal Road seed is sent once
- **WHEN** the seeded set contains a chapter-shaped Royal Road URL but not the canonical novel address for a reading-list row
- **THEN** bootstrap sends one payload with the canonical address in `novel_url` and the resolved chapter URL in `current_chapter_url`

#### Scenario: Successful canonical Royal Road request seeds the new key
- **WHEN** the request for a canonical Royal Road address succeeds with a 2xx result
- **THEN** bootstrap adds the canonical address to the seeded set, keeps the old seeded value, and skips the canonical address on later runs

#### Scenario: Failed canonical Royal Road seed remains retryable
- **WHEN** a request for a canonical Royal Road address fails
- **THEN** bootstrap does not add that address to the seeded set and may send it again on a later run under the existing retry behavior

#### Scenario: Duplicate Royal Road rows select the latest local reading position
- **WHEN** multiple eligible rows resolve to the same unseeded canonical Royal Road address
- **THEN** bootstrap sends exactly one payload using the row with the greatest `lastReadDate`, breaking a tie with the first row in query order
- **AND** a later reread of an earlier-numbered chapter may be selected because latest read time, rather than chapter number, identifies the current local position

#### Scenario: Seeded Royal Road group is skipped and other rows remain independent
- **WHEN** multiple eligible Royal Road rows resolve to an address already in the seeded set
- **THEN** bootstrap dispatches none of those rows

#### Scenario: Non-Royal-Road and unrecognized rows remain independent
- **WHEN** non-Royal-Road rows or rows with unrecognized Royal Road inputs are pending
- **THEN** bootstrap retains their existing independent-row dispatch behavior
