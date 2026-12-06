# Design: Canonical Royal Road novel addresses

## Decision

Keep `NovelUrlExtractor` as the single extraction boundary and add a
Royal-Road-specific branch before the existing generic final-segment removal.
Both `ReaderFragment` and `ReadingListBootstrapSync` already use this shared
utility, so the change stays at the point where `novel_url` is derived. The
sync client, local schema, and server remain unchanged.

For a recognized Royal Road URL, use the canonical origin
`https://www.royalroad.com` and preserve the task's requested alias form:
`/fiction/<numeric-id>/<novel-slug>`. When the source has no novel slug, use
`/fiction/<numeric-id>`. Do not reduce the client URL to the server's numeric
identity key alone.

## Royal Road URL recognition

Parse the URI's raw path and split it on literal `/` characters without
percent-decoding first. Thus `%2F` or `%2f` inside a slug remains data in that
one segment; it never creates a route boundary. Preserve the raw slug segment
in the canonical output. Fiction and chapter IDs are non-empty ASCII decimal
digit sequences (`[0-9]+`); percent-encoded digits are not IDs. A slug is one
non-empty raw segment. Do not decode or otherwise validate slug contents.

Match the host case-insensitively when it is exactly `royalroad.com` or ends at
the DNS label boundary `.royalroad.com`; this includes `www.royalroad.com` and
rejects look-alikes such as `royalroad.com.example`. The input scheme and port
do not affect recognition: recognized URLs use the canonical HTTPS origin and
omit any input port. Query and fragment components do not participate in path
matching and are omitted from the result.

The accepted raw-path grammar is exactly one of these forms, with one optional
single trailing slash after the final segment:

```text
/fiction/<fiction-id>
/fiction/<fiction-id>/<novel-slug>
/fiction/<fiction-id>/chapter/<chapter-id>
/fiction/<fiction-id>/chapter/<chapter-id>/<chapter-slug>
/fiction/<fiction-id>/<novel-slug>/chapter/<chapter-id>
/fiction/<fiction-id>/<novel-slug>/chapter/<chapter-id>/<chapter-slug>
```

The final `chapter-slug` is discarded along with the chapter route. No other
suffix segments are accepted. Empty interior segments, including repeated
slashes, are invalid; the optional trailing slash is the only accepted empty
final segment. A missing novel slug is valid only in the explicit
`/fiction/<fiction-id>/chapter/...` form. A chapter route with a novel slug
requires exactly one slug segment before `chapter`. A route with multiple
segments after the chapter ID, or with a missing ID or required segment, is not
recognized. For example, `/fiction/22518/a%2Fb/chapter/2857408` is valid and
preserves `a%2Fb` as the novel slug, while `/fiction/22518/a//chapter/2857408`
and `/fiction/22518/a/chapter/2857408/part/extra` are not recognized.

The recognized path forms and outputs are:

| Input path | Canonical output path |
| --- | --- |
| `/fiction/22518/chrysalis/chapter/2857408` | `/fiction/22518/chrysalis` |
| `/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement` | `/fiction/22518/chrysalis` |
| `/fiction/22518/chapter/2857408` | `/fiction/22518` |
| `/fiction/22518` | `/fiction/22518` |
| `/fiction/22518/chrysalis/` | `/fiction/22518/chrysalis` |

An empty required segment, a non-numeric ID, an extra path segment, or any
other unrecognized path is not guessed at: return the original input
unchanged, matching the extractor's existing non-throwing fallback. A URI
parsing or reconstruction failure also returns the original input. These
malformed or unsupported inputs do not have a safely derivable novel
identity; the canonicalization guarantee applies to the recognized Royal Road
routes above.

For every non-Royal-Road host, retain the current behavior byte-for-byte,
including generic and freewebnovel.com extraction, query/fragment removal,
port handling, and malformed-input fallback. Do not change `ReaderFragment`
or the callers' chapter URL arguments as part of the extractor change.

## Reader and bootstrap behavior

`ReaderFragment` continues to pass `extractNovelBaseUrl(currentLink)` as
`novel_url` after successful content load. The full chapter URL remains in
`current_chapter_url`; previous/next URLs, title, timestamp, and device ID keep
their current behavior.

`ReadingListBootstrapSync` continues to derive `novel_url` from the resolved
chapter URL and to send the resolved chapter URL as `current_chapter_url`, with
null previous/next values. Its seeded set continues to contain novel URL
strings. A previously seeded Royal Road chapter-shaped string differs from the
new canonical novel address, so bootstrap includes the canonical address once
on the next successful seed. A 2xx callback adds the canonical address; old
seeded strings and local rows are not removed. A failed request remains
unseeded and follows the existing later-launch retry behavior.

The proposal includes duplicate-row handling because canonicalization makes
multiple Royal Road rows share one sync key, while the existing bootstrap
dispatches each unseeded `Novel` row independently. Leaving that behavior
unchanged would enqueue redundant writes to the same newly canonical key in
one run. Coalescing is therefore limited to the new identity collision this
change creates; it is not a general reading-list merge or a change to stored
rows.

