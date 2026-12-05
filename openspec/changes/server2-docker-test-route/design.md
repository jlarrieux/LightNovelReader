# Design: temporary server2 Docker route for Android unit tests

## Context and boundary

The route runs the committed `:app:testDebugUnitTest` suite through the existing shared server2 Docker runner. It does not modify that runner or the app's behavior. The runner builds with network access, then runs the declared test command in a network-disabled container with a read-only image root, a 1 GiB `noexec` `/tmp`, four CPUs, 8 GiB memory, 512 pids, and a 30-minute test deadline. The runner's host admission requires 20 GiB free and aborts below 10 GiB. Its output retains only the last 1 MiB of the test log.

This design keeps all mutable project and Gradle state in the test container's `/tmp`. Executables and native libraries that must run or load stay in the immutable image root. The server2 probe under `evidence/server2-feasibility/` was a focused feasibility check; the later full-suite acceptance run is recorded under `evidence/server2-acceptance-run-3/`.

## Image and downloaded inputs

The image uses two Linux/amd64 image manifests pinned by digest:

| Input | Pin and check |
| --- | --- |
| Python runtime | `docker.io/library/python:3.12-slim-bookworm@sha256:1475c4f5b6bcb7d35e57661d6f5d7429ec4041275633c15f2b49350ac898276d` |
| JDK source stage | `docker.io/library/eclipse-temurin:17-jdk-jammy@sha256:67c4f7e95133c2013ad8cd5de9c833afa970c70fa158fac500c8130054d75553` |
| Android command-line tools | `commandlinetools-linux-15859902_latest.zip`, SHA-256 `4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583`; verify before extraction and require `Pkg.Path=cmdline-tools;22.0` plus `Pkg.Revision=22.0` from its `source.properties` |
| Gradle | `gradle-9.3.1-bin.zip`; SHA-256 `b266d5ff6b90eada6dc3b20cb090e3731302e553a27c5d3e4df1f0d76beaff06`; store in `distributionSha256Sum` and verify before extraction |
| Android SDK packages | Install only `cmdline-tools;22.0`, `platforms;android-36`, and `build-tools;36.0.0`, by exact SDK package path, using stable channel `0` |
| AGP SDK auto-download | Pass `-Pandroid.builder.sdkDownload=false` to the prefetch and test Gradle invocations; missing SDK packages fail instead of being fetched implicitly |
| Gradle native integrations | Set `JAVA_TOOL_OPTIONS=-Dorg.gradle.native=false` for prefetch and test; Gradle uses its NIO fallback instead of extracting/loading `libnative-platform.so` from a read-only image root or `noexec` `/tmp` |
| Maven artifacts and plugin artifacts | Commit Gradle SHA-256 dependency verification metadata; keep Gradle in strict verification mode during image dependency prefetch and the offline test run |

The image copies the JDK from the digest-pinned Temurin stage into the digest-pinned Python stage. It installs no operating-system packages with `apt`; the OS and Python/JDK files therefore remain bound by those two image digests. The Gradle distribution checksum is read from the candidate wrapper properties by the image bootstrap code. The test entrypoint invokes the extracted Gradle shell launcher through `/bin/sh`, so the Gradle files stay on the executable image filesystem and do not need to be copied to `noexec` `/tmp`.

SDK package paths pin package versions, but the Android repository metadata and package payloads are not committed by digest. Their origin is Google's SDK repository over TLS. The command-line tools archive and Gradle distribution have separate SHA-256 checks. Maven artifacts have committed Gradle checksums. Docker Hub tags are only human-readable selectors; the manifest digests are the actual base-image pins. The two manifest digests above were read from the registry on 2026-12-04 and must be checked against server2's architecture before use.

