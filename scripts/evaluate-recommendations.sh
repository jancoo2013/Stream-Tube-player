#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT
src=android/app/src/main/java/com/jancoo2013/extractorlab
java -m jdk.compiler/com.sun.tools.javac.Main -d "$classes" "$src/RecommendationModel.java" "$src/ViewingMeter.java" scripts/evaluation/RecommendationEvaluation.java
java -cp "$classes" com.jancoo2013.extractorlab.RecommendationEvaluation
