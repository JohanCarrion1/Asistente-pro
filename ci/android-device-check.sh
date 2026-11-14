#!/usr/bin/env bash
set -euo pipefail
device_api=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
report="app/build/android-verification/api-$device_api"
mkdir -p "$report"
adb shell getprop ro.build.version.release > "$report/android-version.txt"
if [[ "$device_api" -ge 37 ]]; then
  adb shell cmd audio set-enable-hardening throw > "$report/android17-audio-hardening.txt"
fi
record_job=""
stop_recording() {
  if [[ -n "$record_job" ]]; then
    adb shell pkill -INT screenrecord || true
    wait "$record_job" || true
    record_job=""
    adb pull /sdcard/xylon-circuit.mp4 "$report/circuit-motion.mp4" || true
  fi
}
collect_evidence() {
  stop_recording
  adb logcat -d -b crash > "$report/crash-log.txt"
  adb logcat -d -s VoiceInteractionManagerService VoiceInteractionService VoiceInteractionSession ActivityTaskManager WindowManager > "$report/assistant-system-log.txt"
  adb shell dumpsys voiceinteraction > "$report/assistant-service-state.txt"
  adb pull /sdcard/Pictures/AsistenteProVerification "$report/screenshots" || true
}
trap collect_evidence EXIT
if [[ -f "$RUNNER_TEMP/asistente-v2/app-debug.apk" ]]; then
  adb install --no-streaming "$RUNNER_TEMP/asistente-v2/app-debug.apk" | tee "$report/install-previous.txt"
fi
if [[ -f "$RUNNER_TEMP/asistente-v3/AsistentePro-Nativo-3.0.1.apk" ]]; then
  adb install --no-streaming -r "$RUNNER_TEMP/asistente-v3/AsistentePro-Nativo-3.0.1.apk" | tee "$report/install-version-3.txt"
fi
adb install --no-streaming -r "$RUNNER_TEMP/xylon-v4/Xylon-4.0.0.apk" | tee "$report/install-version-4.txt"
adb install --no-streaming -r "$RUNNER_TEMP/xylon-v41/Xylon-4.1.0.apk" | tee "$report/install-version-4.1.txt"
adb install --no-streaming -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | tee "$report/install-test-runner.txt"
# Seed through the installed 4.1 engine/store before replacing the APK.
adb shell am instrument -w -r -e class 'org.asistentepro.asistentepro.CredentialRestartTest#seed' app.asistentepro.android.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/credentials-before-upgrade.txt"
grep -Eq '^OK \(1 test\)' "$report/credentials-before-upgrade.txt"
adb shell df -h /data | tee "$report/device-storage.txt"
adb install --no-streaming -r verification-app/build/outputs/apk/debug/verification-app-debug.apk | tee "$report/install-test-fixture.txt"
# Google images may already contain the real YouTube. Keep this test deterministic
# by disabling that preinstalled package only inside this disposable CI emulator.
if adb shell pm list packages com.google.android.youtube | grep -q 'com.google.android.youtube'; then
  adb shell pm disable-user --user 0 com.google.android.youtube | tee "$report/disable-preinstalled-youtube.txt"
fi
adb install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk | tee "$report/install-native.txt"
adb shell am instrument -w -r -e class 'org.asistentepro.asistentepro.CredentialRestartTest#verifyAfterProcessDeath' app.asistentepro.android.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/credentials-after-upgrade.txt"
grep -Eq '^OK \(1 test\)' "$report/credentials-after-upgrade.txt"
adb install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk | tee "$report/update-native.txt"
adb shell am start -W -n app.asistentepro.android/org.asistentepro.asistentepro.MainActivity | tee "$report/start-native.txt"
adb shell pidof app.asistentepro.android | tee "$report/process.txt"
adb shell pm list packages | grep -F 'asistentepro' | tee "$report/packages-coexist.txt"
sha256sum app/build/outputs/apk/debug/app-debug.apk > "$report/tested-apk.sha256"
adb shell am instrument -w -r -e class org.asistentepro.asistentepro.InstalledAppTest app.asistentepro.android.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/instrumentation.txt"
grep -Eq '^OK \(11 tests\)' "$report/instrumentation.txt"
# The circuit has its own short recording and functional test outside the app.
adb shell screenrecord --bit-rate 1500000 --time-limit 45 /sdcard/xylon-circuit.mp4 > "$report/circuit-video-log.txt" 2>&1 &
record_job=$!
adb shell am instrument -w -r -e class org.asistentepro.asistentepro.CircuitOverlayTest app.asistentepro.android.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/circuit-instrumentation.txt"
grep -Eq '^OK \(1 test\)' "$report/circuit-instrumentation.txt"
stop_recording
test -s "$report/circuit-motion.mp4"
# Prove encrypted keys survive real target-process death, not only a UI refresh.
adb shell am instrument -w -r -e class 'org.asistentepro.asistentepro.CredentialRestartTest#seed' app.asistentepro.android.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/credentials-before-process-death.txt"
grep -Eq '^OK \(1 test\)' "$report/credentials-before-process-death.txt"
adb shell am force-stop app.asistentepro.android
adb shell am instrument -w -r -e class 'org.asistentepro.asistentepro.CredentialRestartTest#verifyAfterProcessDeath' app.asistentepro.android.test/androidx.test.runner.AndroidJUnitRunner | tee "$report/credentials-after-process-death.txt"
grep -Eq '^OK \(1 test\)' "$report/credentials-after-process-death.txt"
