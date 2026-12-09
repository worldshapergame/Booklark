#!/usr/bin/env bash
# Runs the on-device tests on the emulator that android-emulator-runner started.
#
# The device's log and the runner's memory are written to files all through the run, so a test that takes the
# emulator down (the device vanishes, and adb then has nothing left to ask) still leaves a trace. Failures are
# also printed to the job's log, since artifacts can't always be fetched.
#
# The tests run in five goes, each in a fresh app process: everything that only reads, writes and draws; then the
# speaker on its own; then reading aloud with the app on screen; then scanning (the camera, and text recognition,
# which holds a good deal of memory while it reads); then translating (a model downloaded and run, which does too). Reading aloud passes in a process of its own, but
# twice took the whole emulator down (its host process died, nothing left in the device's log) when it ran after
# the other twenty-odd tests in the same process: an emulator fault, which this keeps clear of. The first go's
# results stand whatever happens after.
set -u
# nothing here reads from the terminal: a command that tries gets an empty input instead of waiting for ever
exec < /dev/null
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

loud=com.brainiac.booklark.SpeakerTest,com.brainiac.booklark.NarratorTest,com.brainiac.booklark.ScanTest,com.brainiac.booklark.TranslateTest
status=0
failed() {
  echo "=== $1 failed"
  find app/build/outputs/androidTest-results -name '*.xml' -exec cat {} \;
  echo "--- what the test task left"
  find app/build/outputs/androidTest-results -type f -printf '%s %p\n' | head -n 40
  find app/build/outputs/androidTest-results -type f \( -name '*.log' -o -name '*.txt' \) -size -200k -exec sh -c 'echo "--- $1"; tail -n 80 "$1"' _ {} \;
  echo "--- the test runner's own lines"
  grep -E "TestRunner|AndroidJUnitRunner|MonitoringInstr|TestRequestBuilder|ClassPathScanner|AndroidRuntime" "$out/logcat.txt" | tail -n 200
  echo "--- the device's log from the last test's start"
  from=$(grep -n "TestRunner: started:" "$out/logcat.txt" | tail -n 1 | cut -d: -f1)
  tail -n +"${from:-1}" "$out/logcat.txt" | grep -vE " V (WindowManager|WindowManagerShell)" | head -n 300
  # and how it ended: the last thing the device said (before a crash, or before the emulator went away)
  echo "--- the device's log, its last lines"
  tail -n +"${from:-1}" "$out/logcat.txt" | grep -vE " V (WindowManager|WindowManagerShell)|ConstraintSet|MediaControlGatt" | tail -n 300
  echo "--- the device's log, errors before that"
  grep -E " [EF] |AndroidRuntime|lowmemorykiller|am_kill|am_crash|Watchdog" "$out/logcat.txt" | tail -n 100
}
here() { [ "$(timeout 15 adb get-state 2>/dev/null)" = device ]; }
# the build the tests run on: the job asks for the release build, as R8 leaves it
build=${ORG_GRADLE_PROJECT_booklarkTestBuildType:-debug}
# what a go ran, from its JUnit report. Gradle has said a go passed when it ran no test at all, and when its one
# result was a failure (a suite "android-test", time 0): a go counts as failed unless tests ran and none failed
counted() {
  local xml tests=0 bad=0 head
  # the report's name has spaces in it ("TEST-test(AVD) - 16.xml")
  while IFS= read -r -d '' xml; do
    while IFS= read -r head; do
      echo "    $head"
      tests=$((tests + $(attr tests "$head")))
      bad=$((bad + $(attr failures "$head") + $(attr errors "$head")))
    done < <(grep -o '<testsuite [^>]*>' "$xml")
  done < <(find app/build/outputs/androidTest-results -name '*.xml' -print0 2>/dev/null)
  echo "    $tests tests ran, $bad failed"
  [ "$tests" -gt 0 ] && [ "$bad" -eq 0 ]
}
attr() { local n; n=$(echo "$2" | grep -o " $1=\"[0-9]*\"" | grep -o '[0-9]*' | head -n 1); echo "${n:-0}"; }
run() {
  local name=$1; shift
  echo "=== $name"
  rm -rf app/build/outputs/androidTest-results
  if ! gradle --no-daemon ":app:connected${build^}AndroidTest" "$@"; then
    failed "$name"
    status=1
  elif ! counted; then
    failed "$name (no test ran, or the runner failed)"
    status=1
  fi
}

run "the quiet tests" -Pandroid.testInstrumentationRunnerArguments.notClass=$loud
if here; then run "the speaker" -Pandroid.testInstrumentationRunnerArguments.class=com.brainiac.booklark.SpeakerTest; fi
if here; then run "reading aloud" -Pandroid.testInstrumentationRunnerArguments.class=com.brainiac.booklark.NarratorTest; fi
if here; then run "scanning" -Pandroid.testInstrumentationRunnerArguments.class=com.brainiac.booklark.ScanTest; fi
if here; then run "translating" -Pandroid.testInstrumentationRunnerArguments.class=com.brainiac.booklark.TranslateTest; fi
if ! here; then
  echo "=== the emulator has gone"
  status=1
fi

kill "$logcat" "$memory" 2>/dev/null || true
if [ "$status" -ne 0 ]; then
  echo "--- the runner's memory"
  tail -n 30 "$out/memory.txt"
  echo "--- the runner's kernel, on processes that crashed or were killed"
  sudo dmesg 2>/dev/null | grep -iE "segfault|general protection|traps:|out of memory|killed process|oom" | tail -n 20 || true
  echo "--- the emulator's crash reports"
  ls -laR /tmp/android-runner 2>/dev/null | tail -n 30 || true
fi
exit "$status"
