# status.html claim evidence

The page was written from the sources below. Each claim is stated once in the page; section names identify that location. Akasha facts were read by the Overlord on 2026-12-11 04:17 CST and are cited by ID as supplied in the kickoff.

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Updated 2026-12-11; describes code at base commit `c6bcdac`. | Kickoff identifies base as `c6bcdac`; the header describes that base and does not claim to identify the commit that will contain the page. |
| Header | The page is about LightNovelReader; the name is read as describing a light-novel reader. | `README.md:1,7` describes the app as a light-novel reading app. The interpretation of the repository name is editorial. |
| MVP | Increment title and id; active state; project. | Akasha increment `6b1224bf82579c0b8b0226c6`, project `69cc51b276e7c259b1918250`, as supplied in kickoff. |
| MVP | Value `pre_mvp`, evidence pointer, and as-of date. | `status.md:14`, copied as recorded. The displayed update date is the requested page update date (2026-12-11). |
| MVP | Pixel MVP acceptance awaits the APK route. | Akasha task `6b1224e782579c0b8b0226c9`, blocked by APK route `6b1ba894b8214b1d887422b6`, per 2026-12-11 04:17 CST read; `status.md:17`. |
| Logging | No increment; app logger writes Android info log entries. | No increment in repository project Akasha increment read (2026-12-11 04:17 CST); `app/src/main/java/com/jeannius/lightnovelreader/JeanniusLogger.java:5-17`. |
| Observability | No increment; no app observability status asserted. | No increment in repository project Akasha increment read (2026-12-11 04:17 CST). |
| Alerting | No increment; gated until MVP by Alerting Rules Rule 1. | No increment in repository project Akasha increment read (2026-12-11 04:17 CST); Alerting Rules skill Rule 1, per kickoff. |
| Security | No increment; security review not yet recorded; newly filed task. | No increment per Akasha read (2026-12-11 04:17 CST); task `6b1bce8edff15c102fb69006`, filed 2026-12-11 04:21 CST, “Review the Android app's backup and network-security manifest settings.” Source detail retained for evidence only: `app/src/main/AndroidManifest.xml:10-15`. |
| Backups and recovery | No increment; app has JSON novel export/import and Google Drive database backup/restore code; Android backup rule files contain only sample/empty rules. Whether any backup is configured or usable on a device is unknown. | No increment in repository project Akasha increment read (2026-12-11 04:17 CST); `BackupHelper.java:40-73,75-130`; `CloudBackupManager.java:29-31,90-125,215-325`; `backup_rules.xml:1-13`; `data_extraction_rules.xml:1-19`; manifest references both rules at `AndroidManifest.xml:10-15`. |
| Deployment | No increment; APK declaration exists but Janus builder is not installed, so nothing has run there; installed Pixel build is unknown/unverified. The APK-route fact is stated in MVP. | No increment in repository project Akasha increment read (2026-12-11 04:17 CST); `README.md:330-337`; `status.md:16-17`; `README.md:317-337`; Akasha task `6b1ba894b8214b1d887422b6`. |
| Open work | Offline-queue emulator check blocked; cache-folder check, leaving-reader check, auto-advance ruling, tests not fully green, instrumented route, dependency-checksum decision. | Akasha reads at 2026-12-11 04:17 CST: `6b12cab6917c474d85ebc922` blocked by `6b1ba890b8214b1d887422b5`; `6b125be15eedd0536cf955df`; `6b125be45eedd0536cf955e0`; `6b125be85eedd0536cf955e1`; `6b139597574c6df5ba49d4a4`; `6b13791fa7a7123e602a23ca`; `6b13950dc39990c7bbffc30e`. Cache-folder device check: `status.md:30-31,115-116`; non-green test state: `status.md:18`. |
| Sources and scope | Other Akasha project increments are excluded because they belong to their own systems. | Akasha increment reads at 2026-12-11 04:17 CST for projects `69d4036c76e7c259b191828f`, `69d5ad6adf08d2f1594f0206`, and `6b1322375729529b263b0ba8`, per kickoff. |

