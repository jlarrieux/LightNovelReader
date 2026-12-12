# Proposal: Recreated reader opens at the saved chapter

## Why

Since auto-play began updating the saved reading position, audio can move the
saved chapter ahead while a visible `ReaderFragment` stays on the chapter it
loaded. The fragment saves its loaded chapter in instance state. On recreation,
`onCreateView()` reads the newer local position but skips content loading when
instance state exists; `onViewStateRestored()` then restores the older chapter
and cached content. The recreated reader can therefore display a chapter older
than the saved position.

## Proposed change

When the reader is recreated, restore its display from the saved chapter when
the saved position is applicable to the reader's current novel and is newer
than the chapter in saved instance state. Keep a reader that is alive and
visible on its loaded chapter while playback advances. A fresh library
navigation with an explicit `url` argument must continue to open that requested
chapter.

The Design phase will define which source wins when saved instance state and
the saved position disagree, including how to establish that a saved position
belongs to the same novel. It will cover no saved position, an equal position,
a position for a different novel, and a fresh explicit-URL launch. This change
will use the existing saved-position data and navigation flow; it will not add
a storage format or redesign navigation.

## Scope

- Reconcile the saved reading position with reader instance state only when a
  reader is recreated.
- Preserve current live-reader behavior: playback does not turn the page or
  replace the loaded chapter while the reader remains visible.
- Preserve explicit URL arguments on fresh launches.
- Update only the reader-position behavior in the existing
  `Handoff lifetime and reader-position boundary` requirement.
- Add JVM coverage through the production decision seam, keep the server2
  minimum-executed-test threshold and README test count aligned with the
  declared test inventory, and state that real-device behavior is unverified.

## Source findings

`ReadingPositionRepository.saveReadingPosition()` writes the existing local
current-chapter file, but the repository has no read method. In
`ReaderFragment`, `loadSavedData()` reads that file; `onCreateView()` starts a
content load only for a fresh launch; and `onViewStateRestored()` restores the
instance-state chapter, neighboring links, and cached content. This ordering
explains why recreation can retain stale display state after auto-play advances
the saved position.

The archived auto-play Design says that playback updates saved position while
the reader's loaded URL, content, and navigation remain tied to what it loaded.
This proposal adds the later recreated-reader behavior without changing that
live display boundary.

## Verification boundary

JVM unit tests will exercise the production decision logic. The implementer
will not run Gradle, tests, an emulator, or adb on this laptop. Nothing will be
compiled locally; the Overlord will run the full unit suite on server2 against
the exact implementation commit. Real-device behavior remains unverified.