For a bootstrap run, first apply the existing reading-status and chapter-URL
resolution rules. Group only rows whose input is a recognized Royal Road
route under the same canonical `novel_url`. Keep the first-seen position of
each group in the pending dispatch order. If the canonical key is already in
the seeded set, dispatch none of that group's rows. Otherwise dispatch exactly
one payload for the group: choose the row with the greatest `lastReadDate`;
when dates tie, choose the first row returned by the existing reading-list
query. Use that selected row's title and resolved chapter URL. Rows that do not
produce a recognized Royal Road route, including malformed Royal Road inputs
that fall back unchanged, retain the current independent-row behavior, as do
all non-Royal-Road rows.

Choosing the most recently read row uses the best available local signal for
the position to sync. This avoids issuing several near-simultaneous writes to
the shared key where a later-generated request timestamp could belong to an
older local row. The server's timestamp guard rejects an older request
arriving after a newer one. It orders sync events by timestamp, not by chapter
number: an intentional later reread of an earlier chapter remains the current
reading position and is acceptable. The callback seeds the one canonical key
after a successful request; failures remain eligible for the existing later
launch retry. No local database records or server documents are merged,
re-keyed, overwritten, or deleted. Non-Royal-Road pending-row and dispatch
behavior does not change.

## Server identity and existing data

The task-provided pipeline source derives its V2 Royal Road identity from the
numeric fiction ID and constructs the alias as
`https://www.royalroad.com/fiction/<id>/<slug>` when a slug is present. The
selected client address therefore matches that alias while retaining the form
requested by the task. An ID-only client address would be stable across slug
changes and mirror the V2 key directly, but it would depart from the requested
novel URL and does not improve the V1 reading-position key contract: the V1
store is keyed by the exact `novel_url` string. The alias form is the chosen
tradeoff; different slug aliases can remain distinct V1 keys even when the V2
identity matches.

The supplied production read (2026-12-05, about 20:20 CST) found 77 Royal Road
reading positions, all chapter-shaped across two fiction IDs, and 37
chapter-shaped render policies with none paused; there was no pending Royal
Road render queue item. The new novel-shaped key has no existing policy, so
the pipeline will use its default policy for that key unless server-side policy
handling changes later. Existing chapter-shaped positions and policies remain
as they are. This change performs no server read or write and does not alter
that behavior. The deployed render-daemon was reported as version 1.0.56; the
quoted source revision was not verified against the deployed source. T295
(`6b148808fe449a8c375125b4`) owns the decision about stored-value migration;
this design makes no such decision.

## Confirmed bootstrap input issue

The current code confirms that `ReaderFragment.saveTitleCurrentLink()` stores
`extractChapterFromTitle(titleAndHost)` in `Novel.currentChapter` when the title
contains a matching chapter pattern. That helper returns display text such as
`Chapter 123`, while `ReadingListBootstrapSync.resolveChapterUrl()` prefers
any non-empty `currentChapter` over `Novel.url`. In that case bootstrap may
pass display text rather than a URL to the extractor and sync client. This is a
separate pre-existing input-selection issue; it does not produce a
`/chapter/`-shaped URL, and this change does not silently broaden into changing
that preference. It should be reported for separate follow-up consideration.

## Specification and verification plan

The Spec-phase delta should update the tracked `reading-position-sync`
extraction scenarios in place: preserve every existing non-Royal-Road
statement that remains true, add the accepted Royal Road forms and bootstrap
resend/coalescing contract, and explicitly list any replaced generic-only
extraction statements. Both existing senders remain covered by the shared
extractor contract. A repository search also finds the pre-existing, untracked
`bulk-reading-list-sync` capability's generic extractor table. That protected
untracked path is not changed here; its stale Royal Road statement is a known
specification reconciliation follow-up.

Focused unit coverage will retain the freewebnovel and generic regression
cases and add host-boundary, ASCII numeric-ID, slug/no-slug, chapter-slug,
trailing-slash, query/fragment, novel-level, non-numeric, and unrecognized-path
cases. Path cases will cover encoded slash preservation, repeated/empty
segments, an extra chapter suffix segment, and the exact accepted forms above.
Bootstrap coverage will assert the changed canonical key is seeded once, the
payload keeps the selected row's chapter URL and title, duplicate recognized
Royal Road rows select the greatest `lastReadDate` (first query row on a tie)
and dispatch once, and non-Royal-Road duplicate behavior stays unchanged.
Existing instrumented assertions must stay consistent; the implementer will
not run emulator or instrumented tests. The implementer may run only named
focused Gradle unit tests in a warm checkout. The Overlord runs the full suite
on server2 and the requested emulator sync check on the committed
Implementation head; those runs are recorded as Overlord-run work.

