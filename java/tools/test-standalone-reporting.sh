#!/usr/bin/env bash
set -euo pipefail
runner="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/build.sh"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/calcite test reporting.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
jdk="$tmp/fake jdk"
out="$tmp/test output"
mkdir -p "$jdk/bin" "$out/classes" "$out/test-classes/calcite"
cat > "$jdk/bin/java" <<'JAVA'
#!/usr/bin/env bash
set -euo pipefail
if [[ $# == 4 && $1 == --source && $2 == 21 && $3 == tools/StandaloneTestEnds.java && $4 == src/test/java ]]; then
  exit "${TEST_ENDS_STATUS:-0}"
fi
[[ $# == 4 && $1 == -ea && $2 == -cp ]] || exit 88
[[ $3 == "$TEST_OUT/classes:$TEST_OUT/test-classes" ]] || exit 89
case "$4" in
  calcite.PassTest)
    echo 'passed fixture stdout'
    echo 'passed fixture stderr' >&2
    ;;
  calcite.SkipTest)
    echo 'missing optional test inputs: verified fixture' >&2
    exit 77
    ;;
  calcite.ZFailTest)
    echo 'failed fixture stderr' >&2
    exit 42
    ;;
  *) exit 90 ;;
esac
JAVA
cp "$jdk/bin/java" "$jdk/bin/javac"
chmod +x "$jdk/bin/java" "$jdk/bin/javac"

run() {
  JAVA_HOME="$jdk" TEST_OUT="$out" bash "$runner" tests-only "$out" >"$tmp/stdout" 2>"$tmp/stderr"
}
add() { touch "$out/test-classes/calcite/$1.class"; }
line() { grep -Fqx -- "$1" "$tmp/$2"; }

add SkipTest
run
line 'Passed 0 standalone Java test classes.' stdout
line 'Skipped 1 standalone Java test classes.' stdout

add PassTest
status=0
TEST_ENDS_STATUS=1 run || status=$?
[[ $status == 1 && ! -s "$tmp/stdout" ]]
run
line 'passed fixture stdout' stdout
line 'passed fixture stderr' stderr
line 'missing optional test inputs: verified fixture' stderr
line 'Skipped calcite.SkipTest (missing optional inputs).' stdout
line 'Passed 1 standalone Java test classes.' stdout
line 'Skipped 1 standalone Java test classes.' stdout

add ZFailTest
status=0
run || status=$?
[[ $status == 42 ]]
line 'failed fixture stderr' stderr
if grep -q '^Passed ' "$tmp/stdout"; then exit 1; fi

mkdir "$tmp/broken discovery"
cat > "$tmp/broken discovery/find" <<'FIND'
#!/usr/bin/env bash
printf '%s\0' "$TEST_OUT/test-classes/calcite/PassTest.class"
echo 'fixture discovery failed' >&2
exit 17
FIND
chmod +x "$tmp/broken discovery/find"
status=0
PATH="$tmp/broken discovery:$PATH" run || status=$?
[[ $status == 17 ]]
line 'fixture discovery failed' stderr
[[ ! -s "$tmp/stdout" ]]

status=0
out="$tmp/no tests"
mkdir -p "$out/test-classes" "$out/classes"
run || status=$?
[[ $status == 2 ]]
line 'No standalone tests found.' stderr

echo 'Standalone test reporting passed.'
