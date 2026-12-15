#!/usr/bin/env bash
set -euo pipefail
EV=/opt/evidence
mkdir -p "$EV"
date -u +%FT%TZ > "$EV/build-start.txt"

CMDTOOLS_URL=https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip
CMDTOOLS_SHA256=4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583
SDK_LICENSE_HASH=24333f8a63b6825ea9c5514f83c2829b004d1fee

wget -q -O /tmp/cmdtools.zip "$CMDTOOLS_URL"
echo "$CMDTOOLS_SHA256  /tmp/cmdtools.zip" | sha256sum -c - | tee "$EV/cmdline-tools-sha256-check.txt"
printf '%s\n' "$CMDTOOLS_URL" > "$EV/cmdline-tools-url.txt"
mkdir -p "$ANDROID_HOME/cmdline-tools"
unzip -q /tmp/cmdtools.zip -d "$ANDROID_HOME/cmdline-tools"
mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
rm -f /tmp/cmdtools.zip
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"

set +o pipefail
yes | sdkmanager --licenses > "$EV/sdk-licenses.txt" 2>&1
set -o pipefail
grep -qx "$SDK_LICENSE_HASH" "$ANDROID_HOME/licenses/android-sdk-license"

sdkmanager --verbose "platform-tools" "platforms;android-36" "build-tools;36.0.0" "emulator" \
  "system-images;android-35;google_apis;x86_64" > "$EV/sdk-install.txt" 2>&1 || { tr '\r' '\n' < "$EV/sdk-install.txt" | tail -n 8 | cut -c1-160; exit 1; }
sdkmanager --list_installed > "$EV/sdk-installed.txt" 2>&1

python3 - "$EV/sdk-installed.txt" <<'PY'
import sys
expected = {
    "platform-tools": "37.0.3",
    "platforms;android-36": "2",
    "build-tools;36.0.0": "36.0.0",
    "emulator": "37.3.10",
    "system-images;android-35;google_apis;x86_64": "9",
}
seen = {}
for line in open(sys.argv[1], encoding="utf-8"):
    parts = [part.strip() for part in line.split("|")]
    if len(parts) >= 3 and parts[0] in expected:
        seen[parts[0]] = parts[1]
if seen != expected:
    print("SDK_VERSION_MISMATCH expected", expected, "seen", seen)
    raise SystemExit(1)
print("SDK_VERSIONS_PINNED_OK", seen)
PY

python3 - <<'PY'
import sys
from pathlib import Path
sys.path.insert(0, "/work/scripts")
from server2_verification_metadata import assemble_parts
data = assemble_parts(Path("/work/scripts/server2-verification-metadata"))
Path("/work/gradle/verification-metadata.xml").write_bytes(data)
print("GRADLE_VERIFICATION_METADATA_BYTES", len(data))
PY

cd /work
build_start=$(date +%s)
./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest > "$EV/gradle-build.log" 2>&1 || {
  tr '\r' '\n' < "$EV/gradle-build.log" | tail -n 25 | cut -c1-180
  exit 1
}
echo "gradle_build_seconds=$(( $(date +%s) - build_start ))" > "$EV/gradle-build-seconds.txt"
test -s /work/app/build/outputs/apk/debug/app-debug.apk
test -s /work/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
sha256sum /work/app/build/outputs/apk/debug/app-debug.apk \
  /work/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk > "$EV/apk-sha256.txt"

( cd "$GRADLE_USER_HOME/caches/modules-2/files-2.1" \
  && find . -type f | LC_ALL=C sort | xargs sha256sum ) > "$EV/gradle-artifacts.sha256"
dpkg-query -W -f='${Package}=${Version}\n' | LC_ALL=C sort > "$EV/apt-packages.txt"
cat /etc/os-release > "$EV/os-release.txt"
java -version > "$EV/java-version.txt" 2>&1
rm -rf "$GRADLE_USER_HOME" /root/.gradle /work/.gradle
date -u +%FT%TZ > "$EV/build-end.txt"
