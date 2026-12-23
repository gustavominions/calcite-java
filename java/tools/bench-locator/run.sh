#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/../.."
build=${1:-target/jdk-build}
if [ ! -d "$build/classes" ]; then
  echo "compile java first; pass its build directory as the first argument" >&2
  exit 2
fi
j=${JAVA_HOME:+$JAVA_HOME/bin/}
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p "$out"/{sources,baseline,runner}
# identical implementation with receiver-side pair pruning disabled.
source=src/main/java/calcite/runtime/StockLocator.java
grep -Fq 'boolean full=oldEnabled!=enabled||!receiver.equals(state.before);' "$source"
sed 's/boolean full=oldEnabled!=enabled||!receiver.equals(state.before);/boolean full=true;/' "$source" >"$out/sources/StockLocator.java"
"${j}javac" --release 21 -cp "$build/classes" -d "$out/baseline" "$out/sources/StockLocator.java"
"${j}javac" --release 21 -cp "$build/classes" -d "$out/runner" tools/bench-locator/LocatorBench.java
for run in A B B A A B B A; do
  cp="$build/classes"
  if [ "$run" = A ]; then cp="$out/baseline:$cp"; fi
  printf '%s ' "$run"
  "${j}java" -Xms256m -Xmx512m -cp "$cp:$out/runner" calcite.runtime.LocatorBench
done
