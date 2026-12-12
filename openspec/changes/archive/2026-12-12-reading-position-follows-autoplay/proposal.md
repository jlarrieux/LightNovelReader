# Proposal: Keep the saved position aligned with auto-play

## Why

Cached auto-play can continue after the reader fragment is gone, but the saved
reading position is currently updated by the reader's content-load path. After
audio advances to the next cached chapter, reopening the app can therefore
return to the chapter that was loaded before playback advanced instead of the
chapter the listener heard.

## Proposed change

When `TtsPlaybackService` successfully starts the next chapter through its
existing auto-advance path, update the saved reading position to that chapter.
Use the candidate's parsed title and neighboring links to update the existing
local position data and call the existing server sync client. The write path
must work from the playback service or another application-scoped component,
without requiring a live `ReaderFragment`, and should share the existing local
position semantics rather than create a second bookmark format.

This change updates the existing `exoplayer-playback` handoff and
reader-position requirement to allow saved-position and server-sync updates on
successful auto-advance. The reader URL, visible chapter, and in-memory reader
navigation remain on the chapter already displayed; auto-play does not turn
the page or load reader content.

## Behavior boundaries

- Move the saved position only when the existing auto-advance path accepts the
  candidate and the next chapter starts playing. Prefetch alone never moves
  the position.
- If the current page has no next link, or its directly linked next chapter is
  missing or not ready, there is no candidate: auto-play stops and the saved
  position remains on the last chapter that actually started playing. Never
  search ahead or skip a missing chapter.
- End-of-chapter sleep, forward-skip-to-end, stale or missing cache data, and
  a failed next-chapter start do not advance the saved position.
- A server sync remains asynchronous and best-effort. Attempt it once through
  the existing sync client after the local write; on failure, log and drop
  that attempt without blocking playback, retrying, or showing new UI. The
  local position remains advanced, so the server may lag until a later
  successful sync.
- The screen continues to show its loaded chapter. Until it follows playback
  too, rotating the phone may still show the old chapter while the saved
  position is ahead.

## Expected impact

The change is limited to the successful auto-advance position-write seam, the
existing `exoplayer-playback` requirement, focused JVM coverage, the server2
minimum executed-test count, and README behavior notes. Tests will use the real
production seam and cover that a missing or not-ready next chapter cannot move
the saved position beyond the last chapter that actually started. The README
will state that real-device behavior is unverified. No Gradle, test, emulator,
or adb command will run on this laptop; the Overlord will run the full JVM
suite on server2 from the implementation commit.
