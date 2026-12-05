# chg_lightnovelreader_006 Overlord verification, 2026-12-05

AVD Medium_Phone_API_35, -read-only, emulator-5554, no physical device. Package com.jeannius.lightnovelreader.v2.
All plain HTTP answered by the loopback stub (proxy_stub.py); CONNECT tunnelled only to www.royalroad.com:443 for public chapter pages. No live backend.
APKs: pre-upgrade 4c6228ed... (main 7fd2dba), upgrade b41f2312... (e6d6684). Installed base.apk hash read back equal.

First attempt discarded (discarded-wrong-package/): it drove the unrelated older preinstalled package com.jeannius.lightnovelreader (1.54).

- Old app, stub down: chapters queued. Stub up: old app sent POST /api/tts/jobs twice (job-1, job-2), the positive control. Stub down again: one more entry queued.
- Before upgrade: 1 queued entry, 2 in-flight records.
- Upgraded app, stub down: tts_job_queue.jsonl 0 bytes; in-flight untouched.
- Stub up (job-1 completed, job-2 404): status job-1, audio job-1, status job-2; audio cached; in-flight 0 bytes.
- Prefetch with rendered audio: one GET prerendered-audio, chapter 5 audio cached.
- Play of chapter 5: media session PLAYING, position 9793 -> 21393 ms, no lookup for chapter 5.
- Prefetch/Play misses: GET lookup only.
- POST /api/tts/jobs total: 2, both from the old app. No FATAL EXCEPTION.

Side observation (existing task 6b125be15eedd0536cf955df): with /data 94% full, cache/tts_audio was absent while the upgraded app ran. In B2 only job-1 status reads were logged (no audio request, job-2 never reached). From the code, the temp file cannot be created in a missing folder and the cycle returns for retry, as the base code also does on a download I/O error. The attribution of the removal to Android low-storage cleanup is inferred from DeviceStorageMonitorService log lines. After freeing space (removing preinstalled packages on the read-only emulator) and restarting the app, reconciliation completed.

## server2 full unit suite

- e6d6684: run 2a847a38-ed97-40d4-8470-c956de2f3039, passed, 204/204 (floor 204), exit 0, /tmp peak 836227072, cleanup complete.
- 2314670: run 4c602caa-28b6-453f-814b-53f62b19f065, passed, 204/204 (floor 204), 0 exclusions, exit 0, /tmp peak 836255744, disk floor not crossed, cleanup complete.
- b06a2c9 and e379c0c change no file under app/, scripts/ or server2-test-exclusions.json relative to 2314670.
- Full result files are on the laptop under ~/.talaria/overlord-runs/lnr-t006b-nosubmit-20261205/.
