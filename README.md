# Light Novel Reader

A powerful Android application for reading light novels from various web sources with text-to-speech support and advanced novel management features.

## 📱 Overview

Light Novel Reader is an Android app that extracts clean text from light novel websites, removing HTML tags and unwanted content, then provides multiple reading options including text-to-speech integration. The app supports managing your novel library with features like categorization, progress tracking, and custom filtering.

## ✨ Features

### Core Reading Features
- **Web Parser Integration**: Extract clean text from multiple light novel websites
- **Text-to-Speech Support**: Built-in TTS engine for hands-free reading
- **Play readiness**: Cached S1-mini audio is revalidated before playback. Unchanged audio plays from cache without downloading a body; changed audio replaces the cache only after verification. If the server is unavailable, the cached file remains playable. A cache miss keeps the existing "not ready yet" behavior; Play never submits chapter text for synthesis.
- **Playback after leaving Reader**: Selecting the in-app provider starts and foregrounds a cancellable preparation notification before cache checks or downloads. Active playback and its accepted cached next chapter stay in the started service after Reader unbinds, until a normal stop, end, error, notification dismissal, or sleep timer. No `onTaskRemoved()` policy is added; after swiping the app from recents, the started session is intended to continue under the same service lifetime, subject to Android termination. Device and emulator service-lifetime behavior remains unverified because this change uses JVM tests only. Rebinding restores the playback state; the time display may briefly show `0:00 / --:--` until the next progress callback, a separate display issue left unchanged.
- **Chapter prefetch**: The reader revalidates cached next-chapter audio and downloads a replacement only when its server validator changed and the verified file can be safely committed. After auto-advance, the playback service owns a separate one-chapter-ahead prefetch while playback remains active, even after the reader closes. Both owners use the existing page fetch and pre-rendered-audio lookup, honor the Wi-Fi-only setting, and never queue chapter text or submit synthesis work. A missing or not-ready direct next chapter produces no candidate, retry, or later-link lookup. Reader and service owners hold independent offline-queue leases, so destroying the reader view does not shut down service work.
- **Cached chapter auto-advance**: At natural audio completion, playback starts at most one next chapter when prefetch confirmed its exact cached audio revision. Each candidate carries canonical identity `0` or its replay-copy row ID, so same-URL candidates cannot cross between a novel and a copy. The service begins the following direct-link prefetch only after that accepted chapter actually starts playing, using the candidate's identity, saved synonyms and blocklist files, and the canonical-only title lookup (the generic title remains the fallback). Seek, chapter or provider replacement, and sleep settings cancel in-flight work through the existing prefetch generation. The service releases its prefetcher and queue lease when playback stops or the service is destroyed; its service-owned one-chapter-ahead prefetch continues in a replay copy while the screen is off. Once an auto-advanced chapter actually starts playing, canonical playback keeps its local position save and asynchronous server-sync attempt. A replay copy instead writes only its own row by ID through the copy-only save; a missing row is logged and skipped with no canonical fallback. Prefetch or a play request alone does not move either saved position. A failed canonical sync is logged and dropped without retry or new UI, so the canonical local position can be ahead of the server. The visible reader stays on its loaded chapter while playback advances. On recreation, canonical playback opens the newer saved chapter once only when the saved chapter and displayed chapter resolve to the same novel ID and the saved row has a later read timestamp; otherwise it keeps the cached displayed chapter. If that one open fails, returns no content, or is offline, the reader falls back to the cached chapter without retry or a separate position write. Playback stops at the first chapter whose direct next link is missing or whose audio is not ready; it does not skip ahead, create a deeper queue, or show a progress view. **Real-device behavior is unverified.** JVM regression coverage is added and awaits the server2 run.
- **30-second audio skips**: Skip backward or forward from the reader, expanded playback notification, lock-screen controls, or headphone and car NEXT/PREVIOUS buttons; NEXT skips forward and PREVIOUS skips backward within the current chapter, without changing chapters
- **Intent Sharing**: Send cleaned text to other reading apps like [@Voice Aloud Reader](https://play.google.com/store/apps/details?id=com.hyperionics.avar&hl=en_US&gl=US)
- **Chapter Navigation**: Easy navigation between previous/next chapters
- **Offline Reading**: Save novels locally for offline access

### Novel Management
- **Library Organization**: Categorize novels by reading status
- **Replay copies**: Create at most one replay copy for a novel, labelled `<title> (replay)`, and excluded from server bootstrap sync. On first open, choose a chapter link; the canonical row's current chapter link may be offered as a suggestion. The copy remembers that starting link, keeps its own current chapter and previous/next links by copy row ID, and Start over returns to the remembered link without a network request. Copy reading and playback do not write the canonical position, shared position files, notes, or server sync. Manual playback uses the shared audio cache; when confirmed next audio is ready, the service can auto-advance through the copy's chapter links, including with the screen off. Each auto-advanced position is saved only to that copy row by ID, and a deleted row is a logged no-op with no canonical fallback. Deleting the copy leaves the canonical novel and its saved position intact. **Real-device behavior is unverified; nothing was compiled for this change.**
- **Long-Press Actions**: Quick access menu for novel management
  - Mark as Completed
  - Move to Dropped
  - Plan to Read
  - View Details
  - Delete Novel
- **Progress Tracking**: Keep track of your current chapter and last read date
- **Search & Filter**: Find novels quickly in your library

### Customization
- **Blocked Strings**: Filter out unwanted text patterns (ads, repeated phrases)
- **Website Synonyms**: Handle different domain variations for the same novel site
- **Parser Management**: Enable/disable specific website parsers

## Android backup and network access

JSON exports contain canonical novels only; replay-copy rows are excluded by their database parent identity. JSON imports skip and count titles ending in the exact, case-sensitive ` (replay)` suffix before title-based upsert, so an old or edited replay label cannot create a replay copy or overwrite a canonical row. Import results show both imported and skipped counts.

Google Drive uploads a temporary sibling database snapshot with replay rows removed. It leaves the live database untouched, checks the filtered snapshot before upload, and deletes the temporary copy after the upload finishes. New Drive backups omit replay copies. A Drive restore replaces the local database, so copies absent from that backup disappear and can be recreated from the Library menu; older Drive backups may still contain them.

Android Auto Backup and device transfer remain enabled with the existing file-level database rules. Android may carry replay rows because it backs up the database file; XML include/exclude rules cannot filter individual rows. Returned rows behave as ordinary replay copies, retaining their parent ID, unique parent index, and remembered start URL, so they remain linked and usable; deleting the canonical parent still removes its copy through the existing cascade. No custom `BackupAgent` filters database rows. Nothing in the shared position files refers to a replay-copy ID; copy-reader identity is held in transient fragment arguments and saved state. Choosing Settings clears the reader back stack, and a successful Drive restore clears transient reader navigation again.

The JVM suite has 376 declared tests in 35 Java/Kotlin test files. The server2 JVM suite does not execute the real playback service, the actual SQLite copy-row save, or screen-off listening; only phone checks cover those behaviors, which the Overlord adds to T007. It also does not execute SQLite snapshot filtering, Android file restore, foreign-key cascade behavior, or migration of an old Drive database; those need phone checks. Real-device behavior is unverified, and nothing was compiled for this change. The backup rule files leave Android’s default domains included, with nothing excluded. Source stores novel titles and links, current reading positions, personal notes, the audio server address, and audio job queue files in app data. Rendered audio is stored in the app cache. A source search found no stored credential. Which of these items Android actually restores has not been verified. Whether any saved novel link uses HTTP has not been verified.

Cleartext traffic remains allowed because the default audio server address is HTTP on the private network. That default is set in `TtsServerConfig` (`app/src/main/java/com/jeannius/lightnovelreader/tts/TtsServerConfig.java`). Android network security rules cannot name address ranges.

## 🌐 Supported Websites

The app includes parsers for popular light novel websites:

- **FreeWebNovel** (freewebnovel.com and synonyms)
- **LightNovelReader** (lightnovelreader.org)
- **MTLReader** (mtlreader.com)
- **NovelTop** (noveltop.net)
- **RoyalRoad** (royalroad.com)
- **InfiniteNovelTranslation** (infinitenoveltranslations.net)
- **Custom Parsers**: Extensible architecture for adding new sites

## 🛠️ Technical Details

### Requirements
- Android 5.0 (API 21) or higher
- Internet connection for fetching novels
- Storage permission for saving novels locally

### Architecture
- **Language**: Java
- **Min SDK**: 21
- **Target SDK**: 33
- **Build System**: Gradle

### Key Components
- `MainActivity`: Main UI and navigation
- `WebParser`: Base class for website parsers
- `NovelDialogFragment`: Novel selection and management
- `SaverLoaderUtils`: Local storage management
- `TtsUtteranceListener`: Text-to-speech event handling

## 📲 Installation

1. Clone the repository:
```bash
git clone https://github.com/yourusername/LightNovelReader.git
```

2. Open the project in Android Studio

3. Build and run on your device or emulator

## 🚀 Usage

### Reading a Novel
1. Enter or paste a novel chapter URL
2. Tap the play button to start reading
3. Use the playback bar, expanded notification, lock-screen controls, or headphone/car NEXT and PREVIOUS buttons to skip 30 seconds backward or forward within the current chapter
4. Use navigation buttons for previous/next chapters

### Managing Your Library
1. Access your saved novels from the menu
2. Long-press any novel for quick actions
3. Organize novels by reading status

### Customizing Filters
1. Open Settings from the overflow menu
2. Add blocked strings to filter unwanted content
3. Manage website synonyms for consistent parsing

## 🔧 Development

### Adding a New Parser
1. Extend the `WebParser` base class
2. Implement required methods:
   - `getNovelName()`
   - `getNextLink()`
   - `getPreviousLink()`
   - `getCleanedHTML()`
3. Register the parser in `URLHandler`

### Project Structure
```
app/
├── src/main/java/com/jeannius/lightnovelreader/
│   ├── MainActivity.java
│   ├── webparser/
│   │   ├── WebParser.java
│   │   └── [Site-specific parsers]
│   ├── DialogFragment/
│   │   └── [UI dialogs]
│   └── Interface/
│       └── [Listener interfaces]
└── src/main/res/
    ├── layout/
    ├── menu/
    └── values/
```

## 🤝 Contributing

Contributions are welcome! Please:
1. Fork the repository
2. Create a feature branch
3. Commit your changes
4. Push to the branch
5. Create a Pull Request

## 📄 License

This project is licensed under the MIT License - see the LICENSE file for details.

## 🙏 Acknowledgments

- Thanks to all contributors and users
- Special thanks to the light novel community
- [@Voice Aloud Reader](https://play.google.com/store/apps/details?id=com.hyperionics.avar) for TTS integration inspiration

## 📞 Support

For issues, questions, or suggestions:
- Open an issue on GitHub
- Contact the maintainers

---

**Note**: This app is for personal use only. Please respect the copyright and terms of service of the websites you access.

## Temporary server2 unit-test route

The complete `:app:testDebugUnitTest` suite can be run from a clean committed
checkout through the shared server2 Docker runner using the root
`.server2-docker-runner.json` declaration. The route is temporary and does not
change app behavior, dependencies, toolchains, or the shared runner. Do not
build or run this image on a laptop. The image build may use the network to
download pinned inputs and prefetch Gradle dependencies, but its guarded
prefetch task rejects any Gradle `Test` task. Actual test execution happens
only in the runner's network-disabled container, so tests cannot reach the
live backend at `http://10.0.100.1:8880` or a database.

See the root [AGENTS.md](AGENTS.md#tests-and-builds-server2) for where builds
and tests may run, the server2 command, and the recovery procedure.

The runner keeps its fixed controls: read-only image root, no network, 1 GiB
`noexec` `/tmp`, 64 MiB shared memory, four CPUs, 8 GiB memory, 512 pids, and a
30-minute test deadline. The test entry copies source and writable Gradle
state to `/tmp`, leaves executables and native libraries on the image root,
uses offline Gradle with strict dependency verification, and records `/tmp`
capacity plus initial, peak, and final use and remaining space. The runner also
requires 20 GiB free disk at admission and aborts below 10 GiB; each acceptance
run records fresh server2 filesystem and Docker-root measurements.

Overlord acceptance run `d4a0eeaf-ef3a-44a8-b944-ad4d0ca2f0c4` passed from a
clean checkout of commit `3726b3e7b109e2e7ff01eb4c5bb24b1113733d83`, the final
runtime tree. The full `:app:testDebugUnitTest` task reported and executed all
235 non-skipped tests with an empty exclusion inventory. In the
network-disabled test container, `/tmp` started empty, peaked at 836,272,128
bytes used, and retained 237,469,696 bytes on its 1 GiB capacity. The runner's
10-second Docker-root sampler in `result.json` reported a 25,052,487,680-byte
minimum. The separate retained `disk-samples.txt` series bottoms out at
25,562,009,600 bytes; both readings stayed above the 10 GiB abort floor.
Cleanup completed and the image ID set was unchanged. See the
[acceptance evidence](openspec/changes/archive/2026-12-05-server2-docker-test-route/evidence/server2-acceptance-run-3/summary.md)
for the measured details and source records.

The checked inputs are:

- Python base image `docker.io/library/python:3.12-slim-bookworm`, manifest
  SHA-256 `1475c4f5b6bcb7d35e57661d6f5d7429ec4041275633c15f2b49350ac898276d`.
- JDK base image `docker.io/library/eclipse-temurin:17-jdk-jammy`, manifest
  SHA-256 `67c4f7e95133c2013ad8cd5de9c833afa970c70fa158fac500c8130054d75553`.
- Android command-line tools archive
  `commandlinetools-linux-15859902_latest.zip`, SHA-256
  `4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583`, with
  the extracted package path and revision checked as `cmdline-tools;22.0` / `22.0`.
- Android SDK packages `platforms;android-36` and `build-tools;36.0.0`, installed
  by exact package path on stable channel 0.
- Gradle `9.3.1`, from `gradle-9.3.1-bin.zip`, SHA-256
  `b266d5ff6b90eada6dc3b20cb090e3731302e553a27c5d3e4df1f0d76beaff06`.
- Maven and Gradle plugin artifacts, checked against the route-only SHA-256
  manifest assembled from ordered text parts in
  `scripts/server2-verification-metadata/` in strict mode. The current parts
  concatenate to SHA-256
  `345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312`.

The Android SDK repository metadata and SDK package payloads are not
individually pinned by digest. They are fetched from Google's SDK repository
over TLS, with exact SDK package paths and versions checked after installation.
The only accepted SDK license is `android-sdk-license` with token
`24333f8a63b6825ea9c5514f83c2829b004d1fee`; package installation fails if it
requires another license.

Gradle only discovers verification metadata at its default
`gradle/verification-metadata.xml` path. This repository keeps the route
parts under `scripts/server2-verification-metadata/`, so ordinary laptop
builds and Android Studio sync do not load them. One shared helper validates
and assembles the ordered parts; the image bootstrap stages those exact bytes
at Gradle's default path, and the test entry independently checks the staged
bytes against the parts. Both image prefetch and the test task use
`--dependency-verification=strict`. Headless checks cannot prove Android
Studio sync; if sync reports a verification failure, check for an accidental
default-path metadata file and review the Sync dependency report.

To generate or refresh the route manifest after changing dependencies, use a
disposable checkout outside this working tree. For a refresh, assemble the
current parts at Gradle's default path in that checkout so prior entries are
preserved. For initial generation, leave the default path absent and let
Gradle create it. Then run the guarded prefetch metadata generation command
with a fresh Gradle user home. This command writes candidate checksums; the
image prefetch and offline test path still require strict verification.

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

Review every generated component identity and SHA-256 value against its
intended repository and version. Split only at line boundaries with the shared
helper, then prove that reassembly is byte-identical to the generated XML
before replacing the committed parts:

```bash
set -eu
candidate_parts=scripts/server2-verification-metadata-candidate
test ! -e "$candidate_parts"
python3 scripts/server2_verification_metadata.py split \
  --input gradle/verification-metadata.xml --parts-dir "$candidate_parts"
candidate_tmp="$(mktemp -d)"
python3 scripts/server2_verification_metadata.py assemble \
  --parts-dir "$candidate_parts" --output "$candidate_tmp/assembled.xml"
cmp gradle/verification-metadata.xml "$candidate_tmp/assembled.xml"
sha256sum gradle/verification-metadata.xml "$candidate_tmp/assembled.xml"
rm -r "$candidate_tmp"
if [ -e scripts/server2-verification-metadata ]; then
  rm -r scripts/server2-verification-metadata
fi
mv "$candidate_parts" scripts/server2-verification-metadata
rm gradle/verification-metadata.xml
test ! -e gradle/verification-metadata.xml
```

Use one to three regular, non-empty `part-NN.xml` files of at most 180,000
bytes each; the helper rejects gaps, symlinks, empty parts, and any other
directory entry.
Never run this generation command in the normal checkout or leave the
temporary default-path file there.

The current minimum is 376 executed, non-skipped test cases: the reviewed
inventory contains 376 `@Test` declarations in 35 Java/Kotlin test files. The
entry script checks both Gradle XML results and that source inventory. When a
test is added, raise the committed floor to the new reviewed inventory count
in the same change; never lower it or use exclusions to pass. The root
`server2-test-exclusions.json` is empty, and the result-gate negative control
is `python3 tests/test_server2_result_gate.py`.

This route retires when Janus task `6b1357eec6eaa4e3d43c2039` (which supersedes
`6b1320f35729529b263b0ba7`) has Janus run the
suite and removes the temporary Docker route.

# Remote debug APK declaration

The repository includes the named `assemble-debug` Docker VM builder pair at
`docker-vm-builder/declarations/assemble-debug/`. It builds the debug variant
offline with strict Gradle dependency verification and returns
`app-debug.apk`. Android SDK archives are fetched only during the networked
image build and checked against the committed size, SHA-256, and SHA-1 pins in
`scripts/android-sdk-pins.json` before extraction. The pin file records the
Google repository index URL, its 2026-12-07 read date, and index SHA-256 as
provenance; builds do not fetch the changing index.

To regenerate dependency verification metadata after dependency changes, the
Overlord builds `Dockerfile.assemble-generate` on server2 and runs
`scripts/assemble_metadata_entry.py`. The script emits a gzip+base64 payload
between `ASSEMBLE_METADATA_BEGIN` and `ASSEMBLE_METADATA_END`; decode it,
verify the printed byte count and SHA-256, and split the XML into bounded parts
with `scripts/server2_verification_metadata.py split` into the shared
`scripts/server2-verification-metadata/` parts. The Overlord generated the
assemble metadata on server2 on 2026-12-07 (run
`72e347a0-4ea0-4420-88f7-5b88323b7733`): the XML was 334870 bytes with SHA-256
`345451e6df09831905a0ec8801b56c6bcba57f75b50753fb81dfe8c76d3b4312` and
matched the existing shared parts byte for byte, so no metadata parts changed.
The initial strict offline `assemble-debug` declaration on server2
(2026-12-07, run `94b75476-305e-4741-aaa4-046371d11fb0`) passed but peaked at
1053306880 of 1073741824 `/tmp` bytes, leaving 20434944 bytes free. The
assemble image now seeds the read-only Gradle 9.3.1 dependency transform cache
using the same offline strict-verification assemble command; the entry links
those prepared workspaces into the runtime cache. On the measured run
`af327050-d68e-48ff-9d8c-970b902f0f96` (commit `0a2f086`), `/tmp` peaked at
214298624 bytes, leaving 859443200 bytes free with the APK copy included. All
3145 seeded workspaces were linked, and 107 new workspaces used 876544 bytes;
840261632 bytes of seeded transforms stayed out of `/tmp`. The APK was
30205741 bytes, the same size as unseeded run
`4465b61a-1aa4-4d91-9750-df4c1c4887cf` (hashes differed). The
prepared transforms remain in the image, making it about 840 MB larger by
that measure; image size was not measured directly. The Janus builder is not
installed, so nothing has run on it.

The isolated Docker VM builder that would execute the declaration is not
installed yet. The APK is debug-signed with a throwaway key generated per run,
so it is intended for a clean install or laptop re-signing. Installing it over
the laptop-signed app is expected to require uninstalling the existing app;
that behavior is unverified.

# Janus emulator migration declaration

The named `emulator-migration` declaration pair is at
`docker-vm-builder/declarations/emulator-migration/`. It builds the app and
instrumentation APKs, runs `DatabaseMigrationTest` on Android 35, and writes
`build/test-results/docker-vm-builder-executed-count.json` with the number of
instrumentation tests actually executed. This declaration runs only on
Janus/server2, never on the laptop.

The pair also commits `test-declaration.json` and `test-inventory.json`, and
writes `build/test-results/janus-emulator-migration.json` in `janus-json-v1`
format. Janus can return a pass verdict only when the declaration, canonical
inventory, and finished result file are present and agree.
