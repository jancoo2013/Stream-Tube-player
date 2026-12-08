#!/usr/bin/env bash
set -euo pipefail

# Linux Android SDK Build-Tools 35.0.0 from Google's SDK index (build-tools_r35_linux.zip).
readonly sha=bd3a4966912eb8b30ed0d00b0cda6b6543b949d5ffe00bea54c04c81e1561d88
dir="$(mktemp -d "$RUNNER_TEMP/verified-build-tools.XXXXXX")"
archive="$dir/build-tools.zip"
curl --fail --silent --show-error --retry 3 --proto '=https' \
  https://dl.google.com/android/repository/build-tools_r35_linux.zip -o "$archive"
printf '%s  %s\n' "$sha" "$archive" | sha256sum -c -
unzip -q "$archive" -d "$dir"
mapfile -t launchers < <(find "$dir" -maxdepth 3 -type f -name apksigner)
test "${#launchers[@]}" -eq 1
sdk="$(dirname "${launchers[0]}")"
test -x "$sdk/apksigner"
test -x "$sdk/aapt"
test -x "$sdk/zipalign"
test -x "$JAVA_HOME_17_X64/bin/keytool"
printf '%s\n' "$JAVA_HOME_17_X64/bin" >> "$GITHUB_PATH"
printf 'JAVA_HOME=%s\n' "$JAVA_HOME_17_X64" >> "$GITHUB_ENV"
export JAVA_HOME="$JAVA_HOME_17_X64"
"$sdk/apksigner" version
printf '%s\n' "$sdk" > "$RUNNER_TEMP/release-sdk-path"
