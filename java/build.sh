#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
bin=()
if [[ -n "${JAVA_HOME:-}" ]]; then bin=("$JAVA_HOME/bin/"); fi
java="${bin[0]:-}java"
javac="${bin[0]:-}javac"
jar="${bin[0]:-}jar"
command -v "$javac" >/dev/null || { echo 'Install a full JDK 21 (not a JRE) or set JAVA_HOME.' >&2; exit 2; }
mode=${1:-test}
case "$mode" in build|test|package|tests-only) ;; *) echo 'Usage: ./build.sh [build|test|package|tests-only]' >&2; exit 2;; esac
if [[ "$mode" == tests-only ]]; then
  out=${2:-target}
  work=$(mktemp -d)
else
  out=${CALCITE_BUILD_DIR:-target/jdk-build}
  mkdir -p "$out"
  work=$(mktemp -d "$out/.compile.XXXXXX")
fi
trap 'rm -rf -- "$work"' EXIT
if [[ "$mode" == test || "$mode" == tests-only ]]; then
  "$java" --source 21 tools/StandaloneTestEnds.java src/test/java
fi

if [[ "$mode" != tests-only ]]; then
  mkdir -p "$work/classes" "$work/test-classes"
  find src/main/java -name '*.java' -type f -print0 | LC_ALL=C sort -z > "$work/sources"
  mapfile -d '' main < "$work/sources"
  (("${#main[@]}")) || { echo 'No Java sources found.' >&2; exit 2; }
  "$javac" --release 21 -encoding UTF-8 -d "$work/classes" "${main[@]}"
  [[ ! -d src/main/resources ]] || cp -r src/main/resources/. "$work/classes"
  if [[ "$mode" == test && -d src/test/java ]]; then
    find src/test/java -name '*.java' -type f -print0 | LC_ALL=C sort -z > "$work/sources"
    mapfile -d '' test < "$work/sources"
    if (("${#test[@]}")); then
      "$javac" --release 21 -encoding UTF-8 -cp "$work/classes" -d "$work/test-classes" "${test[@]}"
    fi
    [[ ! -d src/test/resources ]] || cp -r src/test/resources/. "$work/test-classes"
  fi
  rm -rf -- "$out/classes" "$out/test-classes"
  mv "$work/classes" "$work/test-classes" "$out/"
fi
if [[ "$mode" == package ]]; then
  "$jar" --create --file "$out/calcite-java.jar" --main-class "${CALCITE_MAIN_CLASS:-calcite.ServerMain}" -C "$out/classes" .
  printf 'Jar: %s/calcite-java.jar\n' "$out"
elif [[ "$mode" == test || "$mode" == tests-only ]]; then
  passed=0
  skipped=0
  find "$out/test-classes" -name '*Test.class' ! -name '*$*' -type f -print0 \
    | LC_ALL=C sort -z > "$work/tests"
  while IFS= read -r -d '' file; do
    class="${file#"$out/test-classes/"}"
    class="${class%.class}"
    class="${class//\//.}"
    if "$java" -ea -cp "$out/classes:$out/test-classes" "$class"; then
      ((passed+=1))
    else
      status=$?
      if ((status != 77)); then exit "$status"; fi
      printf 'Skipped %s (missing optional inputs).\n' "$class"
      ((skipped+=1))
    fi
  done < "$work/tests"
  if ((passed + skipped == 0)); then echo 'No standalone tests found.' >&2; exit 2; fi
  printf 'Passed %d standalone Java test classes.\n' "$passed"
  printf 'Skipped %d standalone Java test classes.\n' "$skipped"
fi
