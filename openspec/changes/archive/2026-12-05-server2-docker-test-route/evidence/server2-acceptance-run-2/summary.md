# Server2 acceptance run 2

The Overlord's clean-checkout run passed on server2 using candidate commit `b666a6d554b47546fc4e3a459a18dccc18e55aa0` (run ID `8495aeb6-bc51-49a4-9a5a-56407f2f724a`). The unchanged shared runner revision was `35ef61b`; the run covered the full `:app:testDebugUnitTest` task, including the tests added at `46e10fc`.

- Image build: exit 0 in 221,649 ms.
- Test container: exit 0 in 42,466 ms; no OOM. Network mode was `none`, the image root was read-only, and the 1 GiB `/tmp` mount was `noexec`.
- Test inventory: 235 declared and reported, all 235 executed non-skipped; the committed exclusion inventory was empty. Strict verification used manifest SHA-256 `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`.
- Container `/tmp`: capacity 1,073,741,824 bytes; initial use 0; peak and final use 836,190,208 bytes; peak and final headroom 237,551,616 bytes.
- Server2 filesystem snapshots reported free-space counters of 27,304,202,240 bytes before (2026-12-05T01:42:25Z) and 27,297,087,488 bytes after (2026-12-05T01:47:11Z). The runner's 10-second Docker-root sampler recorded 27,271,450,624 bytes before and a 24,155,172,864-byte minimum. The Overlord's independent 20-second sampler recorded a 23,542,312,960-byte minimum. The 10 GiB floor was not crossed; the 20 GiB admission threshold was 21,474,836,480 bytes.
- Cleanup completed; the container list and image ID set matched before and after.

`test-output.txt` is the captured test output with its single bare carriage return normalized to LF; no other bytes were changed. The original output SHA-256 was `05f9f7b7a288416866715d82997db6f41a357636c729e19a991a63dbb37acd7c`. The copied result and disk samples are byte-for-byte copies of the Overlord run records.

Evidence SHA-256 values:

- `result.json`: `ecf893098e7dcddf64da69178afcb69b7f43751472d52dedb5d55b31e563b395`
- `disk-samples.txt`: `9b64873174d64a7f4ec5575ba7066d4d8dc5ea5425f5da8003562896db131cae`
- `test-output.txt` (normalized): `e82d7aeb7b0e6396e7f5ff683cc8213c2529dec9350fbccf837b445c9658ce21`
