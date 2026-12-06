## Why

`NovelUrlExtractor` currently derives a novel address by removing only the final path segment. For a Royal Road chapter URL, that leaves a `/chapter/<chapter-id>` URL, so the reader content-load sync and reading-list bootstrap send a chapter-shaped `novel_url`. This gives the same novel multiple sync identities and disagrees with the Royal Road identity used by the server pipeline.

## What Changes

- Canonicalize recognized Royal Road chapter URLs to the novel address `/fiction/<numeric-id>/<slug>`, or `/fiction/<numeric-id>` when the source URL has no slug. Recognize hostnames at a real `royalroad.com` label boundary and leave look-alike hosts such as `royalroad.com.example` on the existing generic path.
- Preserve the existing extraction behavior for freewebnovel.com and every other non-Royal-Road host.
- Make unresolvable Royal Road URL shapes fail without throwing, and define behavior for chapter URLs with and without a chapter slug, trailing slashes, query/fragment components, novel-level URLs, missing novel slugs, and malformed or unrecognized Royal Road paths.
- Keep both senders on the shared extractor: `ReaderFragment` content-load sync and `ReadingListBootstrapSync`.
- Specify the reading-list bootstrap payload and its one-time resend when the canonical Royal Road address differs from a previously seeded chapter-shaped value. Define duplicate-row behavior when multiple local rows resolve to the same novel address.
- Do not rewrite or delete reading positions already stored on the phone or server, change local storage/schema, or modify server behavior. The server-side identity and policy consequences will be documented as constraints, not changed here.

## Known Specification Limit

The existing untracked `bulk-reading-list-sync` specification contains a `NovelUrlExtractor` table whose general rule that URLs with two or more path segments lose their final segment will no longer hold for Royal Road hosts. This change will put the Royal Road rule in the tracked `reading-position-sync` capability, where it governs both the reader content-load sender and reading-list bootstrap. The `bulk-reading-list-sync` specification and its archived change are outside this change: they must not be modified, moved, staged, or given a delta. Reconciling that specification after it is committed is a follow-up for the Overlord to file.

## Capabilities

### Modified Capabilities

- `reading-position-sync`: define Royal Road novel-address extraction and its behavior for both the reader sync caller and reading-list bootstrap, including the canonical bootstrap payload, one-time resend, duplicate rows, and existing non-Royal-Road extraction behavior.

## Impact

- **Android code:** shared `NovelUrlExtractor`, its unit tests, and the two existing sync callers.
- **Specifications:** update only the tracked `reading-position-sync` capability. The untracked `bulk-reading-list-sync` specification has a general extraction rule that will no longer hold for Royal Road hosts; it remains untouched and receives no delta in this change.
- **Verification:** focused unit tests will cover both supported host shapes, generic and freewebnovel preservation, the defined Royal Road edge shapes, and the bootstrap payload behavior. The Overlord will run the full unit suite on server2 and the requested emulator sync check on the laptop from the committed Implementation head. Instrumented extraction tests will be reviewed for consistency but will not be run by the implementer.
- **Out of scope:** server code or production data, phone/server reading-position re-keying, local database schema, unrelated cache or queue behavior, UI changes, and physical-device installation.
