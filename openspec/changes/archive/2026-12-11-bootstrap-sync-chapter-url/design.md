# Design: Validate bootstrap chapter URL candidates

## Decision

Change only `ReadingListBootstrapSync.resolveChapterUrl()` and the skip path
that handles a row when it returns no URL. Keep the existing reading-list
iteration and all later URL extraction, seeded-set, dispatch, and callback
behavior intact.

Treat `Novel.currentChapter` as the preferred chapter address only when it is
an absolute HTTP or HTTPS URL with a non-empty host. If it is not, try
`Novel.url` using the same rule. If neither value qualifies, return no
chapter URL; the row is skipped before either `NovelUrlExtractor` or the sync
client receives it.

## URL predicate and compatibility

Trim each candidate before parsing and return that trimmed candidate without
rewriting its path, query, fragment, or encoding. Use the same `java.net.URL`
constructor and accessors in production and JVM unit tests: construction must
succeed, the protocol must be `http` or `https` (case-insensitive), and
`getHost()` must be non-null and non-empty.
Construction and accessor failures classify only that candidate as invalid;
they must not escape the row loop.

This resolver uses `URL` construction and its HTTP(S) protocol and host checks
as the complete predicate; it does not add a `URI` parse as a second check.
Therefore a raw-space path (or another raw character rejected by `URI`) remains
eligible whenever `URL` accepts it as an absolute HTTP(S) address with a
non-empty host. Pass that value downstream in its trimmed original form; do
not percent-encode or otherwise repair it. This preserves legacy chapter
addresses that bootstrap can currently sync. The reader's separate
`new URL(value).toURI()` load check can reject a raw-space value, but that does
not make this resolver reject it. The model and backup importer can persist
arbitrary strings; if a candidate is rejected by the `URL` parser itself, try
the alternate field, then skip and log the row only if neither candidate
passes the stated predicate.

Display text such as `Chapter 123` has no absolute HTTP(S) protocol and host,
so it falls through to `Novel.url`. If both fields contain display text,
relative paths, unsupported schemes, empty hosts, or values the `URL` parser
itself cannot handle, the row is skipped.

## Row handling and unchanged behavior

When no candidate qualifies, emit one warning line for that row with the
database row ID and a fixed reason such as
`ReadingListBootstrap: skipped novel id=<id> reason=no-valid-chapter-url`.
The ID is assigned by `NovelDatabaseHelper.cursorToNovel()` and identifies the
persisted row without logging either candidate URL. Then continue the existing
loop so later rows can still sync.

When both candidates are valid, `currentChapter` still wins. When only
`Novel.url` is valid, it becomes the chapter URL passed to the existing
extractor and `current_chapter_url` payload field. The resolver does not
change Royal Road keying or row grouping, selection of the greatest
`lastReadDate` (first query row on a tie), first-seen dispatch order, seeded
set contents, or the independent-row path for non-Royal-Road inputs.
`ReaderFragment` storage behavior, the server, and the database schema remain
unchanged.

## Verification design

Add bootstrap unit cases proving that a non-URL `currentChapter` falls back
to a valid `Novel.url`, that two non-URL candidates produce one row-ID warning
and do not prevent a later valid row from syncing, and that a URL-parser-valid
HTTP(S) raw-space path remains eligible unchanged even though `URI` rejects
it. Retain and run the existing Royal Road de-duplication case to pin that its
keying and dispatch behavior are unchanged.
The spec delta adds the URL-selection and skip/log requirement to the tracked
`reading-position-sync` capability.

The implementer will not run Gradle, tests, emulator checks, adb, or an APK
build on this laptop. The Overlord runs the full app unit suite on server2
from the committed revision; this design therefore makes no compilation or
test-pass claim.
