#!/usr/bin/env bash
set -euo pipefail

unset VIDEOPLAYER_TEST_EMULATOR

# This runner is disposable. Use only a dedicated AVD and never a connected handset.
if [[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ARCH:-}" == X64 && -c /dev/kvm ]]; then
  # Both APKs and the verification reports are complete. Reclaim only this run's inputs.
  rm -rf -- "$RUNNER_TEMP/newpipe-source" \
    "$GRADLE_USER_HOME/caches/8.14.8" "$GRADLE_USER_HOME/caches/9.9.2" \
    "$RUNNER_TEMP/gradle-9.9.2" "$RUNNER_TEMP/gradle-9.9.2-bin.zip" \
    "$GITHUB_WORKSPACE/rust/android-bridge/target" "$GITHUB_WORKSPACE/rust/core/target"
  sdkmanager --uninstall 'ndk;28.2.13676358'
  df -h "$ANDROID_HOME"
  # Both SDK tools use the shared AVD directory of this fresh runner.
  unset ANDROID_AVD_HOME ANDROID_EMULATOR_HOME ANDROID_USER_HOME ANDROID_SDK_HOME
  image='system-images;android-34;google_apis;x86_64'
  emulator="$ANDROID_HOME/emulator/emulator"
  serial=emulator-5568
  adb="$ANDROID_HOME/platform-tools/adb"
  if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
    sudo chmod a+rw /dev/kvm
  fi
  if sdkmanager --install emulator "$image" &&
      printf 'no\n' | avdmanager create avd --name task020 --package "$image" &&
      "$emulator" -list-avds | grep -Fx task020; then
    "$emulator" -avd task020 -port 5568 -no-window -no-audio -no-boot-anim \
      -no-snapshot -gpu swiftshader_indirect -no-metrics > "$RUNNER_TEMP/task020-emulator.log" 2>&1 &
    emulator_pid=$!
    trap 'kill "$emulator_pid" 2>/dev/null || true' EXIT
    if timeout 150 "$adb" -s "$serial" wait-for-device &&
        timeout 150 bash -c 'until [ "$("$1" -s "$2" shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 2; done' _ "$adb" "$serial"; then
      abi="$("$adb" -s "$serial" shell getprop ro.product.cpu.abilist | tr -d '\r')"
      if [[ ",$abi," == *,arm64-v8a,* ]]; then
        export VIDEOPLAYER_TEST_EMULATOR="$serial"
      else
        echo "Android update test unavailable: emulator ABI list is $abi"
      fi
    else
      echo "Android update test unavailable: the disposable AVD did not boot"
      tail -20 "$RUNNER_TEMP/task020-emulator.log"
    fi
  else
    echo 'Android update test unavailable: the emulator SDK or image could not be installed'
  fi
else
  echo 'Android update test unavailable: no KVM-capable hosted x64 runner'
fi

python3 scripts/test-apk-signing.py "$@"
