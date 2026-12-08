#!/usr/bin/env bash
# Runs the release APK on an emulator before it's published. R8 removes code it thinks is unused,
# and code reached only by reflection or JNI (ONNX Runtime) or JavaScript (the sheet viewer) breaks
# only when the app runs. This opens the app, imports a short recording through "Open with",
# waits for the whole pipeline (decode → separate → analyze → notate), opens the song and one
# part's sheet music, and fails if the app crashes or a step doesn't finish.
# Usage: smoke-test.sh <apk> <mapping.txt> <test.wav>
set -u

apk=$1
mapping=$2
wav=$3
pkg=io.github.matan1212345.wavtosheet
retrace="$ANDROID_HOME/cmdline-tools/latest/bin/retrace"

fail() {
  local message=$1 details=${2:-}
  echo "::error::$message"
  {
    echo "## Smoke test: $message"
    if [ -n "$details" ]; then
      echo '```'
      tail -n 150 "$details"
      echo '```'
    fi
  } >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
  if [ -n "$details" ]; then cat "$details"; fi
  exit 1
}

# Writes $1 with the original class and method names to decoded.txt.
decode() {
  "$retrace" "$mapping" "$1" > decoded.txt 2>&1 || cp "$1" decoded.txt
}

check_no_crash() {
  adb logcat -d -b crash > crash.txt
  # Java crashes name the process; native crashes (ONNX Runtime) name it between >>> <<<.
  if grep -qE "Process: $pkg|>>> $pkg <<<" crash.txt; then
    decode crash.txt
    fail "wavToSheet crashed $1" decoded.txt
  fi
}

# The system stops apps that use too much memory without a crash report.
check_still_running() {
  if ! adb shell pidof "$pkg" > /dev/null; then
    adb logcat -d -b main,system,crash | grep -iE "$pkg|lowmemorykiller|lmkd|Killing" | tail -n 80 > died.txt
    decode died.txt
    fail "wavToSheet stopped $1 (no crash report: probably out of memory)" decoded.txt
  fi
}

collect_diagnostics() {
  {
    echo "--- Text on the screen ---"
    timeout 30 adb shell uiautomator dump /sdcard/window.xml > /dev/null
    adb shell cat /sdcard/window.xml | grep -oE '(text|content-desc)="[^"]+"' | head -n 80
    echo "--- wavToSheet's log ---"
    adb logcat -d -s wavToSheet:V AndroidRuntime:E | tail -n 200
  } > diagnostics.txt 2>&1
  adb exec-out screencap -p > smoke-test-screen.png 2> /dev/null || true
  decode diagnostics.txt
}

# Waits up to $1 seconds for a log line matching $2.
wait_for_log() {
  local deadline=$((SECONDS + $1))
  while [ "$SECONDS" -lt "$deadline" ]; do
    check_no_crash "$3"
    if adb logcat -d -s wavToSheet:V | grep -qE "$2"; then return 0; fi
    sleep 5
  done
  return 1
}

# Taps the first element whose text matches the regular expression $1.
tap_text() {
  timeout 30 adb shell uiautomator dump /sdcard/window.xml > /dev/null
  local bounds x1 y1 x2 y2
  bounds=$(adb shell cat /sdcard/window.xml | grep -oE "text=\"($1)\"[^>]*bounds=\"[^\"]+\"" | head -n 1 |
    grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]')
  if [ -z "$bounds" ]; then return 1; fi
  read -r x1 y1 x2 y2 <<< "$(echo "$bounds" | tr -c '0-9' ' ')"
  adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
}

# Taps the first element whose content description (an icon button's label) matches $1.
tap_desc() {
  timeout 30 adb shell uiautomator dump /sdcard/window.xml > /dev/null
  local bounds x1 y1 x2 y2
  bounds=$(adb shell cat /sdcard/window.xml | grep -oE "content-desc=\"($1)\"[^>]*bounds=\"[^\"]+\"" | head -n 1 |
    grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]')
  if [ -z "$bounds" ]; then return 1; fi
  read -r x1 y1 x2 y2 <<< "$(echo "$bounds" | tr -c '0-9' ' ')"
  adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
}
adb install -r -g "$apk" || fail "The APK didn't install"
adb logcat -c || true

echo "Opening wavToSheet"
adb shell am start -W -n "$pkg/.MainActivity"
sleep 8
check_no_crash "while opening"
adb shell pidof "$pkg" > /dev/null || fail "wavToSheet isn't running after opening it"

