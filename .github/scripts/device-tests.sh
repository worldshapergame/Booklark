#!/usr/bin/env bash
# Runs the on-device tests on the emulator that android-emulator-runner started.
#
# The device's log and the runner's memory are written to files all through the run, so a test that takes the
# emulator down (the device vanishes, and adb then has nothing left to ask) still leaves a trace. Failures are
# also printed to the job's log, since artifacts can't always be fetched.
set -u
out=app/build/device-logs
mkdir -p "$out"

adb logcat -c || true
adb logcat -v threadtime > "$out/logcat.txt" 2>&1 &
logcat=$!
(
  while true; do
    echo "$(date -u +%T) $(free -m | awk '/^Mem:/ { print "used " $3 " MB, available " $7 " MB of " $2 }')"
    sleep 10
  done
) > "$out/memory.txt" 2>&1 &
memory=$!

gradle --no-daemon :app:connectedDebugAndroidTest
status=$?

kill "$logcat" "$memory" 2>/dev/null || true
if [ "$status" -ne 0 ]; then
  find app/build/outputs/androidTest-results -name '*.xml' -exec cat {} \;
  echo "--- the device's log, last lines that matter"
  grep -E " [EF] |AndroidRuntime|DEBUG|System.out|booklark|lowmemorykiller|am_kill|am_crash|Watchdog" "$out/logcat.txt" | tail -n 300
  echo "--- the device's log, last lines of all"
  tail -n 60 "$out/logcat.txt"
  echo "--- the runner's memory"
  tail -n 30 "$out/memory.txt"
  echo "--- the runner's kernel, on processes it killed"
  sudo dmesg 2>/dev/null | grep -iE "out of memory|killed process|oom" | tail -n 20 || true
fi
exit "$status"