The image writes only the `android-sdk-license` acceptance token `24333f8a63b6825ea9c5514f83c2829b004d1fee` before installing packages. This token is copied from the existing accepted file `/home/jeannius/Android/Sdk/licenses/android-sdk-license`, whose sole nonblank line is that value; it is not derived from the tools archive. The bootstrap never runs the blanket `sdkmanager --licenses` flow. It installs the exact packages with stdin closed, then requires the license directory to contain exactly one regular file named `android-sdk-license` with exactly that one nonblank hash. An additional required license therefore causes installation or the exact-set check to fail. No preview SDK package, emulator, NDK, or extra license is installed. Google's [sdkmanager documentation](https://developer.android.com/tools/sdkmanager) describes its prompt-based license flow, and the command-line tools checksum is published on [Android's download page](https://developer.android.com/studio#command-tools).

## Build and test flow

1. The Dockerfile installs the pinned command-line tools archive and the two SDK Manager package paths. It downloads the Gradle distribution, verifies the checksum from the wrapper properties, extracts it below `/opt`, and sets the Gradle shell launcher's executable bit to 0755. Both the prefetch and test commands pass `-Pandroid.builder.sdkDownload=false`, the project property Android documents for disabling Gradle's automatic SDK package downloads. A missing package fails the Gradle operation. After SDK Manager and again after Gradle prefetch, bootstrap removes only the named `/opt/android-sdk/.temp` download scratch directory when it exists; an unexpected file or symlink at that path fails. Post-prefetch validation uses `lstat` on every SDK-root entry and requires the four real directories `build-tools`, `cmdline-tools`, `licenses`, and `platforms`. It also permits `.knownPackages` only as a regular, non-symlink file no larger than 64 KiB, preserving it when present. Any other file, symlink, special entry, unknown directory, or lingering `.temp` entry fails. It checks SDK Manager package manifests for exactly `platforms;android-36` and `build-tools;36.0.0`; command-line tools 22.0 are checked separately through the archive's `source.properties` and installed versioned directory because that archive has no `package.xml`. The focused probe repeats the package and license checks after its Gradle test. Probe 2 confirmed that disabling auto-download left Platform-Tools absent; AGP logged a warning and continued. No Platform-Tools download or URL/hash pin is needed because SDK auto-download is disabled and the test task does not use `adb`.
2. During image build, the prefetch init script executes the dependency graph of `:app:testDebugUnitTest` without depending on the test task itself. The graph runs the real compile, resource, and other task prerequisites online, causing their task-selected configurations and lazy tool artifacts to resolve as they do for the test. A task-graph guard fails if any Gradle `Test` task enters that graph. After those prerequisites, the script explicitly resolves only `:app:debugUnitTestRuntimeClasspath`, which supplies the unit-test runtime and its compile dependencies. It does not iterate every resolvable configuration: Android's unrelated `debugAndroidTestCompileClasspath` has ambiguous variants and is not part of this task's contract. The prerequisite graph covers main/test compile classpaths, Kotlin and Compose compiler artifacts, AGP tools, and the resource-processing path; the explicit runtime resolution covers test-only runtime artifacts. The route-scoped metadata-generation command below runs this bounded prefetch path without executing tests. The resource task resolves AGP 9.1.0's own Linux AAPT2 Maven artifact. Bootstrap copies that exact artifact's `aapt2` executable to `/opt/gradle-tools/aapt2`; the test invocation supplies `-Pandroid.aapt2FromMavenOverride=/opt/gradle-tools/aapt2`. AGP exposes this local-executable override in its [plugin option source](https://android.googlesource.com/platform/tools/base/+/studio-master-dev/build-system/gradle-core/src/main/java/com/android/build/gradle/options/StringOption.kt), and using the AAPT2 artifact selected by AGP itself avoids substituting an SDK Build Tools binary with an uncertain compatibility relationship. The production init script is `scripts/server2-prefetch.init.gradle`; the pre-Design probe carries the same logic at `evidence/server2-feasibility/prefetch.init.gradle`.
3. Gradle 9.3.1's optional native integrations are disabled with `JAVA_TOOL_OPTIONS=-Dorg.gradle.native=false` in both image prefetch and test execution. The [Gradle 9.3.1 NativeServices source](https://raw.githubusercontent.com/gradle/gradle/v9.3.1/platforms/core-runtime/native/src/main/java/org/gradle/internal/nativeintegration/services/NativeServices.java) recognizes this property and skips `Native.init`. This avoids Gradle's native-platform lock-file write on the runner's read-only image root; the root cause and local reproduction are recorded below. Gradle falls back to Java NIO for filesystem metadata. Probe 5 exercised this fallback through dependency prefetch and a real focused Android unit-test task. The probe log also records the Kotlin compiler falling back after it could not connect to its daemon, and Jansi failing to map its temporary shared library from noexec `/tmp`; both messages were followed by successful fallback paths. `org.gradle.native=false` disables Gradle's optional native integrations in both image-build prefetch and test execution; it does not disable every native consumer in the JVM. The focused and full-suite acceptance runs passed; the latter recorded suite runtime and `/tmp` use in `evidence/server2-acceptance-run-3/`. The Kotlin and Jansi fallback messages also appeared in the acceptance run and were followed by successful fallback paths. The app sources contain no `System.load`/`System.loadLibrary` calls or native source files. AGP's selected AAPT2 executable remains at `/opt/gradle-tools/aapt2`; JDK-provided native support, including any attach support used by Mockito Core, remains under the pinned `/opt/java/openjdk` tree. Kotlin and Compose compilers, D8/R8, and the unit-test runtime libraries are JVM code; `:app:testDebugUnitTest` does not require zipalign, apksigner, the NDK, or an emulator.
4. The read-only dependency cache root is `/opt/gradle-ro-dependency-cache`, and it contains a `modules-2` child with `files-2.1` and resolved metadata. The test container sets `GRADLE_RO_DEP_CACHE` to that root, which is the directory Gradle expects to contain `modules-2`, per [Gradle's shared cache documentation](https://docs.gradle.org/current/userguide/dependency_caching.html). Bootstrap omits `*.lock` and `gc.properties` from the copy and makes it read-only. Bootstrap and the probe report the root entries, `files-2.1` presence, symlink count, and writable-path count.
5. The runner starts the image with its fixed `HOME=/tmp`, `TMPDIR=/tmp`, read-only root, `NetworkMode=none`, and 1 GiB `noexec` `/tmp`. The entrypoint copies the source from `/opt/project` to `/tmp/lightnovelreader`, sets `GRADLE_USER_HOME=/tmp/gradle-home`, points `GRADLE_RO_DEP_CACHE` at the immutable dependency-cache root, and invokes the Gradle launcher from `/opt` with `--offline`, `-Pandroid.builder.sdkDownload=false`, and native integrations disabled through `JAVA_TOOL_OPTIONS`.
6. The final entrypoint invokes only `:app:testDebugUnitTest`, with no `--tests` selection, so the complete local unit-test suite runs. No instrumented test, emulator, `check`, or broad `build` task is used. The Dockerfile's preparation task graph explicitly refuses to execute a test task.
7. After Gradle succeeds, the entrypoint requires parseable `TEST-*.xml` results, counts each `<testcase>` without a `<skipped>` child, and compares that executed count with the committed floor. Missing XML, malformed XML, zero results, or a count below the floor fails the route. The script also checks the committed exclusion inventory and refuses a non-empty exclusion list for this acceptance.

The root `server2-test-exclusions.json` is an explicit versioned inventory with `exclusions: []`. Entries, if ever proposed, must identify a fully qualified test and give a reason; this acceptance is not allowed to use an exclusion to pass. The current source has 235 `@Test` annotations across 18 Java/Kotlin test files and no `@Ignore`, `@Disabled`, or assumption-based skip markers. The initial committed floor is therefore 235 executed cases. The entrypoint also counts the supported `@Test` declarations and fails if their count differs from the committed floor; adding a test requires raising the floor in the same change. A skipped case lowers the executed count below the floor and fails.

The entrypoint has a deterministic negative control for the result gate: an empty result directory and a synthetic result containing only skipped cases must both be rejected, while a one-case executed fixture passes a floor of one. These controls exercise only the parser/gate; they do not run app tests and do not execute during Docker build.

## Isolation and measurements

The runner enforces network mode `none` for the test container. The app tests use local fakes and `MockWebServer`; the `10.0.100.1:8880` value found in a unit test is only an input string to a URL parser test. Even if a test regresses and attempts a connection, it has no external network interface. Docker build has network access for the pinned inputs and dependency prefetch, so the Dockerfile must not invoke any test task or test runner.

The entrypoint samples `statvfs("/tmp")` while Gradle runs and prints initial, peak, final, capacity, and remaining `/tmp` bytes in a bounded JSON line. Before the focused task, the probe reads `/proc/self/mountinfo` and checks that the image root is read-only and `/tmp` is a separate `noexec` mount. It captures only the last 64 KiB of Gradle's output in memory, runs with `--stacktrace`, then prints the log tail before its bounded check and measurement records; those final records remain inside the shared runner's 1 MiB log tail. Probe 5 passed the focused `ColorTest` selection, including offline dependency resolution, resource processing with the image-root AGP-matched AAPT2, compilation of main and unit-test sources, and test execution. It confirmed the read-only root, noexec 1 GiB `/tmp`, exact SDK/license sets, and the NIO fallback. The full-suite acceptance passed in Overlord run 3; its result and measurements are recorded under `evidence/server2-acceptance-run-3/`. No local Docker build or run is part of this design.

Probe 5 observed `/tmp` usage of 836,411,392 bytes at peak and 836,304,896 bytes at completion, from an initially empty 1,073,741,824-byte mount. Peak headroom was 237,330,432 bytes (about 22%). By design, writable `/tmp` consumers include the source copy under `/tmp/lightnovelreader-*`, `/tmp/gradle-home`, `/tmp/.android`, Gradle build outputs and reports under the copied project, and tool temporary files. The dependency artifact cache itself is read-only under `/opt`. A laptop `du` of the current checkout with `.git`, `.gradle`, and `build` directories excluded reported 8.8 MiB; this estimates the source-copy component only and does not break down the server2 peak. The probe records aggregate `statvfs` usage, not each `/tmp` directory separately. Probe 5 ran only `ColorTest`, so its peak did not establish full-suite capacity. The final-runtime Overlord acceptance run 3 executed all 235 non-skipped cases and measured peak `/tmp` use of 836,272,128 bytes with 237,469,696 bytes remaining on the 1 GiB mount; the record is in `evidence/server2-acceptance-run-3/`. This is aggregate `statvfs` evidence, not a per-directory breakdown. If `/tmp` fills on a later run, Gradle fails and the route fails; the entrypoint attempts to preserve the Gradle tail and emit peak/final measurements. The runner's fixed 1 GiB limit will not be changed by this design. The source-copy exclusions already omit `.git`, `.gradle`, and `build`.

Probe 5 measured Docker-root free space on server2 at 28,613,734,400 bytes before the run, 24,590,434,304 bytes minimum, and 28,606,455,808 bytes afterward. The runner admits a run at 21,474,836,480 bytes free (20 GiB) and its abort floor is 10,737,418,240 bytes (10 GiB). The minimum left about 2.9 GiB above the admission threshold, while the image build consumed about 4.0 GB transiently. Each run can leave untagged or digest-only image entries; the shared runner reported retained base images, its builder cache, and legacy intermediates. Cumulative Docker-root consumption is a known runner gap outside this change, so each run retains fresh host and Docker-root measurements. Run 3's measurements are recorded below. If admission fails or the floor is crossed on a later run, the route stops; neither this repository nor the runner may weaken the limit.

## Dependency verification scope and updates

This design chooses route-scoped verification (choice B under the Overlord's
2026-12-04 ruling), so the manifest does not apply to ordinary development
builds. Keep the reviewed SHA-256 metadata as ordered text parts under
`scripts/server2-verification-metadata/`, outside Gradle's default lookup path.
One shared helper validates and assembles the parts for both image bootstrap
and test-entry verification. The bootstrap copies the assembled bytes to
`/opt/project/gradle/verification-metadata.xml` and verifies that staged copy
before either Gradle invocation. Both image dependency prefetch and the
offline test command pass `--dependency-verification=strict`. A missing part,
component entry, or checksum therefore fails the route. There is no fallback
path that omits the copy or strict flag. Since the repository checkout has no
`gradle/verification-metadata.xml`, ordinary builds and Android Studio sync do
not see route metadata.

The original 334,870-byte XML exceeded the review package's 250,000-character
per-file limit. The ordered parts keep each diff reviewable while preserving
the exact assembled bytes and every component checksum. The current part set
assembles to SHA-256
`345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`.

To refresh the route manifest, use a disposable checkout outside this
working tree. For refreshes, assemble the current parts to
`gradle/verification-metadata.xml` in that checkout first. For initial
generation, leave the default path absent. Then run the route prefetch
metadata-generation path with a fresh Gradle user home:

```bash
if [ -d scripts/server2-verification-metadata ]; then
  python3 scripts/server2_verification_metadata.py assemble \
    --parts-dir scripts/server2-verification-metadata \
    --output gradle/verification-metadata.xml
fi
GRADLE_USER_HOME="$(mktemp -d)" ./gradlew --write-verification-metadata sha256 \
  --dependency-verification=strict \
  -Pandroid.builder.sdkDownload=false \
  -I scripts/server2-prefetch.init.gradle \
  :app:server2PrefetchDebugUnitTestInputs
```

The prefetch task uses the `:app:testDebugUnitTest` prerequisite graph without
depending on a test task and explicitly resolves
`:app:debugUnitTestRuntimeClasspath`. Its graph guard rejects any Gradle
`Test` task, and the runtime resolution captures test-only artifacts. Review
each generated component and SHA-256 against its intended repository and
version. Use the same helper to split the generated XML at line boundaries
into a temporary candidate directory, assemble it again, and compare the
assembled bytes and SHA-256 to the generated file. One to three parts are
allowed; each must be a regular, non-empty `part-NN.xml` file no larger than
180,000 bytes. The helper rejects gaps, extra entries, symlinks, and empty
parts. Only after the component and checksum review and byte comparison should
the candidate directory replace `scripts/server2-verification-metadata/`.
Remove the disposable checkout's
`gradle/verification-metadata.xml` afterward. The generator must never run in
this checkout, and the generated default-path file is never left here.

This metadata is route-scoped; no checksum-generation command is needed for
ordinary debug, release, androidTest, or Studio sync paths. The earlier Probe
1 hand-written configuration sweep exposed an ambiguous
`debugAndroidTestCompileClasspath`. The bounded route prefetch does not
resolve that unrelated configuration. If metadata generation hits the same
ambiguity, keep implementation held and report the concrete error; do not
omit route dependencies or weaken verification to make metadata generation
pass.

Implementation proves these ordinary command-line paths remain unaffected
with separate empty `GRADLE_USER_HOME` directories and no
`GRADLE_RO_DEP_CACHE`. Assert `gradle/verification-metadata.xml` is absent
before and after each command:

| Path | Clean-home proof |
| --- | --- |
| Debug build | `:app:assembleDebug` |
| Release build | `:app:assembleRelease` |
| Instrumented-test APK build | `:app:assembleDebugAndroidTest` (compile/package only; no device or emulator) |
| Unit-test path | `:app:server2PrefetchDebugUnitTestInputs` with the init script; compiles test prerequisites and resolves runtime inputs without executing tests |

Each ordinary-path proof uses `GRADLE_USER_HOME="$(mktemp -d)"` and
`-Pandroid.builder.sdkDownload=false`. These builds prove normal dependency
resolution works with an empty Gradle home and without the route manifest.
The complete unit-test suite remains server2-only. Separately, the server2
image prefetch and offline full-suite run must use the staged route manifest,
strict verification, and a fresh test-container `GRADLE_USER_HOME`. Verify
the source/copy digest and demonstrate that removing either the staged file
or strict flag is impossible in the admitted route command path.

Android Studio sync cannot be run headlessly, so that path remains an explicit
limitation. Because `scripts/server2-verification-metadata/` is outside
Gradle's lookup path and no default-path file is committed, sync should resolve
dependencies as before. If Android Studio reports `Dependency verification
failed` with a configuration and artifact, inspect the Sync result and
Gradle's dependency-verification report, then check for an accidental
`gradle/verification-metadata.xml` in the checkout. Remove only that
accidental file, confirm the route parts remain under `scripts/`, and
rerun Sync. Do not copy route metadata into the normal checkout to repair a
Studio sync failure. Implementation must report that headless verification
cannot prove Studio sync.

## Retirement

This temporary route ends when Janus task `6b1320f35729529b263b0ba7` has Janus run this suite and the temporary Docker route is removed. The follow-up removes the repository Dockerfile, runner declaration, entrypoint and prefetch support, route-scoped Gradle verification/checksum metadata, exclusion inventory, documentation, and capability spec. This change neither waits for that future event nor performs the follow-up removal.

## Design-time feasibility results

The Overlord ran probes 1 through 5 from disposable clones outside this repository. Probe 4 was a diagnostic-only patch that removed the command-line-tools item from the SDK manifest expectation; it is not candidate acceptance evidence. Probe 5 used the candidate unmodified at disposable-clone commit `8398cf9e3f6f3e38ec5f2b6f622cc4e707254976` and shared runner revision `1a3f1d7a99006322aa069f489bf2b7e93289f5d8`. The probe result and readable logs are retained in [probe-5/result.json](evidence/server2-feasibility/probe-5/result.json), [probe-5/test-log.txt](evidence/server2-feasibility/probe-5/test-log.txt), and [probe-5/build-clean.txt](evidence/server2-feasibility/probe-5/build-clean.txt). Their stored SHA-256 values, in that order, are `796e3d2399cec714ab83a527176853ff61acb431cdda881efb3ea1d745660458`, `37ee7f84dc6effb7c4389dc022bfaa9c5006331f72701a9e72ae16419de452f5`, and `cb03e5e28ce0f7f0d1ac868c470501a25452f17fdf31271fdb2172ec270130e6`. The original test log had SHA-256 `70f9859f19c0cc9f58317fc60935e20ac33f3024ad131c779eac5d55dd03926c`; the stored `test-log.txt` copy normalizes its single bare carriage return to a line feed, with no other content change. The raw build log was omitted because it contains carriage returns and terminal control bytes; `build-clean.txt` is the readable build output. The candidate file hashes are retained in [probe-5/candidate.sha256](evidence/server2-feasibility/probe-5/candidate.sha256) and identify the seven feasibility files used by probe 5. The bootstrap root-entry check was tightened after probe 5 in response to review; the captured probe result does not exercise that later static correction, and the Overlord directed that no further probe is needed for Design.

Probe 1 failed during image build because a broad configuration sweep resolved the unrelated `debugAndroidTestCompileClasspath`, whose Android variants are ambiguous; it also observed AGP installing Platform-Tools 37.0.3. Probe 2 confirmed the focused prefetch path: 29 Gradle tasks executed, `SERVER2_PREFETCH_RUNTIME_ARTIFACTS=163`, and no test task ran. Disabling SDK auto-download kept Platform-Tools absent, but the probe failed because the SDK-root assertion omitted its observed entries. Probe 3 then showed the correct SDK Manager manifest set is only `build-tools;36.0.0` and `platforms;android-36`; the command-line tools archive has no `package.xml` and is instead identified by its pinned archive hash, `source.properties`, and `cmdline-tools/22.0` directory. Every other probe 3 check passed.

Probe 4 was a diagnostic run in which the Overlord removed only the command-line-tools item from the expected manifest set in the disposable copy. The image built, the test container started, and its mount, AAPT2, native-library-presence, dependency-cache, source-copy, SDK, and license checks passed. The test failed in 2.1 seconds before compiling sources. First, the extracted Gradle launcher lacked its executable bit. Second, Gradle failed to initialize native services while loading `libnative-platform.so`.

The native-service failure is reproduced and its cause is known. With Gradle 9.3.1, a populated native directory whose write bits were cleared, a fresh Gradle user home, and `JAVA_TOOL_OPTIONS=-Dorg.gradle.native.dir=<readonly-native-dir>`, an offline `help --stacktrace` build fails because `NativeLibraryLocator` opens the existing `libnative-platform.so.lock` for writing and receives `Permission denied`. The same tiny offline `help` build succeeds with `JAVA_TOOL_OPTIONS=-Dorg.gradle.native=false`. This resolves the earlier uncertainty: the failure was the native loader's lock-file write on the read-only image filesystem, not an attempted write by the test into `/tmp`.

The revised candidate checked only SDK Manager-installed package manifests, checked command-line tools through `source.properties` and the versioned directory, set the extracted Gradle launcher to mode 0755, disabled Gradle native integrations, and retained a bounded 64 KiB in-memory Gradle log tail. Probe 5 confirms that the focused test passes with offline dependency resolution, resource processing, compilation, and test execution. The test container used `NetworkMode=none`, a read-only root, noexec `/tmp`, four CPUs, 8 GiB memory, and 512 pids; it exited successfully in 40.4 seconds without OOM. The image build succeeded in 204 seconds. The complete run record, normalized test log, readable build output, disk samples, source hashes, and runner hashes are retained under `evidence/server2-feasibility/probe-5/`.

The feasibility question that held Design approval was answered for a focused selection; the noexec and 1 GiB assumptions were observed on server2. At Design approval, full-suite evidence and final-route integrity gates were still outstanding. Implementation completed the remaining deliverables, and Overlord acceptance run 3 passed the complete suite with the strict route manifest and empty exclusion list. Its `/tmp` peak/headroom and fresh server2 measurements are recorded in `evidence/server2-acceptance-run-3/`. No additional probe is required for Design.

Overlord release run 1 on 2026-12-04 used candidate `f42668eff1cd566129c7dc1b7c2b7b0905131b1e` with unchanged runner revision `058c452cb4608af2041c5cb7b43b8946cd3f54a7` and failed during image build before a test container started. Strict verification with the route manifest and dependency prefetch succeeded, resolving 163 runtime artifacts; the only failed check was the post-prefetch SDK-root assertion, which observed SDK Manager's regular `.knownPackages` file beside the four expected directories. The binding correction admits that one optional file only when it is a regular file no larger than 64 KiB; symlinks, directories at that name, oversized files, and all other unexpected entries remain failures, and the file is preserved. Run result and measurement details are recorded in `evidence/server2-acceptance-run-1/`.

Historical Overlord acceptance run 2 on 2026-12-05 used a clean checkout of candidate `b666a6d554b47546fc4e3a459a18dccc18e55aa0`, including the SDK-root correction, with shared runner revision `35ef61b`. The build and full `:app:testDebugUnitTest` task both exited 0; 235 tests were reported and all 235 executed non-skipped, with an empty exclusion inventory. Strict verification used manifest SHA-256 `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`. The network-disabled, read-only-root test container used a 1 GiB `noexec` `/tmp`; peak/final use was 836,190,208 bytes and peak/final headroom was 237,551,616 bytes. The 10-second runner Docker-root sampler recorded 27,271,450,624 bytes before and 24,155,172,864 bytes minimum; an independent Overlord sampler recorded a 23,542,312,960-byte minimum, above the 10 GiB floor. Server2 before/after snapshots and full run evidence are recorded in `evidence/server2-acceptance-run-2/summary.md`.

Overlord acceptance run 3 on 2026-12-05 used a clean checkout of candidate `3726b3e7b109e2e7ff01eb4c5bb24b1113733d83` and shared runner revision `9d15de4`. The build and complete `:app:testDebugUnitTest` task both exited 0; 235 tests were declared and reported, all 235 executed non-skipped, and the exclusion inventory was empty. Strict verification used manifest SHA-256 `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`. The network-disabled, read-only-root test container used a 1 GiB `noexec` `/tmp`; initial use was 0 bytes, peak use was 836,272,128 bytes with 237,469,696 bytes remaining, and final use was 836,206,592 bytes with 237,535,232 bytes remaining. Server2 filesystem snapshots recorded 28,081,807,360 bytes free before and 28,162,199,552 bytes after. The runner's 10-second Docker-root sampler, recorded in `result.json`, reported 28,081,356,800 bytes before and a 25,052,487,680-byte minimum. The separate retained `disk-samples.txt` series has a lowest sampled Docker-root value of 25,562,009,600 bytes at 2026-12-05T02:25:31Z; it is an independent series and does not reproduce the runner's 10-second minimum. Both minima were above the 21,474,836,480-byte admission threshold and 10,737,418,240-byte abort floor. Cleanup completed and the image ID set was unchanged. Full evidence is recorded in `evidence/server2-acceptance-run-3/summary.md`.