| Header | The page describes code at the supplied base `c6bcdac`; `status.md:4` has a different anchor. | Kickoff base is `c6bcdac`; `status.md:4` says `678c537`. The page does not claim a commit that includes itself. |

## Update 2026-12-11, chg_lightnovelreader_016

Replaces the Header, Security and Open work rows above.

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `f380a17`. | `git log`: last commit of chg_lightnovelreader_016. |
| Security | Settings read from source; outcome still to be written down. | Akasha task `6b1bce8edff15c102fb69006`, updated 2026-12-11. |
| Open checks | Auto-play on emulator; tab switch ends playback; next/previous do nothing. | `~/.talaria/overlord-runs/lnr-emulator-20261211/manifest.md`. |
| Open checks | Position does not follow auto-play. | `openspec/specs/exoplayer-playback/spec.md`, requirement "Handoff lifetime and reader-position boundary". |
| Open checks | Tests not fully green. | `status.md`, At a glance, Tests. |

## Update 2026-12-11, chg_lightnovelreader_017

Replaces the Header row and the headphone line in Open checks.

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `c38b3a3`. | `git log`: last implementation commit of chg_lightnovelreader_017. |
| Open checks | Next/previous keys skip 30 s, unit-tested only; car on-screen controls unavailable by design. | `openspec/specs/exoplayer-playback/spec.md`, requirement "MediaSession fixed-skip controls and media-button events"; server2 run `7adf7f4b-a7c8-4272-bdb7-33ccdc7894d6`. |

## Update 2026-12-11, chg_lightnovelreader_018

Replaces the Header row and the tab-switch line in Open checks.

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `5fc05bb`. | `git log`: last implementation commit of chg_lightnovelreader_018. |
| Open checks | Leaving the reader no longer ends playing audio, unit-tested only. | `openspec/specs/exoplayer-playback/spec.md`, requirement "TtsPlaybackService as foreground bound service". |

## Update 2026-12-12, chg_lightnovelreader_019

Replaces the Header row and the saved-position line in Open checks.

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `a8399b9`. | `git log`: last implementation commit of chg_lightnovelreader_019. |
| Open checks | The saved position follows auto-play, the screen does not, unit-tested only. | `openspec/specs/exoplayer-playback/spec.md`, requirement "Handoff lifetime and reader-position boundary". |

## Update 2026-12-12, chg_lightnovelreader_020

Replaces the Header row and the Backups and recovery sentence about sample rules.

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `b0abff4`. | `git log`: last commit of chg_lightnovelreader_020. |
| Backups and recovery | Cloud backup stays on by decision; rule files and README document it. | `app/src/main/res/xml/backup_rules.xml`, `app/src/main/res/xml/data_extraction_rules.xml`, README section "Android backup and network access", Akasha `6b1bce8edff15c102fb69006`. |

## Update 2026-12-12, chg_lightnovelreader_021

Replaces the Header row and the saved-position line in Open checks.

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `8330b19`. | `git log`: last implementation commit of chg_lightnovelreader_021. |
| Open checks | A recreated reader opens on the saved chapter; a visible reader still shows its loaded chapter; unit-tested only. | `openspec/specs/exoplayer-playback/spec.md`, requirement "Handoff lifetime and reader-position boundary"; `openspec/specs/fragment-lifecycle-safety/spec.md`. |

## Update 2026-12-12, chg_lightnovelreader_022

No page claim changes. The status page describes code at `8330b19`; chg_lightnovelreader_022 changed one spec scenario in `openspec/specs/exoplayer-playback/spec.md` and no code.

## Update 2026-12-12, task 6b1bcfaddff15c102fb6900a (increment plan)

Replaces the "No increment" lines of the Logging, Observability, Security, Backups and recovery and Deployment sections; Alerting keeps "No increment" (gated until MVP by Alerting Rules Rule 1).

