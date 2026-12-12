# Tasks: 30-second skips from media next/previous

## Deliverables

- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java` route recognized media-button events through the production skip handler.
- `app/src/main/java/com/jeannius/lightnovelreader/tts/MediaButtonSkipHandler.kt` provide the shared, directly testable key-event dispatch seam.
- `app/src/test/java/com/jeannius/lightnovelreader/tts/MediaButtonSkipHandlerTest.kt` cover dispatch and consumption behavior with JVM tests.
- `scripts/server2_result_gate.py` raise the minimum executed-test floor to the updated declared inventory.
- `README.md` (checklist: readme) describe the shipped behavior and keep the declared-test inventory current.

## Implementation

- [x] Add a Kotlin production handler seam and call it from `TtsPlaybackService`'s `MediaSession.Callback.onMediaButtonEvent`. Map initial `KEYCODE_MEDIA_NEXT` key-down to the existing forward 30-second skip and initial `KEYCODE_MEDIA_PREVIOUS` key-down to the existing backward 30-second skip. Preserve the existing rewind and fast-forward mappings. Consume key-up and repeated key-down events for all four recognized keys without another skip; leave unrelated keys unhandled. Keep the current `onConnect()` command removals, chapter-boundary behavior, and no-chapter-change/no-auto-play behavior unchanged. Leave key codes 272 and 273 unhandled.
- [x] Add exactly four JVM `@Test` declarations that invoke the production dispatch seam used by the callback. Cover NEXT and PREVIOUS direction, existing REWIND and FAST_FORWARD direction, one-skip-only behavior for initial key-down versus key-up/repeats, and unchanged handling of key codes 272 and 273. Use recording callbacks to verify whether and which skip action runs; do not duplicate the dispatch mapping in test-only code.
- [x] Update the server2 minimum and README inventory to 281 declared tests across 23 Java/Kotlin test files, reflecting the four new tests and the new test file. Keep the minimum equal to the repository's actual declared-test count.

## Verification limits

Verification is JVM unit tests only. Do not run Gradle, tests, an emulator, adb, build, APK production, deployment, or installation on this laptop. The implementation handoff must say that nothing was compiled; the Overlord runs the full unit suite on server2 from the implementation commit.
