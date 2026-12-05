Historical record of the pre-correction probe candidate. Rules here that later changed (SDK root admission, single metadata file, full-suite status) are superseded; current policy is in design.md, specs/ and the Corrections section of tasks.md.

# Server2 feasibility probe (not the release candidate)

This evidence candidate records the Overlord's pre-Design server2 probe and a review-driven SDK-root validation correction. It checks that the pinned JDK, Android resource tooling, and a focused unit-test selection work when project and writable Gradle state are placed on the runner's 1 GiB `noexec` `/tmp`. Gradle's optional native integrations are disabled because the runner's image root is read-only.

The focused task compiles all unit-test sources and runs the `ColorTest` class. It is not the required whole-suite acceptance run. The Dockerfile performs SDK installation and dependency prefetch only; it does not invoke any test task. This probe predates the approved Implementation phase, so it intentionally does not include the final committed Gradle dependency-verification metadata or final full-suite result-count gate. A successful probe proves only filesystem/toolchain feasibility, not the final route's checksum policy, full-suite result, or acceptance.

The runner declaration is stored here because this repository's root declaration does not exist yet. The shared runner reads its declaration from the checkout root and requires a clean committed snapshot. The Overlord's approved procedure is to copy these exact candidate files into a disposable clone outside this repository, add the declaration at that clone's root, and commit only in that disposable clone. Nothing is committed to or fetched back into the application repository.

Probe 5 ran before the SDK-root correction described below. Its captured root check did not observe files or symlinks at the SDK root; the updated `bootstrap.py` now does. The Overlord directed that no further probe is needed for Design, so the updated root observation is statically reviewed but is not claimed as probe-tested evidence.

The pinned base digests are linux/amd64 manifests. Verify server2 architecture before the build. Capture fresh server2 root and Docker-root free bytes before and after the probe. The entrypoint reports initial, peak, and final `/tmp` usage.

## Files

- `Dockerfile` pins the Python and JDK image manifests, provisions SDK and Gradle, and prefetches dependency artifacts without executing tests.
- `bootstrap.py` verifies the downloaded archive hashes, validates command-line tools revision 22.0 from `source.properties`, installs the exact SDK packages with only the preapproved `android-sdk-license` hash, exports AGP 9.1.0's own Maven AAPT2 executable under `/opt`, and creates the read-only Gradle dependency cache. It sets the Gradle launcher mode to 0755 because ZIP extraction did not preserve its executable bit. After SDK Manager and Gradle finish, it removes only the named `/opt/android-sdk/.temp` download scratch directory, if present. The original post-prefetch root assertion used `lstat` to observe every SDK-root entry, including files and symlinks, and accepted exactly the four real directories `build-tools`, `cmdline-tools`, `licenses`, and `platforms`; it rejected any other root entry. That is the pre-correction probe rule, not the final policy. Overlord run 1 later observed SDK Manager's regular `.knownPackages` file beside those directories and prompted a bounded correction: the current rule still requires the same four directories and also permits one optional `.knownPackages` entry only when it is a regular, non-symlink file no larger than 64 KiB. All other unexpected entries remain invalid. See the [run 1 summary](../server2-acceptance-run-1/summary.md), [run 1 result](../server2-acceptance-run-1/result.json), and [current Design rule](../../design.md). SDK Manager package manifests, package versions, and the license set are also checked; command-line tools identity is checked from its own `source.properties` and versioned directory. Post-prefetch checks report expected and observed values independently, then fail once with the full bounded failure list.
- `prefetch.init.gradle` executes the dependency graph of `:app:testDebugUnitTest` with a task-graph guard that refuses if any test task would execute, then resolves only `:app:debugUnitTestRuntimeClasspath`. It does not resolve unrelated Android-test variants.
- `gradle-wrapper.properties` is the candidate wrapper checksum change used by the bootstrap code.
- `probe_entry.py` reads the container mount table to verify the image root is read-only and `/tmp` is `noexec`, checks the image-root AAPT2 executable, disabled Gradle native-integration setting, and read-only cache, copies source into `/tmp`, runs one selected test class offline with the AGP AAPT2 override and file watching disabled, and samples `/tmp` use. It keeps only the final 64 KiB of Gradle output in memory, prints that tail with `--stacktrace`, then prints the checks and measurements. The tail and measurements therefore remain together well inside the shared runner's 1 MiB output tail.
- `server2-docker-runner.json` is the exact root declaration payload for the disposable probe input.

The sole accepted SDK license token is
`24333f8a63b6825ea9c5514f83c2829b004d1fee`, copied from the existing
`/home/jeannius/Android/Sdk/licenses/android-sdk-license` file, which contains
only that token. The probe does not run `sdkmanager --licenses`; package
installation has stdin closed and fails if any additional license is needed.
The post-install check requires exactly one license file and exactly that one
hash.

Both Gradle invocations pass
`-Pandroid.builder.sdkDownload=false`. A missing SDK package therefore fails
the Gradle operation instead of being downloaded as a side effect. The exact
installed package set is command-line tools 22.0, Android platform 36, and
Build-Tools 36.0.0; Platform-Tools is not installed. The bootstrap validates
the local package manifests and versioned directories after dependency
prefetch, and the focused probe checks them again after its offline Gradle
test. SDK Manager package manifests cover only Platform 36 and Build-Tools
36.0.0; the command-line tools manifest identity is checked through its
`source.properties` and `cmdline-tools/22.0` path. SDK Manager's exact `.temp`
download scratch directory is removed by
name after package installation and again after Gradle prefetch. No other root
entry is exempted. Android documents this property in
[SDK tools update guidance](https://developer.android.com/studio/intro/update).

Gradle 9.3.1's native integration is disabled with
`JAVA_TOOL_OPTIONS=-Dorg.gradle.native=false` in both image prefetch and the
test container. A local reproduction confirmed the read-only-directory cause:
with native services enabled and a preloaded, write-bit-cleared native cache,
Gradle fails opening `libnative-platform.so.lock` with `Permission denied`;
with native services disabled, an offline `help` build succeeds. The focused
server2 test is still required to verify this policy under the runner mounts.
AGP's selected AAPT2 remains an executable under `/opt/gradle-tools`, and JDK
native support remains in the pinned `/opt/java/openjdk` tree; neither is
extracted into `/tmp` by this candidate. A repository source scan found no
app-level `System.load`/`System.loadLibrary` calls or native source files. The
focused test will exercise Mockito Core and the JDK runtime as well as AAPT2.

The Gradle read-only dependency cache root is `/opt/gradle-ro-dependency-cache`
and its child is `modules-2` (including `files-2.1`). The probe points
`GRADLE_RO_DEP_CACHE` at that root, as required by Gradle. Lock and
`gc.properties` files are excluded from the copied cache. The bootstrap and
probe check that this exact root contains `modules-2/files-2.1`, has no
symlinks, and has no writable paths.

The shared runner retains the last 1 MiB of test output. The probe captures
only the last 64 KiB of the Gradle stream in memory, with `--stacktrace`
enabled, and emits that log tail before its bounded check and measurement
records. This keeps the failure cause chain and `/tmp` measurements at the end
of the runner log without adding a Gradle log file to the capacity measurement.
