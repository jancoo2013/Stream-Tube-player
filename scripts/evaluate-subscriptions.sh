#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT
javac --release 17 -encoding UTF-8 -d "$classes" \
  android/app/src/main/java/com/jancoo2013/extractorlab/SubscriptionSchedule.java \
  scripts/evaluation/SubscriptionEvaluation.java
java -cp "$classes" com.jancoo2013.extractorlab.SubscriptionEvaluation
