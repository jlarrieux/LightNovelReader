# chg_lightnovelreader_007 Overlord emulator check, 2026-12-05 (CST evening)

AVD Medium_Phone_API_35, -read-only, emulator-5554, no physical device. Package com.jeannius.lightnovelreader.v2.
All plain HTTP answered by the loopback stub (proxy_stub.py, now logging the novel_url and current_chapter_url of each reading-position POST); CONNECT tunnelled only to www.royalroad.com:443. No live backend.
APKs: pre-change e6d6684 build b41f2312... (pre-change.apk; the extractor and bootstrap code are unchanged between it and df72e7f), new build 04d2d33d... from 321a3ee (incremental warm :app:assembleDebug --offline, 27 s). Hashes in *.sha256.
Seeded local rows (status READING): fixture row (lightnovelreader.me), two rows of one Royal Road fiction (older .../chapter/2857408/chapter-one, newer .../chapter/2900000/chapter-two), one freewebnovel row.

- Pre-change app, bootstrap (positive control): 4 reading-position POSTs; both Royal Road rows sent chapter-shaped keys (.../chrysalis/chapter/2900000 and .../chrysalis/chapter/2857408).
- New app after upgrade, bootstrap: log "pending=1 already=2 dispatched=1"; exactly one POST, novel_url https://www.royalroad.com/fiction/22518/chrysalis with the newer row's chapter URL; the freewebnovel and fixture rows were not resent; log "seeded novel=https://www.royalroad.com/fiction/22518/chrysalis".
- New app, reader content load of https://www.royalroad.com/fiction/21220/mother-of-learning/chapter/301778/1-good-morning-brother: one POST with novel_url https://www.royalroad.com/fiction/21220/mother-of-learning and the full chapter URL as current_chapter_url.
- POST /api/tts/jobs in the whole run: 0. No FATAL EXCEPTION. Nothing stored was deleted.
Not checked: the reader path on the pre-change app (same extractor call), a physical phone, the live backend.

## server2

Commit 5f694d9887ed4e6131e6ad2b7f0ccf592326c542, run 5a2b7ed3-605d-4fe3-a6b0-18db8276fe06: outcome passed, build succeeded, test passed exit 0, SERVER2_RESULT_GATE executed_non_skipped 214, reported_total 214, minimum_executed 214, excluded tests 0, /tmp peak 836,280,320 bytes, disk floor not crossed, cleanup complete. An earlier attempt on the same commit was refused runner_busy (run e5e60216-35cd-453f-97a8-5b12d6365ee8) and started nothing.
