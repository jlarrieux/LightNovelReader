## Deliverables

- `Dockerfile` pin the Python and JDK image manifests by digest and build the test image without executing tests.
- `.dockerignore` exclude local-only files and generated state from the Docker build context.
- `.server2-docker-runner.json` declare the supported runner fields and the server2 test entry command.
- `scripts/server2_image_bootstrap.py` verify downloaded inputs, install the exact SDK packages and license, and prefetch dependencies without tests.
- `scripts/server2-prefetch.init.gradle` resolve only the unit-test prerequisite graph and runtime artifacts, rejecting any test task.
- `scripts/server2_test_entry.py` run the full offline unit-test task and record /tmp use inside the runner container.
- `scripts/server2_result_gate.py` reject missing, malformed, skipped-only, or below-floor Gradle result data.
- `tests/test_server2_result_gate.py` exercise the result gate's missing-results, skipped-only, and executed-test cases.
- `scripts/server2-verification-metadata.xml` remove the superseded monolithic metadata file.
- `scripts/server2-verification-metadata/part-01.xml` store the first reviewed metadata part.
- `scripts/server2-verification-metadata/part-02.xml` store the second reviewed metadata part.
- `scripts/server2_verification_metadata.py` assemble the metadata for the route and split refresh output at line boundaries.
- `tests/test_server2_verification_metadata.py` cover exact reassembly and fail-closed part admission.
- `tests/test_server2_image_bootstrap.py` load the shared helper when testing image-bootstrap admission.
- `gradle/wrapper/gradle-wrapper.properties` pin the existing Gradle distribution with its SHA-256 checksum.
- `server2-test-exclusions.json` declare the empty test-exclusion inventory for acceptance.
- `openspec/changes/server2-docker-test-route/design.md` document why the metadata is split and the unchanged route contract.
- `openspec/changes/server2-docker-test-route/specs/server2-test-route/spec.md` specify the part-set assembly contract.
- `openspec/changes/server2-docker-test-route/tasks.md` record the approved Implementation amendment and completed work.
- `README.md` (checklist: readme) describe the server2 test route, its limits, verification behavior, and exit condition.

## Tasks

### 1. Build a pinned image and prepare offline dependencies

- [x] Add the repository Dockerfile and image bootstrap using the digest-pinned Python and JDK images, the command-line tools archive SHA-256, exact SDK package paths, the wrapper distribution checksum, and strict Gradle dependency verification. Accept only `android-sdk-license` token `24333f8a63b6825ea9c5514f83c2829b004d1fee`; fail if the pinned packages require another license. State which inputs remain unpinned and why.
- [x] Add the Gradle prefetch init script and runner declaration. Prefetch the `:app:testDebugUnitTest` prerequisite graph and runtime dependencies without executing a test task; reject a graph containing any Gradle `Test` task. Keep verification metadata outside Gradle's default path, assemble it from the reviewed part set, byte-check it at the default path only inside the image, and require `--dependency-verification=strict` for prefetch and test execution.
- [x] Store the unchanged metadata bytes as one to three contiguous line-boundary text parts no larger than 180,000 bytes, and use one shared helper from image bootstrap, test entry, and the disposable-checkout refresh procedure. Reject gaps, extra entries, symlinks, empty parts, and missing directories; cover those cases plus byte-identical round-trip assembly in focused laptop tests.
- [x] Keep the image free of Docker `VOLUME` declarations and local credentials. Do not require or copy `local.properties`; keep the image-build download/prefetch path distinct from test execution.

### 2. Run the suite in the constrained test container

- [x] Add the entry script and result gate. Copy the committed project and writable Gradle state to `/tmp`, use image-root executables and native libraries where required by the runner's `noexec` mount, and run only the complete `:app:testDebugUnitTest` task offline with the strict verification manifest.
- [x] Fail unless parseable Gradle XML reports at least 235 non-skipped executed test cases, and ensure additions to the reviewed test inventory require raising that floor in the same change. Fail on a non-empty `server2-test-exclusions.json`; do not skip or weaken tests to reach the floor.
- [x] Add a deterministic result-gate negative control proving that missing results and skipped-only results fail while a valid executed-test result at its floor passes.
- [x] Record `/tmp` capacity, initial use, peak use, final use, and remaining space from inside the test container. Keep the runner's network-disabled container, read-only root, 1 GiB `noexec` `/tmp`, and other fixed controls intact; no test may reach `http://10.0.100.1:8880` or any database. Docker build must not execute tests.

### 3. Document the route and its ordinary-build effects

- [x] Add `README.md` guidance for the route, its resource and network limits, all checked pins and the explicitly unpinned SDK repository metadata/package payloads, accepted license ID, and the Janus retirement condition `6b1320f35729529b263b0ba7`.
- [x] Explain that route verification metadata is outside Gradle's default lookup path, so ordinary laptop builds and Android Studio sync do not load it; document the disposable-checkout refresh procedure and review of generated artifact identities and SHA-256 values. State that headless checks cannot prove Android Studio sync.
- [x] Document how the 235-test floor is chosen from the reviewed suite and raised when tests are added, and explain that the route is temporary until Janus runs the suite and removes it.

### 4. Verify the implementation within laptop limits

- [x] Run the result-gate negative control and permitted focused checks. Verify ordinary Gradle dependency resolution with empty Gradle user homes and no default-path `gradle/verification-metadata.xml`; include `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleDebugAndroidTest`, and the guarded prefetch task without executing tests.
- [x] Do not run the full unit-test suite, `test`, `check`, or `build` on the laptop without a test selection. Do not build or run the Docker image on the laptop, access server2, boot an emulator, or change app behavior, dependencies, toolchains, the shared runner, or unrelated untracked paths.
- [x] Commit only this change's reviewed deliverable paths on `main`, after reviewing the exact staged path list. Leave pre-existing unrelated untracked paths untouched.
- [x] Run the focused verification-metadata and bootstrap checks, `openspec validate server2-docker-test-route --strict`, and the read-only archive collision guard.

