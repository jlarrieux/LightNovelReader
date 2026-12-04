# LightNovelReader — History Log

Append-only, newest first. Current state is in `status.md`.

## Index

- 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

## 2026-12-04 chg_lightnovelreader_003: unit-test class-initialization repair

Commit `46e10fc`. Akasha `6b12d6c6917c474d85ebc929`. The two `SessionCommand` objects in `TtsPlaybackService` moved from static to per-service fields, so the class loads in JVM unit tests. SpeedFormatterTest, TtsPlaybackServiceClampTest and ChapterSkipPolicyTest passed 23/23; the full suite was not run. Skip controls were rechecked on an API 35 emulator against a loopback stub. Evidence: Talit conversation of the change; `~/.talaria/overlord-runs/lnr-unitfix-sessioncommand-20261204/verify-1/`.
