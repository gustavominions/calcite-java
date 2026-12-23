#!/usr/bin/env bash
# Pass compiled class directories including resources; use taskset outside to pin all ten forks.
set -eu
if [ "$#" != 2 ]; then echo 'usage: compare.sh baseline/classes candidate/classes' >&2; exit 2; fi
baseline=$(realpath "$1"); candidate=$(realpath "$2"); bench=$(dirname "$0")/ResidentReadBench.java
for root in "$baseline" "$candidate"; do
  test -r "$root/calcite/runtime/LiveItemEntities.class" || { echo "missing compiled runtime: $root" >&2; exit 1; }
done
tmp=$(mktemp -d); trap 'rm -r -- "$tmp"' EXIT
j=${JAVA_HOME:+$JAVA_HOME/bin/}
"${j}javac" --release 21 -Xlint:all -Werror -cp "$baseline" -d "$tmp" "$bench"
echo revision,lookups,wall_ns,thread_cpu_ns,allocated_bytes,checksum
for name in baseline candidate candidate baseline baseline candidate candidate baseline baseline candidate; do
  classes=$baseline
  if [ "$name" = candidate ]; then classes=$candidate; fi
  row=$("${j}java" -ea -Xms256m -Xmx256m -cp "$tmp:$classes" calcite.runtime.ResidentReadBench)
  checksum=${row##*,}
  if [ -z "${expected:-}" ]; then expected=$checksum; fi
  [ "$expected" = "$checksum" ] || { echo "lookup digest differs: $checksum != $expected" >&2; exit 1; }
  printf '%s,%s\n' "$name" "$row"
done
