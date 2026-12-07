# chg_lightnovelreader_009 Overlord emulator verification, 2026-12-07 (CST)

AVD Medium_Phone_API_35, -read-only, headless, no physical device. Package com.jeannius.lightnovelreader.v2.
No live backend: plain HTTP answered by the loopback stub (proxy_stub.py); CONNECT tunnelled only to www.royalroad.com:443 for public chapter pages.
Build under test: 851d4023, app-debug.apk bd3de327... (installed base.apk hash read back equal).

## Instrumented (CachedAudioPlaybackEmulatorTest, 2 named methods)
- On 851d402: OK (2 tests); logged outcome=replaced 54 ms and not_modified 10 ms (instrumented-851.log).
- On bf4b75e: first run failed on a stale global http_proxy saved in the AVD image (10.0.2.2:18777, found with a temporary one-line log, reverted, never committed); after clearing it, unchanged test failed on its own null-body assertion (fixed in 851d402).

## End to end through the reader, upgrading over a cache written by the pre-change build
Pre-change build 04d2d33d... (321a3ee). old.ogg 40 s (fd86359a...), new.ogg 70 s (8585c88a...). "plays" = media session PLAYING with that buffered duration.
- Seed (pre-change build): two chapters cached, old.ogg.
- Upgraded, server unchanged: 304, 0 body bytes, not_modified 1156 ms; plays 40 s; hashes unchanged.
- Server audio replaced: 200, replaced 1361 ms; both cache hashes = new.ogg; plays 70 s.
- Reopen: 304, 0 body bytes; plays 70 s.
- Server silent (20 s delay): header_timeout 3023 ms; plays cached 70 s.
- Server health down: offline_cached, no request; plays cached 70 s.
(ui-*.txt)

## Observations
- With /data 93% full Android removed cache/tts_audio while the app ran (existing task 6b125be15eedd0536cf955df). Cleared by lowering the storage threshold and uninstalling unused apps on the read-only emulator.
- Check durations here (0.65-1.9 s on first launch on this emulator) are far above the LAN server timings and include emulator start-up, proxying and hashing; the phone is unmeasured.
