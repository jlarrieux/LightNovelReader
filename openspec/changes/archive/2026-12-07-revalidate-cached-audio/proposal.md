# Revalidate cached audio before playback

## Why

S1-mini playback currently uses a cache hit immediately, so it can play a
locally cached chapter without checking whether the server has since replaced
the rendered audio. Adding a freshness check before selecting the playback
file needs a clear response-time contract: the shared OkHttp client has a
10-second connect timeout and a 30-second read timeout, but no total call
timeout. A silent response can therefore delay cached playback for 30 seconds
per stalled read, with no total wall-clock bound.

The Overlord's read-only LAN measurement on 2026-12-07 at 10:46 CST covered
conditional GETs with `If-None-Match: *` for 150 rendered chapters on
192.168.1.253:8880. The 144 responses that returned 304 had p50 47 ms, p95
98 ms, p99 132 ms, and a maximum of 148 ms; the other six returned 404. The
server reads and hashes the full file for each check. The phone's network path
was not measured. The selected 3-second header budget is about 20 times the
largest observed LAN response, while remaining a judgment that must be
revisited if phone measurements warrant it.

## What Changes

- Before playing a cached S1-mini chapter, perform a freshness check and choose
  the playback bytes only after that check resolves. For a cached next chapter,
  prefetch performs the same freshness and replacement decision before it skips
  work or refreshes the cache.
- Give the freshness decision one 3-second budget, starting when the
  revalidation call starts and including connection setup, through receipt of
  the HTTP status and headers. If no response headers arrive within the
  budget, cancel the call, leave the cached file and its metadata untouched,
  and play the cached file.
- An unchanged representation selects the cached file without downloading an
  audio body, including for cache entries installed before this change that
  have no stored ETag. Since the server ETag is the SHA-256 of the audio bytes,
  Design will choose how to establish the matching validator for both new and
  legacy cache entries, and weigh the options' storage and phone-cost
  tradeoffs. The chosen mechanism must preserve this zero-body outcome.
- A 304 with a missing or different ETag follows the server-contract retry
  inside the original 3-second playback budget; it does not receive another
  full budget.
- Any failed or unsupported freshness check leaves the cached file untouched.
  Playback uses that cached file; prefetch keeps it and ends without treating
  it as a successful refresh.
- A 200 response received within the header budget proceeds to body download
  with the existing client timeouts. Verify the downloaded audio, atomically
  replace the cached file, and play the replacement. If download, verification,
  or replacement fails, preserve and play the cached file.
- Do not apply the 3-second budget to the response body. A body read can wait
  up to the existing 30-second read timeout when a read stalls, and the body
  has no total wall-clock bound; a sufficiently slow stream can therefore
  delay playback without a fixed upper limit. This is the cost of playing a
  successfully replaced file before playback begins.
- Log each playback and prefetch check's outcome and duration in milliseconds.
  The playback freshness decision uses the 3-second header budget. Prefetch
  applies the same freshness and replacement rule with the existing client
  timeouts, while retaining its Wi-Fi-only setting and cancellation behavior;
  it does not use the playback budget because it is a cancellable background
  cache-fill path rather than a playback-start gate. Uncached playback and all
  other requests keep today's timeouts.
- Cover the header deadline and body behavior with tests using an injectable
  bound or clock, without sleeping for three seconds. In particular, late
  headers must select the cache, while headers inside the bound followed by a
  slow body must not have that body cut off by the header deadline.

## Capabilities

### Modified capabilities

- **`reader-ux`** — cached S1-mini playback waits for freshness resolution, then
  plays either the cached bytes or a verified replacement.
- **`tts-job-client`** — add bounded-header conditional revalidation for a
  cached chapter and preserve existing network timeouts for body downloads and
  uncached requests.
- **`audio-cache`** — support establishing the matching server validator for
  the exact cached audio revision, including existing entries without stored
  ETags, and retain the previous playable file when replacement does not
  complete successfully. Design will select the validator mechanism.
- **`chapter-prefetch`** — revalidate a cached next chapter before skipping it,
  replace it when the server has newer audio, and retain Wi-Fi-only and
  cancellation behavior while using existing request timeouts.

No new capability is introduced. The server contract is consumed as-is; this
change does not propose a backend or deployment change.

## Impact

- **`TtsJobClient`** — coordinate the conditional request, the shared header
  deadline (including any contract-required 304 retry), response validation,
  body download, cancellation, fallback, and per-check duration logging.
- **`AudioCacheManager`** — support the selected validator mechanism for each
  cached file, including legacy entries without a stored ETag, while ensuring
  a replacement failure leaves the prior playable file available. Design owns
  the mechanism and its phone-cost tradeoffs.
- **`ReaderFragment`** — route a cache hit through revalidation and start
  playback only after the client selects the cached or replacement file.
- **`ChapterPrefetcher`** — check freshness for cached next chapters and refresh
  replaced audio under its existing background timeout and cancellation rules.
- **Specs and tests** — update `reader-ux`, `tts-job-client`, `audio-cache`,
  and `chapter-prefetch` contracts and add regression coverage for playback
  timeout fallback, slow response bodies, ETag retry budget sharing,
  replacement failure preserving the cached copy, and cached-prefetch refresh.

## Out of scope

- Starting cached playback immediately while revalidation runs asynchronously
  and switching audio during an open chapter.
- A total timeout for a replaced-file body download.
- Changing timeouts for uncached playback, prefetch, or unrelated requests.
- Measuring the phone network path or changing the selected 3-second bound
  without a new decision.
- Backend, database, or deployment changes.
- Installing the app on a physical device is not part of this change.
