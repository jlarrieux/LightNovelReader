# AGENTS.md — LightNovelReader

Instructions for agents working in this repository. These add to the workspace-level
rules in `/home/jeannius/AGENTS.md`; they do not replace them.

## Overlord

Written at Jean's explicit direction, 2026-10-03.

### Deployment is routine, not a gate

- **Implementers are allowed to deploy.** A change's implementer (and its end-of-change
  checklist) may build, push and deploy an already-deployed service through its documented
  release path, for example `build_docker.sh`, `push_docker.sh` and
  `./deploy.sh <job>.hcl --pull-latest`.
- **The Overlord does not treat a deploy as a big deal.** Do not ask Jean for a separate
  consent before a routine deploy of an established service, do not stop or kill an
  implementer or its closeout checklist because it deployed or is about to, and do not write
  directives or notes that forbid it.
- **No extra ceremony.** Do not escalate, file a defect, or add a "do not deploy" ruling merely
  because an implementer deployed, rebuilt, or bumped a version. A redundant version-bump deploy
  of identical code is harmless.
- **The Overlord may deploy too**, before or after the merge, through the same path.

### What still applies

Deploying is routine, but verification is not optional:

- After any deploy, confirm the live artifact is the intended one (for example the changed
  source files hash-match the repository inside the running allocation, and the version
  reports as expected), and record the deployed version in `status.md`.
- Deploy only through the established path to an already-deployed service. A new host or
  service, spending, destructive migration, or data exposure still needs Jean's say-so.
- Tests and verification never touch the live backend or database; see the workspace rules.

The rest of the Overlord operating contract is the `overlord` skill. Where this file and
that skill disagree about deployment, this file wins.

## Tests and builds: server2

### Where work runs

- The full `:app:testDebugUnitTest` suite runs on server2 through the committed
  `.server2-docker-runner.json` route. Never run the full suite on this laptop.
  If server2 refuses the run or is unavailable, there is no laptop fallback and
  no exception to request (workspace `AGENTS.md`, Jean, 2026-12-04).
- The only APK build allowed on this laptop is an incremental APK build in a
  warm checkout. Jean chose “Warm builds only” on 2026-12-05; Akasha task
  `6b142eca8a9434ae7fac7784` tracks remote build work. This repository now has
  a `docker-vm-builder/declarations/assemble-debug` pair and checksum-pinned
  SDK inputs for returning `app-debug.apk`. The isolated Docker VM builder that
  would run it is not installed yet; do not claim an APK build until the
  Overlord posts a run record.
- Quick incremental builds, installing a warm-built APK on a phone or emulator,
  and manual checks stay on the laptop. Focused unit tests for named classes
  (`--tests`) in a warm checkout also stay on the laptop.
