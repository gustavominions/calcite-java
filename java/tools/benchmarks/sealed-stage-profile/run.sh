#!/usr/bin/env bash
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
java_root=$(cd "$here/../../.." && pwd)
: "${MAIN:?absolute exact compiled main class directory}"
: "${TESTS:?absolute exact compiled standalone test class directory}"
MAIN=$(realpath "$MAIN"); TESTS=$(realpath "$TESTS")
jdk=${JAVA_HOME:+$JAVA_HOME/bin/}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/src" "$work/overlay" "$work/bench"
cp "$java_root"/src/main/java/calcite/world/{FreshUnstructuredBatch,OverworldBatchHistories,SurfaceTerrain}.java "$work/src"
(
  cd "$work/src"
  sha256sum -c "$here/original-sha256.txt"
  patch --fuzz=0 -p0 < "$here/stage-probe.patch"
)
cp "$here/SealedBenchStages.java" "$work/src"
"${jdk}javac" --release 21 -cp "$MAIN" -d "$work/overlay" "$work/src/"*.java
"${jdk}javac" --release 21 -cp "$MAIN:$TESTS" -d "$work/bench" "$java_root/tools/benchmarks/SealedOwnerTickBench.java"
taskset -c "${BENCH_CPUS:-2,3,4,5}" "${jdk}java" -ea -Dcalcite.bench.width=4 -Xms1g -Xmx1g \
    -XX:ActiveProcessorCount=4 -cp "$work/overlay:$work/bench:$MAIN:$TESTS" \
    calcite.runtime.SealedOwnerTickBench "${1:-controlled}" "${2:-ABB}"