## Release (Overlord-only)

- [x] Overlord-run: from a clean checkout of the committed candidate, perform one real server2 run through the existing `scripts/server2_docker_runner.py`; require outcome `passed`, the whole `:app:testDebugUnitTest` suite including tests at or after `46e10fc`, at least 235 executed non-skipped tests, and an empty exclusion list. Record the run result and fresh server2 filesystem, Docker-root, and container `/tmp` measurements. If a test fails for an application defect or the route exceeds the runner's limits, preserve the evidence and stop for authority direction; do not change application behavior, omit tests, or alter runner controls. Passed in Overlord run `d4a0eeaf-ef3a-44a8-b944-ad4d0ca2f0c4` at candidate `3726b3e7b109e2e7ff01eb4c5bb24b1113733d83`; all 235 tests executed, exclusions were empty, and measured `/tmp` headroom was 237,469,696 bytes. This is the acceptance run for the final runtime tree and supersedes run 2. See `evidence/server2-acceptance-run-3/summary.md`.

## Corrections to approved artifacts

### Proposal: full-suite status

- **Sealed artifact:** `Proposal` — `proposal.md`, `## Why`.
- **Incorrect statement:** “The suite has not been run in full for changes at or after commit `46e10fc`.” This described the state before Implementation acceptance and is now stale.
- **Corrected statement:** Overlord acceptance run 3 passed the complete `:app:testDebugUnitTest` task on candidate `3726b3e7b109e2e7ff01eb4c5bb24b1113733d83`; all 235 tests executed non-skipped and exclusions were empty.
- **Evidence:** `evidence/server2-acceptance-run-3/result.json` and `evidence/server2-acceptance-run-3/summary.md`; run `d4a0eeaf-ef3a-44a8-b944-ad4d0ca2f0c4`.

### Design: SDK-root `.knownPackages` exception

- **Sealed artifact:** `Design` — `design.md`, `## Build and test flow`, item 1.
- **Incorrect statement:** “Post-prefetch validation uses `lstat` on every SDK-root entry and requires exactly four real directories: `build-tools`, `cmdline-tools`, `licenses`, and `platforms`. Files, symlinks, special entries, unknown directories, and a lingering `.temp` entry fail.”
- **Corrected statement:** The four named directories are required; one `.knownPackages` entry is allowed only as a regular, non-symlink file no larger than 65,536 bytes. Other unexpected entries remain invalid.
- **Evidence:** Overlord run 1 `5a86e4e0-bf08-49e1-9382-c70ae72f764b` observed the regular `.knownPackages` file; see `evidence/server2-acceptance-run-1/result.json` and `summary.md`. The current rule is in `design.md` and enforced by `scripts/server2_image_bootstrap.py` and its focused tests.

### Design: verification metadata parts

- **Sealed artifact:** `Design` — `design.md`, `## Dependency verification scope and updates`.
- **Incorrect statement:** “Keep the reviewed SHA-256 metadata at `scripts/server2-verification-metadata.xml`” and refresh/copy that single file.
- **Corrected statement:** Store the unchanged metadata as contiguous, line-boundary parts under `scripts/server2-verification-metadata/`; the shared helper validates and reassembles the exact bytes for image bootstrap and test entry.
- **Evidence:** The Overlord's `path_too_large` ruling; `scripts/server2-verification-metadata/part-01.xml`, `part-02.xml`, `scripts/server2_verification_metadata.py`, and `tests/test_server2_verification_metadata.py`. Run 3 used assembled metadata SHA-256 `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`, recorded in `evidence/server2-acceptance-run-3/result.json`.

### Spec: verification metadata parts

- **Sealed artifact:** `Spec` — `specs/server2-test-route/spec.md`, `Requirement: Dependency verification is scoped to the temporary route`.
- **Incorrect statement:** “The Gradle verification metadata for this route SHALL be stored at `scripts/server2-verification-metadata.xml`” and copied as a single file.
- **Corrected statement:** The metadata is stored in one to three contiguous, non-empty, bounded regular-file parts under `scripts/server2-verification-metadata/` and assembled byte-for-byte by the shared helper before strict verification.
- **Evidence:** The Overlord's `path_too_large` ruling and the Implementation's metadata helper, exact reassembly tests, and run 3 assembled-metadata digest in `evidence/server2-acceptance-run-3/result.json`.

### Design: full-suite feasibility and final-route gates

- **Sealed artifact:** `Design` — `design.md`, `## Build and test flow`, item 3; `## Isolation and measurements`; and the final paragraph of `## Design-time feasibility results`.
- **Incorrect statement:** The focused run left full-suite performance as an acceptance concern; the full suite could exceed remaining `/tmp` capacity; and the Design-time conclusion said there was no proof the complete suite fit or that final-route integrity gates were implemented.
- **Corrected statement:** Acceptance run 3 passed the full suite on the final runtime candidate with all 235 tests executed, no exclusions, and the final route controls enabled. The runner measured `/tmp` peak use of 836,272,128 bytes with 237,469,696 bytes remaining. This proves the accepted candidate completed within the measured limits; it does not promise the same capacity for future suite growth.
- **Evidence:** `evidence/server2-acceptance-run-3/result.json`, `summary.md`, `disk-samples.txt`, and `test-output.txt`; run `d4a0eeaf-ef3a-44a8-b944-ad4d0ca2f0c4` on candidate `3726b3e7b109e2e7ff01eb4c5bb24b1113733d83`.