- The committed server2 route supports its clean Docker image build and the
  full `:app:testDebugUnitTest` suite, with bounded result data and logs. Do not
  use that route for APK production or other Gradle tasks. To generate or
  refresh assemble dependency verification metadata, build
  `Dockerfile.assemble-generate` on server2 and run
  `scripts/assemble_metadata_entry.py`; decode the gzip+base64 payload between
  its framing lines, verify the reported byte count and SHA-256, then split the
  XML with `scripts/server2_verification_metadata.py` into the shared
  `scripts/server2-verification-metadata/` parts. The Overlord generated
  assemble metadata on 2026-12-07 (server2 run
  `72e347a0-4ea0-4420-88f7-5b88323b7733`; 334870 bytes, SHA-256
  `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`),
  identical to the existing shared parts. The Overlord then ran the strict
  offline `assemble-debug` declaration on server2 (run
  `94b75476-305e-4741-aaa4-046371d11fb0`; passed, build succeeded, test exit 0,
  cleanup complete, disk floor not crossed). Gradle completed 40 tasks and
  peaked at 1053306880 of 1073741824 `/tmp` bytes, leaving 20434944 bytes free.
  It produced a 30189357-byte APK with SHA-256
  `12ac7ca5f6377755da97eb218e6a38b3e44cb50c4e64b78bf1fccbc80b5df970`;
  reported memory peak was 4577148928 of 8589934592 bytes. To reduce `/tmp`
  use, `Dockerfile.assemble` runs the same offline, strict-verification
  `assembleDebug` command in a dedicated seed Gradle home and keeps its
  `caches/9.3.1/transforms` tree read-only in the image. At runtime,
  `assemble_debug_entry.py` links those seeded workspaces into the runtime
  Gradle transforms directory; this avoids recreating stable dependency
  transforms in `/tmp`. The Gradle version is 9.3.1: if it changes, update the
  `9.3.1` paths in both assemble scripts. Server2 run
  `af327050-d68e-48ff-9d8c-970b902f0f96` on `0a2f086` passed with cleanup
  complete and the disk floor not crossed. Its `/tmp` peak was 214298624 of
  1073741824 bytes, leaving 859443200 bytes free (goal: at least 200000000).
  All 3145 of 3145 seeded transform workspaces were linked; 107 new real
  directories used 876544 allocated bytes, while 840261632 allocated bytes of
  seeded transforms stayed out of `/tmp`. The prepared transforms remain in the
  image, making it about 840 MB larger by that measure (image size was not
  measured directly). The APK was 30205741 bytes, same size as unseeded run
  `4465b61a-1aa4-4d91-9750-df4c1c4887cf`; hashes differ between runs. Memory
  peak was 2916388864 bytes, Gradle
  took 40 seconds, and image build took 381 seconds. The APK copy is included
  in the `/tmp` peak. The breakdown reporter remains enabled: its bounded,
  best-effort periodic and final walks add little cost and expose transient
  usage. The Janus builder is not installed, so nothing has run on it.
- The returned debug APK uses a throwaway debug key generated for that run. It
  is intended for a clean install or laptop re-signing. Installing over the
  laptop-signed app is expected to require uninstalling it; this has not been
  verified.
- Emulator and instrumented tests belong on server2, and later on any server that can run them (Jean, 2026-12-05). server2 has no route for them yet (Akasha `6b13791fa7a7123e602a23ca`). Until it does, a targeted emulator check or named instrumented tests may run on this laptop, one emulator at a time, recorded in the change evidence. The full instrumented suite never runs on this laptop. This allowance ends when the server2 route exists.

### Decide before starting Gradle

Use these observable definitions before invoking Gradle:

- A **warm checkout** has a successful APK build for the requested variant in
  this checkout, visible under that variant's folder in
  `app/build/outputs/apk/`, an existing non-empty Gradle user cache at
  `$GRADLE_USER_HOME`
  (or `~/.gradle` when unset), and no cold condition below. A **cold checkout**
  lacks any of these observable conditions: that prior same-variant APK build;
  a non-empty Gradle user cache; or unchanged version numbers of the Gradle wrapper, the Android Gradle
  Plugin and Kotlin since that build (other edits to the files that hold them do not count). Treat `clean`, `--rerun-tasks`,
  and `--no-build-cache` as cold-build requests. Do not start a laptop Gradle
  build or focused test from a cold checkout.
- An **incremental APK build** requests an APK-producing Gradle task for one
  variant, without `clean`, `build`, `check`, `--rerun-tasks`, or
  `--no-build-cache`, and the checkout is warm. This is the only APK build that
  may run on the laptop.
- A **cold build** is any build from a cold checkout or with one of the cold
  build flags above. A **full build** requests `build`, `check`, `assemble`, or
  `bundle` without narrowing to a single variant, regardless of checkout
  state. Cold and full builds do not run on the laptop. Gradle `test`, `check`,
  and `build` tasks run unit-test tasks; `:app:testDebugUnitTest` without
  `--tests` runs the full app unit suite. Such full-suite runs use server2 as
  stated above. If a cold or full build must produce an APK, wait for the
  server2 build design; server2 currently has no APK-producing route.

### Run the full suite on server2

Only the Overlord or the interactive session runs this route. Implementers,
reviewers, and directors do not use SSH or `sudo` to reach server2. An
implementer commits the requested change and hands the commit to the Overlord.
The Overlord or interactive session checks out that full commit in a separate
checkout and uses the shared runner at
`/home/jeannius/programming/misc/homelab-scripts-shared/scripts/server2_docker_runner.py`.
Its read-only runbook is
`/home/jeannius/programming/misc/homelab-scripts-shared/docs/runbooks/server2-docker-runner.md`.