| Page location | Claim | Source |
| --- | --- | --- |
| Logging, Observability | Planned increment `6b1d6b9f5533424b9ee9037d`, after MVP, not started. | Akasha read 2026-12-12 09:43 CST (create result). |
| Backups and recovery | Planned increment `6b1d6ba15533424b9ee9037e`. | same read. |
| Security | Planned increment `6b1d6ba45533424b9ee9037f`. | same read. |
| Deployment | Planned increment `6b1d6ba75533424b9ee90380`. | same read. |
| Alerting | No increment, gated until MVP. | Alerting Rules Rule 1; Strategist ruling A, 2026-12-12. |

## Update 2026-12-12, chg_lightnovelreader_023

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `405cb7e`. | `git log`: last implementation commit of chg_lightnovelreader_023. |
| Open checks | Auto-play chains through the service; unit-tested only. | `openspec/specs/exoplayer-playback/spec.md`, requirement "Reader-owned revision-bound next-chapter handoff". |

## Update 2026-12-12, chg_lightnovelreader_024

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `2707380`. | `git log`: last implementation commit of chg_lightnovelreader_024. |
| Open checks | Replay copies exist in the library but cannot be opened until the reader slice; unit-tested only. | `openspec/specs/replay-copy-library/spec.md`. |

## Update 2026-12-12, chg_lightnovelreader_026

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `60691b8`. | `git log`: last implementation commit of chg_lightnovelreader_026. |
| Open checks | A replay copy can be opened and read; it saves only to its own row; unit-tested only. | `openspec/specs/replay-copy-library/spec.md`. |

## Update 2026-12-13, chg_lightnovelreader_027

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `5465055`. | `git log`: last implementation commit of chg_lightnovelreader_027. |
| Open checks | The JSON export and the Drive backup leave replay copies out; Android's device backup may carry them; unit-tested only (not SQLite itself). | `openspec/specs/replay-copy-library/spec.md`. |

## Update 2026-12-13, chg_lightnovelreader_028

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `daf9bc8`. | `git log`: last implementation commit of chg_lightnovelreader_028. |
| Open checks | A replay copy auto-advances and saves only to its own row; unit-tested only (the tests do not run the service or SQLite). | `openspec/specs/replay-copy-library/spec.md`. |

## Update 2026-12-13, chg_lightnovelreader_029

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `7b26706`. | `git log`: last implementation commit of chg_lightnovelreader_029 (build tooling only; no app change). |

## Update 2026-12-14, chg_lightnovelreader_030

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `2e59e6d`. | `git log`: last implementation commit of chg_lightnovelreader_030 (build tooling and a test fixture only; no app change). |

## Update 2026-12-16, chg_lightnovelreader_031

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `fcbeb60`. | `git log`: last implementation commit of chg_lightnovelreader_031. |
| Tests row | 375 of 375 passed on server2. | server2 run `f7af515e-530a-49be-8ec2-c9359a4153bd`: `SERVER2_RESULT_GATE` passed with executed 375, minimum 375. |

## Update 2026-12-16, chg_lightnovelreader_032

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `4fefae0`. | `git log`: last implementation commit of chg_lightnovelreader_032. |
| Tests row | 376 of 376 passed on server2. | server2 run `1a4f90bd-faa4-402c-8fa9-36ee02839fb6`: `SERVER2_RESULT_GATE` passed with executed 376, minimum 376. |

## Update 2026-12-16, chg_lightnovelreader_033

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `c54ba2e`. | `git log`: last implementation commit of chg_lightnovelreader_033 (build tooling and test evidence only; no app change). |
| Tests row | 376 of 376 passed on server2. | server2 run `eab59e28-2e0d-434b-aa45-a57efd9a970d`: `SERVER2_RESULT_GATE` passed with executed 376, minimum 376. |

## Update 2026-12-21, chg_lightnovelreader_034

| Page location | Claim | Source |
| --- | --- | --- |
| Header | Describes code at base `e192d7c`. | `git log`: last implementation commit of chg_lightnovelreader_034. |
| Bluetooth bullet | Metadata is unit-tested only, not seen on a car or headset. | server2 run `7a1ba745-b0f3-4d6a-b213-97948b786d18`: `SERVER2_RESULT_GATE` passed with executed 380, minimum 380; no device check was made. |
