#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
output="$(realpath -m "${1:-$root/android/app/build/reports/rec05b}")"
: "${EXTRACTOR_REPO:?Set EXTRACTOR_REPO to the verified NewPipeExtractor Maven publication}"
mkdir -p "$output"
export REC05B_BENCHMARK_DIR="$output"
cd "$root/android"
"${GRADLE_EXECUTABLE:-./gradlew}" --no-daemon --dependency-verification strict \
    -PextractorLabRepo="$EXTRACTOR_REPO" -x :app:verifyRustInputs \
    :app:testDebugUnitTest --tests 'com.jancoo2013.extractorlab.AdaptiveRankingBenchmark' --rerun
test -s "$output/quality.csv"
test -s "$output/predictions.csv"
test -s "$output/performance.csv"
python3 - "$output" <<'PY'
import csv, statistics, sys
from pathlib import Path
root = Path(sys.argv[1])
with (root/'quality.csv').open() as f:
    rows = list(csv.DictReader(f))
assert len(rows) == 2*12*3*8*5, len(rows)
assert all(float(r['violations']) == 0 for r in rows)
print("Held-out mean metrics (all scenarios and rounds):")
for method in sorted({r['method'] for r in rows}):
    group = [r for r in rows if r['split']=='held-out' and r['method']==method]
    print(method, ' '.join(f"{k}={statistics.mean(float(r[k]) for r in group):.4f}" for k in
        ['precision10','precision20','recall20','ndcg10','ndcg20','relevantNovelVideos','relevantNovelChannels','topics','channels','nearDuplicateRate','repeatedExposureRate','violations']))
with (root/'performance.csv').open() as f:
    perf = list(csv.DictReader(f))
for n in ['100','320','1200']:
    for phase in ['initial','incremental']:
        group = [r for r in perf if r['pool']==n and r['phase']==phase]
        lat = [float(r['latencyMs']) for r in group]
        print(f"pool={n} phase={phase} medianMs={statistics.median(lat):.3f} maxMs={max(lat):.3f} maxObservedHeapDeltaBytes={max(int(r['heapDeltaBytes']) for r in group)}")
PY