Review and trust the source before running it against the shared Docker daemon:
Dockerfile code runs with network access on the production host, and daemon
access is root-equivalent. The runbook documents build egress and the Docker
trust boundary.

Before running, require `git status --porcelain --untracked-files=all` to be
empty, including untracked files; select the full commit ID; use a non-empty
regular `known_hosts` file whose server2 host key has been verified out of
band; and choose a new output directory that does not already exist. Set
`SERVER_USERNAME` and `SERVER_PASSWORD` in the process environment without
printing them or writing them to files. The runner enforces these checks and
does not use `sudo`.

Create the separate checkout from the repository and detach it from its origin;
keep the evidence directory outside the checkout and on storage that survives
reboot. Set `SOURCE_REPO` to this repository's path, `CHECKOUT` to a new path,
`COMMIT` to the full commit ID, `KNOWN_HOSTS` to the verified file, and `OUT`
to a new persistent directory outside the checkout. Ensure the two credentials
are already set in the environment, then run:

```sh
git clone --no-hardlinks "$SOURCE_REPO" "$CHECKOUT"
git -C "$CHECKOUT" remote remove origin
git -C "$CHECKOUT" checkout --detach "$COMMIT"
cd "$CHECKOUT"
python3 /home/jeannius/programming/misc/homelab-scripts-shared/scripts/server2_docker_runner.py plan --repo "$PWD" --commit "$COMMIT"
python3 /home/jeannius/programming/misc/homelab-scripts-shared/scripts/server2_docker_runner.py run --repo "$PWD" --commit "$COMMIT" --known-hosts "$KNOWN_HOSTS" --output-dir "$OUT"
```

`plan` is local-only and does not need credentials. `run` prints its run UUID
before remote execution. Record that UUID immediately. Exit `0` is a pass only
when `result.json` has `outcome: "passed"`, `build.state: "succeeded"`,
`test.state: "passed"`, `test.exit_code: 0`, `cleanup.state: "complete"`, and
`disk.floor_crossed: false`. Confirm `result.json`'s `test.inspection` contains
the normalized configuration readback, and the passing
`SERVER2_RESULT_GATE` line in `test.log`; record its
`executed_non_skipped`, `reported_total`, and `minimum_executed` values, plus
the excluded-test count (zero) from `server2-test-exclusions.json`. Record the
`/tmp` peak from the
`SERVER2_TMP_MEASUREMENTS` line's `tmp_peak_used_bytes` in `test.log`. Keep the
commit, run ID, outcome, counts, exclusions, `/tmp` peak, and cleanup state
with `result.json`, `build.log`, `test.log`, and all other run-specific
evidence under the output directory. The runner bounds returned results and
logs; `scripts/server2_result_gate.py` defines the minimum test count.

For any non-zero exit, do not report a pass. Exit `1` means the image build or
declared test failed; `2` means admission was refused; `3` means evidence is
incomplete or cleanup is pending. If exit `2` reports `runner_busy`, another
run holds the per-user lock: do not touch that run and never use `status` or
`cleanup` for a run that is not yours. Wait, then retry with a new output
directory. A UUID printed by a refused `runner_busy` run is not evidence that
your run started. For exit `4` or a lost response, use the
printed UUID with `status` and a different new output directory; never start
a duplicate run:

```sh
python3 /home/jeannius/programming/misc/homelab-scripts-shared/scripts/server2_docker_runner.py status --run-id "$RUN_ID" --known-hosts "$KNOWN_HOSTS" --output-dir "$STATUS_OUT"
```

An active status result also exits `4`; retain the same run ID and query status
again. Exit `64` means invalid command syntax. Preserve the result and logs for
diagnosis. Never prune or remove server2 images. This temporary route remains
in effect until Akasha task `6b1357eec6eaa4e3d43c2039` retires it; whoever
retires the route updates this section.
