## Why

`ReadingListBootstrapSync.resolveChapterUrl` currently prefers any non-empty `Novel.currentChapter` value over `Novel.url`. The reader can store display text such as `Chapter 123` in `currentChapter`, so bootstrap may pass that text to `NovelUrlExtractor` and send it as `novel_url` and `current_chapter_url` in the reading-position request. Bootstrap should select a URL before constructing or sending the sync payload.

## What Changes

- Treat `currentChapter` as the preferred chapter URL only when it is a URL; otherwise fall back to `Novel.url` when that value is a URL.
- Skip the row and emit a log line when neither value is a URL, so display text is never sent to URL extraction or the reading-position endpoint.
- Add unit tests for fallback from non-URL `currentChapter` to `url`, skipping and logging when both values are non-URLs, and preservation of the existing Royal Road de-duplication behavior.
- Add a requirement to the tracked `reading-position-sync` capability describing URL selection and the skip behavior.
- Keep `scripts/server2_result_gate.py`'s `MIN_EXECUTED_TESTS` equal to the declared `@Test` count as tests change.

## Capabilities

### Modified Capabilities

- `reading-position-sync`: specify how reading-list bootstrap selects a URL for sync and what happens when neither stored value is a URL.

## Impact

- **Android code:** `ReadingListBootstrapSync` URL resolution and its unit tests.
- **Specification:** add a requirement to the tracked `reading-position-sync` spec.
- **Test gate:** update `scripts/server2_result_gate.py` if the declared unit-test count changes.
- **Verification:** the Overlord will run the full app unit suite on server2 from a committed revision. The implementer will not run Gradle, tests, an emulator, adb, or an APK build on the laptop; no compilation or test result will be claimed by the implementer.
- **Out of scope:** changes to `ReaderFragment` storage behavior, server code, database schema, the listed pre-existing untracked OpenSpec paths, or device/emulator verification by the implementer.
