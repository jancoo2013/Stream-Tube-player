#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
output="$(realpath -m "${1:-$root/android/app/build/reports/rec03b}")"
: "${EXTRACTOR_REPO:?Set EXTRACTOR_REPO to the verified NewPipeExtractor Maven publication}"
export REC03B_BENCHMARK_DIR="$output"
export REC03B_BENCHMARK_SPLIT="${2:-all}"
mkdir -p "$output"
cd "$root/android"
"${GRADLE_EXECUTABLE:-./gradlew}" --no-daemon --dependency-verification strict \
    -PextractorLabRepo="$EXTRACTOR_REPO" -x :app:verifyRustInputs \
    :app:testDebugUnitTest --tests 'com.jancoo2013.extractorlab.SemanticDiscoveryBenchmark' --rerun