# Imports the recording with "Open with" (am start arguments in "$@") and waits up to 15 minutes
# for the pipeline. Returns 0 when the song is ready, 1 when the app reports an error.
try_import() {
  local how=$1
  shift
  echo "Importing the test recording ($how)"
  adb logcat -c || true
  adb shell am start -W -a android.intent.action.VIEW -t audio/wav "$@" -n "$pkg/.MainActivity"
  local deadline=$((SECONDS + 900)) log
  while [ "$SECONDS" -lt "$deadline" ]; do
    check_no_crash "while processing"
    log=$(adb logcat -d -s wavToSheet:V)
    if echo "$log" | grep -q "Song ready: "; then return 0; fi
    if echo "$log" | grep -q "Processing failed"; then
      echo "$log" | grep -A 3 "Processing failed" | head -n 8
      return 1
    fi
    check_still_running "while processing"
    sleep 5
  done
  collect_diagnostics
  fail "The test recording wasn't processed within 15 minutes" decoded.txt
}

# Apps can't read files that adb puts in another app's folders, so the recording is offered two
# ways: a world-readable file in /data/local/tmp, then a media store entry with a read grant.
adb push "$wav" /data/local/tmp/wts-smoke.wav > /dev/null || fail "Couldn't copy the test recording to the emulator"
adb shell chmod 644 /data/local/tmp/wts-smoke.wav
if ! try_import "a file in /data/local/tmp" -d file:///data/local/tmp/wts-smoke.wav; then
  adb push "$wav" /sdcard/Music/wts-smoke.wav > /dev/null || fail "Couldn't copy the test recording to the emulator"
  # Files pushed by adb aren't indexed by the media store on their own.
  adb shell content call --uri content://media --method scan_file --arg /sdcard/Music/wts-smoke.wav > /dev/null 2>&1 || true
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Music/wts-smoke.wav > /dev/null 2>&1 || true
  sleep 5
  id=$(adb shell content query --uri content://media/external/audio/media --projection _id \
    --where "_display_name=\'wts-smoke.wav\'" | grep -oE '_id=[0-9]+' | head -n 1 | cut -d = -f 2)
  if [ -z "$id" ]; then
    collect_diagnostics
    fail "The test recording isn't in the media store" decoded.txt
  fi
  if ! try_import "media store entry $id" -d "content://media/external/audio/media/$id" --grant-read-uri-permission; then
    collect_diagnostics
    fail "Processing the test recording failed" decoded.txt
  fi
fi
line=$(adb logcat -d -s wavToSheet:V | grep -m 1 "Song ready: ")
echo "$line"
song=$(echo "$line" | grep -oE 'Song ready: [a-z0-9x]+' | cut -d ' ' -f 3)

echo "Opening the song"
adb shell am start -W -n "$pkg/.MainActivity" --es open_song "$song"
sleep 6
check_no_crash "while opening the song"

echo "Opening a part"
if ! tap_text "Bass|Lead and other|Drums|Keys|Guitar|Vocals"; then
  collect_diagnostics
  fail "The song screen shows no parts" decoded.txt
fi
if ! wait_for_log 120 "Sheet rendered: [1-9]" "while drawing the sheet music"; then
  collect_diagnostics
  fail "The sheet music wasn't drawn within 2 minutes" decoded.txt
fi
adb logcat -d -s wavToSheet:V | grep "Sheet rendered"
# The pages are drawn by the emulator's software GPU, which can lag a few seconds behind.
sleep 10
adb exec-out screencap -p > smoke-test-screen.png 2> /dev/null || true

echo "Saving the part as a PDF in Downloads"
if ! tap_desc "Save PDF to Downloads"; then
  collect_diagnostics
  fail "The sheet screen has no Save PDF button" decoded.txt
fi
if ! wait_for_log 120 "PDF (saved|failed)" "while saving the PDF"; then
  collect_diagnostics
  fail "Saving the PDF didn't finish within 2 minutes" decoded.txt
fi
if ! adb logcat -d -s wavToSheet:V | grep "PDF saved: [1-9]"; then
  collect_diagnostics
  fail "The PDF couldn't be saved" decoded.txt
fi
echo "Going to the home screen"
adb shell input keyevent KEYCODE_HOME
sleep 3
check_no_crash "in the background"

summary="Smoke test passed: imported a recording, processed it (${line#*Song ready: }), drew its sheet music, and saved it as a PDF."
echo "$summary"
echo "$summary" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
