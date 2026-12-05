# Server2 acceptance run 3

The Overlord's clean-checkout release run passed on server2 against final runtime
commit `3726b3e7b109e2e7ff01eb4c5bb24b1113733d83` (run ID
`d4a0eeaf-ef3a-44a8-b944-ad4d0ca2f0c4`). The shared runner revision was
`9d15de4`; this run supersedes acceptance run 2. It ran from 2026-12-05T02:22Z
to 2026-12-05T02:26Z.

- Image build: exit 0 in 209,625 ms.
- Test container: exit 0 in 42,486 ms; no OOM. Network mode was `none`, the
  image root was read-only, and `/tmp` was a 1 GiB `noexec` mount.
- Test inventory: 235 declared and reported, all 235 executed non-skipped; the
  committed exclusion inventory was empty. Strict verification used manifest
  SHA-256 `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`.
- Container `/tmp`: capacity 1,073,741,824 bytes; initial use 0; peak use
  836,272,128 bytes with 237,469,696 bytes remaining; final use 836,206,592
  bytes with 237,535,232 bytes remaining.
- Server2 filesystem snapshots recorded 28,081,807,360 bytes free before and
  28,162,199,552 bytes after. The runner's 10-second Docker-root sampler,
  recorded in `result.json`, reported 28,081,356,800 bytes before and a
  25,052,487,680-byte minimum. The separate retained `disk-samples.txt` series
  has a lowest sampled Docker-root value of 25,562,009,600 bytes at
  2026-12-05T02:25:31Z; it is an independent series and does not reproduce the
  runner's 10-second minimum. Both minima were above the 21,474,836,480-byte
  admission threshold and 10,737,418,240-byte abort floor.
- Cleanup completed; the container list and image ID set matched before and
  after.

`test-output.txt` is the captured test output with its one bare carriage return
normalized to LF; no other bytes were changed. Its source, `out/test.log`, has
SHA-256 `65f41e2004ff141cfed247cdcae686e648e82effb1678dc91f66e75971d57481`.
The copied result and disk samples are byte-for-byte copies of the Overlord run
records.

Evidence SHA-256 values:

- `result.json`: `132a58486dc2d269c420b0493184d598ac5050a1a8697e73ed769c7803b6c9c2`
- `disk-samples.txt`: `d7bb52b3a9c6b97294045d748a8bf6151deb692e6c62466c2c3330824fc4267d`
- `test-output.txt` (normalized): `de8451dd4ae77f8b58583a690ad0dcef789f48a6c2ef8e8add3bfa3cbe6570a2`
