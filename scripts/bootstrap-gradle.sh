#!/usr/bin/env bash
set -euo pipefail

# Generate the genuine Gradle wrapper in an isolated minimal build.
# Published SHA-256 values: https://gradle.org/release-checksums/ (Gradle 8.14.8).
readonly version=8.14.8
readonly distribution_sha=94da89692fc3ca6d2d0ce6bb48548762ea0f1897ba444286f5c7f3759c7af651
readonly wrapper_sha=ad16bca46cb71bb5887c546860d93992aeee35c1fdaf4a242b0a612375d937e0
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

curl --fail --show-error --silent --location --retry 3 --proto '=https' --proto-redir '=https' \
  "https://services.gradle.org/distributions/gradle-$version-bin.zip" -o "$tmp/gradle.zip"
printf '%s  %s\n' "$distribution_sha" "$tmp/gradle.zip" | sha256sum -c -
unzip -q "$tmp/gradle.zip" -d "$tmp"
mkdir -p "$tmp/bootstrap"
printf 'rootProject.name = "wrapper-bootstrap"\n' > "$tmp/bootstrap/settings.gradle"
"$tmp/gradle-$version/bin/gradle" --no-daemon -p "$tmp/bootstrap" wrapper \
  --gradle-version "$version" --distribution-type bin --gradle-distribution-sha256-sum "$distribution_sha"
printf '%s  %s\n' "$wrapper_sha" "$tmp/bootstrap/gradle/wrapper/gradle-wrapper.jar" | sha256sum -c -
grep -Fx "distributionSha256Sum=$distribution_sha" "$tmp/bootstrap/gradle/wrapper/gradle-wrapper.properties"
mkdir -p "$root/android/gradle/wrapper"
cp "$tmp/bootstrap/gradle/wrapper/"* "$root/android/gradle/wrapper/"
cp "$tmp/bootstrap/gradlew" "$tmp/bootstrap/gradlew.bat" "$root/android/"
chmod +x "$root/android/gradlew"
