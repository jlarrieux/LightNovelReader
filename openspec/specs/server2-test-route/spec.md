# server2-test-route Specification

## Purpose
Run the committed local unit-test suite on server2 through the shared Docker runner, as a temporary route until Janus runs it. Retirement is tracked as Janus task `6b1357eec6eaa4e3d43c2039`, which supersedes the id `6b1320f35729529b263b0ba7` named in the retirement scenario below.
## Requirements
### Requirement: Temporary server2 route runs the complete local unit-test suite
The repository SHALL provide a temporary route that invokes the existing shared server2 Docker runner to run the complete `:app:testDebugUnitTest` task from a clean committed checkout. The route declaration SHALL use only the runner's supported declaration fields and SHALL NOT change the shared runner, run instrumented tests, or use an emulator. Acceptance requires one real server2 run of the committed candidate to finish with outcome `passed`.

#### Scenario: Complete suite is run for acceptance
- **WHEN** the Overlord submits the committed candidate through the shared server2 Docker runner
- **THEN** the route invokes `:app:testDebugUnitTest` without a test selection and the runner reports `passed`
- **AND** the run covers the complete local unit-test suite, including tests added at or after commit `46e10fc`

### Requirement: Downloaded build inputs are pinned and checked
The route SHALL pin each base image by its manifest SHA-256 digest, verify the Android command-line tools archive and Gradle distribution against committed SHA-256 values before extraction, install Android SDK packages by exact package version, and run Gradle dependency verification in strict mode against committed SHA-256 verification metadata for Maven artifacts. The initial base-image and archive pins are:

| Input | Required pin |
| --- | --- |
| Python base image | `docker.io/library/python:3.12-slim-bookworm@sha256:1475c4f5b6bcb7d35e57661d6f5d7429ec4041275633c15f2b49350ac898276d` |
| JDK base image | `docker.io/library/eclipse-temurin:17-jdk-jammy@sha256:67c4f7e95133c2013ad8cd5de9c833afa970c70fa158fac500c8130054d75553` |
| Android command-line tools | `commandlinetools-linux-15859902_latest.zip`, SHA-256 `4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583` |
| Gradle distribution | `gradle-9.3.1-bin.zip`, SHA-256 `b266d5ff6b90eada6dc3b20cb090e3731302e553a27c5d3e4df1f0d76beaff06` |

The installed Android SDK package paths SHALL be exactly `cmdline-tools;22.0`, `platforms;android-36`, and `build-tools;36.0.0`; command-line tools version SHALL also be checked from its extracted metadata. Maven and plugin artifacts SHALL be checked using Gradle's strict dependency verification metadata. The Android SDK repository's metadata and package payloads are not individually digest-pinned; their package versions are exact and downloads use Google's SDK repository over TLS. The route documentation SHALL state this limitation plainly. No other input may be treated as pinned without an explicit checked pin.

#### Scenario: A downloaded input does not match its pin
- **WHEN** a base image, tools archive, Gradle distribution, SDK package version, or Maven artifact differs from the route's committed verification contract
- **THEN** image preparation or the test run fails before accepting the suite result

### Requirement: Android SDK license acceptance is limited to the pinned packages
Image preparation SHALL accept only the Android SDK license required by the pinned packages: `android-sdk-license` with token `24333f8a63b6825ea9c5514f83c2829b004d1fee`. It SHALL NOT accept all licenses through a blanket interactive acceptance command or add another license token unless a pinned package requires it and the change is reviewed.

#### Scenario: SDK installation requires an additional license
- **WHEN** installing the pinned SDK package set requires a license outside the exact accepted license file and token
- **THEN** image preparation fails and does not add the additional license automatically

### Requirement: Build-time dependency preparation does not run tests
The Docker image build MAY use network access to download and prefetch pinned inputs, but SHALL NOT execute any test task or test runner. Test execution SHALL occur only after the shared runner starts the image in its network-disabled test container. The test container SHALL retain the shared runner's read-only root, network-disabled mode, and 1 GiB `noexec` `/tmp`; the route SHALL not weaken or replace these runner controls.

#### Scenario: Image build prepares offline dependencies
- **WHEN** the shared runner builds the route image
- **THEN** the build resolves the inputs needed by `:app:testDebugUnitTest` without executing a test
- **AND** a build-time task-graph guard rejects any test task

