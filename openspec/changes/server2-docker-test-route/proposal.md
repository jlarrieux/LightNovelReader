# Run the Android unit-test suite through the temporary server2 Docker route

## Why

The repository needs a trustworthy run of the complete `:app:testDebugUnitTest` suite. The suite has not been run in full for changes at or after commit `46e10fc`, and the laptop must not run that full suite or build this image. Jean has authorized this repository to use the existing shared server2 Docker runner as a temporary route. The server2 run must be demonstrably non-empty, isolated from the live backend and database, and accompanied by measured disk and `/tmp` use.

## What Changes

- Add a repository-owned Docker image, runner declaration, and test entry script that invoke the existing `scripts/server2_docker_runner.py` interface without changing the shared runner.
- Make the image reproducible: pin its base image by digest; verify the Android command-line tools archive with SHA-256; install exact stable Android SDK package versions; configure the Gradle wrapper distribution checksum; and check Maven artifacts with Gradle dependency verification metadata. Document any inputs that remain unpinned and why.
- Prepare dependencies during image build without executing tests. The runner's test container has no network and a read-only root, so the entry script must copy the checkout and writable Gradle state to `/tmp`, execute the complete unit-test task there, and record measured disk and `/tmp` use. Feasibility under the runner's `noexec` `/tmp` mount and 1 GiB capacity must be proven on server2 before Design approval; do not infer it from laptop behavior.
- Fail closed if Gradle results are missing or the number of executed, non-skipped tests is below a committed floor. Choose the initial floor from reviewed suite evidence, explain how it is raised as the suite grows, and prove rejection with a negative control. The root `server2-test-exclusions.json` must list every exclusion and its reason; the expected list is empty, and exclusions cannot be used to obtain a passing run.
- Keep the test process unable to reach `http://10.0.100.1:8880` or any database. Test execution happens only in the network-disabled test container; Docker build may use the network for pinned inputs but must not execute tests.
- Document the route, its limits, dependency-verification effects on normal laptop and Android Studio builds, how to refresh verification metadata, the required Android SDK license IDs, and the retirement condition in `README.md` and the relevant OpenSpec spec.
- Complete one real server2 run of the whole unit-test suite against the committed candidate, with outcome `passed`, the enforced minimum executed-test count, no exclusions, and recorded disk and `/tmp` measurements. If a test exposes an application defect, preserve the evidence and escalate instead of changing application behavior or weakening the suite.

## Scope

This change is limited to test infrastructure, Gradle verification/checksum metadata, documentation, and specs in this repository. It does not change app behavior, upgrade dependencies or toolchains, run instrumented tests or an emulator, modify `homelab-scripts-shared` or its runner, or access server2 from the implementer. Laptop verification is limited to focused `--tests` selections, `assembleDebug`, dependency resolution without test execution, and OpenSpec commands. No full-suite task, `check`, `build`, `docker build`, or `docker run` may run on the laptop.

## Temporary Route Exit Condition

This route exists only until Janus task `6b1320f35729529b263b0ba7` has Janus run the suite and the temporary Docker route is removed. This change documents that condition and leaves the route's eventual removal to that follow-up work; it does not wait for the future Janus event to complete its own deliverables.

## Design Gate

The runner provides a read-only root and a 1 GiB `noexec` `/tmp`, while Gradle, Android build tools, and unit-test outputs need writable state and may need native execution or loading. The Design must supply exact feasibility-probe files under this change's `evidence/` directory and ask the Overlord to run them on server2 before Design approval. If the measured route cannot fit or operate without changing the shared runner, stop and report the measurements; do not weaken isolation or resource limits.

## Capabilities

### New Capabilities

- `server2-test-route`: a reproducible, network-isolated route for the complete Android local unit-test suite through the existing shared server2 Docker runner, with a non-empty execution floor and recorded resource measurements.

### Modified Capabilities

- None.

## Impact

The change adds a repository-owned Dockerfile, `.server2-docker-runner.json`, test entry script, Gradle wrapper checksum and dependency-verification metadata, root test-exclusion inventory, README guidance, and a new OpenSpec capability. It does not add a service, deployment, backend, database, or Android runtime component.
