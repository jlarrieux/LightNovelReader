#!/usr/bin/env bash
set -euo pipefail
export ANDROID_HOME=/opt/android-sdk ANDROID_SDK_ROOT=/opt/android-sdk
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
export HOME=/tmp/home
export ANDROID_USER_HOME=/tmp/home/.android
export ANDROID_AVD_HOME=/tmp/home/.android/avd
export ANDROID_EMULATOR_HOME=/tmp/home/.android
OUT=/tmp/docker-vm-builder-output/build/emu-metrics
COUNT=/tmp/docker-vm-builder-output/build/test-results/docker-vm-builder-executed-count.json
JANUS_RESULT=/tmp/docker-vm-builder-output/build/test-results/janus-emulator-migration.json
mkdir -p "$OUT" "$ANDROID_AVD_HOME" "$(dirname "$COUNT")"
rm -f "$COUNT" "$JANUS_RESULT"
TEST_CLASS='com.jeannius.lightnovelreader.DatabaseMigrationTest#v1ToV4Migration_addsAllColumns'
RUNNER='com.jeannius.lightnovelreader.v2.test/androidx.test.runner.AndroidJUnitRunner'

 test -c /dev/kvm
cp /opt/evidence/*.txt /opt/evidence/*.sha256 "$OUT/" 2>/dev/null || true
cp /opt/evidence/gradle-build.log "$OUT/gradle-build.log"
: > "$OUT/samples.jsonl"
sampler() {
  while true; do
    mem=$(cat /sys/fs/cgroup/memory.current 2>/dev/null || echo 0)
    peak=$(cat /sys/fs/cgroup/memory.peak 2>/dev/null || echo 0)
    cpu=$(awk '/^usage_usec/{print $2}' /sys/fs/cgroup/cpu.stat 2>/dev/null || echo 0)
    pids=$(cat /sys/fs/cgroup/pids.current 2>/dev/null || echo 0)
    tmpused=$(df -B1 -P /tmp | awk 'END{print $3}')
    printf '{"t":%s,"mem_current":%s,"mem_peak":%s,"cpu_usec":%s,"pids":%s,"tmp_used":%s}\n' \
      "$(date +%s)" "$mem" "$peak" "$cpu" "$pids" "$tmpused" >> "$OUT/samples.jsonl"
    sleep 5
  done
}
sampler &
SAMPLER=$!
cleanup() { kill "$SAMPLER" 2>/dev/null || true; adb emu kill >/dev/null 2>&1 || true; }
trap cleanup EXIT

echo no | avdmanager create avd --force -n janus -k "system-images;android-35;google_apis;x86_64" -d pixel_2 > "$OUT/avd-create.log" 2>&1
AVD_CONFIG="$ANDROID_AVD_HOME/janus.avd/config.ini"
sed -i '/^disk.dataPartition.size=/d' "$AVD_CONFIG"
echo "disk.dataPartition.size=2G" >> "$AVD_CONFIG"
echo "AVD_CONFIG_BEGIN"; cat "$AVD_CONFIG"; echo "AVD_CONFIG_END"
df -B1 -P /tmp | sed "s/^/TMP_DF /"
emulator -avd janus -no-window -no-audio -no-snapshot -no-boot-anim -no-metrics -partition-size 2048 -accel on > "$OUT/emulator.log" 2>&1 &
EMU=$!
boot_start=$(date +%s)
while ! adb shell getprop sys.boot_completed 2>/dev/null | grep -q 1; do
  if ! kill -0 "$EMU" 2>/dev/null; then echo EMU_EXITED_BEFORE_BOOT; exit 42; fi
  if [ $(( $(date +%s) - boot_start )) -gt 600 ]; then echo EMU_BOOT_TIMEOUT; exit 43; fi
  sleep 2
done
boot_seconds=$(( $(date +%s) - boot_start ))
echo "EMU_BOOT_SECONDS=$boot_seconds"
adb install -r /work/app/build/outputs/apk/debug/app-debug.apk > "$OUT/adb-install-app.log" 2>&1
adb install -r /work/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk > "$OUT/adb-install-test.log" 2>&1
test_start=$(date +%s)
set +e
adb shell am instrument -w -e class "$TEST_CLASS" "$RUNNER" > "$OUT/am-instrument.log" 2>&1
rc=$?
set -e
test_seconds=$(( $(date +%s) - test_start ))
echo "EMU_TEST_SECONDS=$test_seconds"
tr -d '\r' < "$OUT/am-instrument.log" > "$OUT/am-instrument.clean.log"
python3 /work/scripts/emulator/write_janus_result.py "$OUT/am-instrument.clean.log" "$JANUS_RESULT" "$rc"
set +e
python3 /work/scripts/emulator/write_instrumentation_count.py "$OUT/am-instrument.clean.log" "$COUNT"
parse_rc=$?
set -e
result=NOT_OK
if [ "$parse_rc" -eq 0 ]; then
  count=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["executed_count"])' "$COUNT")
  result="OK ($count tests)"
fi
echo "EMU_RESULT=$result"

python3 - "$OUT" "$boot_seconds" "$test_seconds" "$result" <<'PY'
import json
import sys

out, boot, test, result = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
rows = [json.loads(line) for line in open(out + "/samples.jsonl", encoding="utf-8") if line.strip()]
cpu = [(row["t"], row["cpu_usec"]) for row in rows]
peak_cpu_pct = 0.0
for (t0, c0), (t1, c1) in zip(cpu, cpu[1:]):
    if t1 > t0:
        peak_cpu_pct = max(peak_cpu_pct, (c1 - c0) / 1e6 / (t1 - t0) * 100)
doc = {
    "boot_seconds": boot, "test_seconds": test, "result": result,
    "samples": len(rows),
    "max_mem_current_bytes": max((row["mem_current"] for row in rows), default=0),
    "max_mem_peak_bytes": max((row["mem_peak"] for row in rows), default=0),
    "max_sampled_cpu_percent": round(peak_cpu_pct, 1),
    "max_pids": max((row["pids"] for row in rows), default=0),
    "max_tmp_used_bytes": max((row["tmp_used"] for row in rows), default=0),
}
with open(out + "/metrics.json", "w", encoding="utf-8") as output:
    json.dump(doc, output, indent=2)
    output.write("\n")
print("EMU_METRICS", json.dumps(doc))
PY
[ "$rc" -eq 0 ] && [ "$parse_rc" -eq 0 ] && [ "$count" -gt 0 ]
