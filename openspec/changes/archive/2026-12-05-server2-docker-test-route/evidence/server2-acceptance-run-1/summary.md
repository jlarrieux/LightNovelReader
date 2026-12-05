# Server2 acceptance run 1

- Run: `5a86e4e0-bf08-49e1-9382-c70ae72f764b`, on server2.
- Candidate: `f42668eff1cd566129c7dc1b7c2b7b0905131b1e`.
- Runner: `homelab-scripts-shared` revision `058c452cb4608af2041c5cb7b43b8946cd3f54a7`; runner scripts were unchanged.
- Outcome: `build_failed` with `build_nonzero` after 208,675 ms. No test container started and no tests ran.
- Build reached strict dependency verification with route metadata SHA-256 `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`; guarded prefetch resolved 163 runtime artifacts.
- Sole failed check: the post-prefetch SDK-root assertion saw the four expected directories plus regular file `.knownPackages`. The SDK Manager bookkeeping file was retained. This run motivates the bounded exception described in the design note.
- Docker-root free space was 27,524,403,200 bytes before and 25,585,016,832 bytes minimum; the 10,737,418,240-byte floor was not crossed. Container `/tmp` measurements do not apply because no test container was created.
- Cleanup completed. The candidate image tag and test container were removed; one untagged image `sha256:67278708df5e2ed747483bfd5ef8346f99c394779c92d738fb70d4ac22bc12c0` was retained.
- Result record SHA-256: `3bae384be4125ec732d58ef5a4084c9cc0c685be6f698336424b28a5194b0961`.
- Captured build output SHA-256: `d9bfb5b438283830b2c74cde9de8c68dd8c16907d80fb67d02ad7167b3cea43d`.
