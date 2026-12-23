#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
cat > "$tmp/GoodTest.java" <<'JAVA'
public class GoodTest {
    public static void main(String[] args) {
        String fake = """
                public static void main(String[] args) {
                    return;
                }
                """;
        Runnable callback = () -> { return; };
        if(args.length>0) {
            if(fake.isEmpty()) { return; }
            return;
        }
        if(System.getProperty("os.name").contains("Win")) {
            StandaloneSkip.missing("a platform input");
            return;
        }
        if(fake.isEmpty()) {
            System.out.println("ok");
            return;
        }
        // regular completion
    }
}
JAVA
"$java" --source 21 "$here/StandaloneTestEnds.java" "$tmp"
cat > "$tmp/SilentTest.java" <<'JAVA'
public class SilentTest {
    public static void main(String[] args) {
        if(System.getProperty("os.name").contains("Win")) return;
        if(System.getenv("X")==null) {
            System.out.println("skipped optional input");
            return;
        }
        if(args.length==0) { return; }
        if(args.length>0 || System.getenv("Y")==null) return;
        if(System.getenv("Z")==null) {
            // System.out.println("ok");
            return;
        }
        if(System.getenv("A")!=null) System.out.println("ok");
        return;
    }
}
JAVA
status=0
"$java" --source 21 "$here/StandaloneTestEnds.java" "$tmp" 2>"$tmp/errors" || status=$?
[[ $status == 1 ]]
[[ $(grep -c 'ends the test without printing ok' "$tmp/errors") == 6 ]]
grep -Fq 'SilentTest.java:3 ends the test' "$tmp/errors"
if grep -Fq 'GoodTest.java:' "$tmp/errors"; then exit 1; fi
echo 'Standalone early end checks passed.'