#### Scenario: Test execution cannot reach live services
- **WHEN** the complete unit-test suite runs in the runner's test container
- **THEN** the container has no network and tests cannot reach `http://10.0.100.1:8880` or any database

### Requirement: Test execution is non-empty and result-backed
The entry script SHALL fail if Gradle results are absent or malformed, if no executed tests are reported, or if the count of non-skipped test cases is below the committed minimum floor. The committed floor SHALL equal the declared app unit-test annotation count. Adding tests SHALL raise the floor in the same change, and a lower floor MAY be used only in a change that retires behavior and lists every removed test with its replacement or retired behavior; it SHALL NOT be lowered to obtain a passing run. A deterministic negative control SHALL prove that missing results and skipped-only results fail the gate. The root `server2-test-exclusions.json` SHALL be present with an empty `exclusions` list for this acceptance; any exclusion causes acceptance to fail.

#### Scenario: Results are missing or below the floor
- **WHEN** Gradle exits successfully but result files are missing, malformed, or show fewer than the committed minimum floor non-skipped test cases
- **THEN** the entry script returns failure and the runner cannot report a passing acceptance

#### Scenario: Negative control exercises the result gate
- **WHEN** the result checker receives no result files or only skipped cases
- **THEN** it rejects both inputs; a valid executed test fixture at its declared floor passes

### Requirement: Dependency verification is scoped to the temporary route
The Gradle verification metadata for this route SHALL be stored as ordered text parts under `scripts/server2-verification-metadata/`, outside Gradle's default lookup path. Part names SHALL be exactly `part-NN.xml`, numbered contiguously from `part-01.xml`, with one to three parts total; each part SHALL be a non-empty regular file no larger than 180,000 bytes, and the directory SHALL contain no other entries. A shared helper SHALL fail closed on malformed parts and assemble their concatenated bytes for image bootstrap and test-entry verification. The assembled metadata SHALL be staged byte-for-byte at Gradle's default path inside the image and enabled with `--dependency-verification=strict` during both image prefetch and offline test execution. The repository SHALL NOT contain `gradle/verification-metadata.xml` at the default lookup path. Therefore ordinary laptop and Android Studio builds SHALL not load this route-only manifest. Documentation SHALL explain this effect and give the reviewed refresh procedure, which generates metadata in a disposable checkout, reviews component identities and SHA-256 values, splits only at line boundaries, and proves byte-identical reassembly before updating the route parts.

#### Scenario: Ordinary build does not load route metadata
- **WHEN** an ordinary laptop build or Android Studio sync runs without a route image
- **THEN** Gradle does not find the route-only manifest at its default lookup path and continues using its ordinary dependency resolution behavior

#### Scenario: Route dependency metadata is refreshed
- **WHEN** a dependency used by the route changes
- **THEN** maintainers generate metadata in a disposable checkout, review every component and checksum, update the route-scoped manifest, and retain strict verification for prefetch and test execution

#### Scenario: Route metadata parts are malformed
- **WHEN** a part is missing, empty, oversized, a symlink, or the parts directory contains an extra entry
- **THEN** the shared helper refuses assembly and the route does not proceed with partial metadata

### Requirement: Resource use and temporary lifecycle are documented
The entry script SHALL record measured `/tmp` capacity, initial use, peak use, final use, and remaining space for the test run. Acceptance evidence SHALL also record server2 filesystem and Docker-root free-space measurements before, during, and after the image/run lifecycle, sufficient to show the shared runner's 20 GiB admission threshold and 10 GiB abort floor were respected. `README.md` SHALL describe the route, its limits, the dependency-verification scope, the measurements, and its retirement condition.

#### Scenario: A successful run records resource measurements
- **WHEN** the server2 acceptance run finishes
- **THEN** the result evidence includes the complete-suite outcome, executed-test count, `/tmp` measurements, and server2 filesystem and Docker-root measurements

#### Scenario: The temporary route is retired
- **WHEN** Janus task `6b1320f35729529b263b0ba7` has Janus run this suite and the temporary Docker route is removed
- **THEN** this route is no longer used, and the follow-up removes its Dockerfile, runner declaration, entrypoint and prefetch support, route-scoped verification metadata, exclusions inventory, documentation, and capability spec

