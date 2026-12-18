# Linux and native Windows oracle quick check

This local check selects only `collections` and `allow_list`. It needs JDK 21,
Python 3.11+, Git and Bash, not a Minecraft installation, server process, login,
or game bundle. Use the [pinned upstream checkout](JAVA-ORACLE.md#published-vanilla-hashes)
on both hosts. Keep its case files in LF form, as upstream's `.gitattributes`
requires. Use a separate scratch directory (`WORK`) on each host.

## Build the original adapter on each host

Use the [Calx nightly v0.1.0-nightly.202612162121](https://github.com/ellipog/calx/releases/tag/v0.1.0-nightly.202612162121)
from commit `34c6db6258fa2dc92ddef2946e2702d3eb702c76`. Check both local archives
before extracting. These are the x64 archive names and SHA-256 values:

| Host | Archive | SHA-256 |
| --- | --- | --- |
| Linux | `calx-0.1.0-nightly.202612162121-linux-x64.tar.gz` | `5a7b3f78e156428f9a1936e7ff9a771baf5606fe0f9fab34b4b82dea0a401eb1` |
| Linux | `calx-toolchain-llvm-23.1.5-linux-x64.tar.xz` | `c25411b751b040134c0f7612e36a466d561bc9ffeddfd6a5f0de6ff9d2b2e6d9` |
| Windows | `calx-0.1.0-nightly.202612162121-windows-x64.zip` | `8f38ed2afff7a46a8f512d4ccc651035765e785e955ba2a1a4729c48e7f73ce8` |
| Windows | `calx-toolchain-llvm-23.1.5-llvm-mingw-20261104-windows-x64.tar.xz` | `fc3b075b55732dc4cb46641ce5fc53302e564f3ad2bee205eb7c4e91aa938202` |

On Linux, extract the compiler to `WORK` and its LLVM archive to `WORK/calx`.
Use `CALX="$WORK/calx/bin/calx"`, `RIG="$WORK/native-rig"`, `PYTHON=python3`,
and `JAVA="$JAVA_HOME/bin/java"`.

On Windows, use **Git Bash from an x64 Visual Studio Native Tools prompt**
with the C++ tools and Windows SDK installed. Do not use WSL for Windows
evidence. Extract the verified compiler ZIP into `WORK`. Follow the pinned
[upstream LLVM install](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/.github/actions/windows-calx-toolchain/install.sh)
pattern: extract only the LLVM tools/resources so the native build uses the
MSVC target, not the MinGW sysroot. With `WINDOWS_LLVM_ARCHIVE` pointing to
the verified local archive:

```sh
tar --force-local -xJf "$WINDOWS_LLVM_ARCHIVE" -C "$WORK/calx" \
  toolchain/VERSION toolchain/bin/clang.exe toolchain/bin/ld.lld.exe toolchain/lib/clang
cp "$WORK/calx/toolchain/bin/ld.lld.exe" "$WORK/calx/toolchain/bin/lld-link.exe"
"$WORK/calx/toolchain/bin/clang.exe" -print-effective-triple
```

The triple should end in `windows-msvc` followed by a version. Use
`CALX="$WORK/calx/bin/calx.exe"`, `RIG="$WORK/native-rig.exe"`,
`PYTHON=python` and `JAVA="$JAVA_HOME/bin/java.exe"` on that host.

From the Java port's `java/` directory, build the reference on each host:

```sh
export PATH="$WORK/calx/toolchain/bin:$PATH" CALX_CACHE="$WORK/calx-cache"
PYTHON="$PYTHON" bash tools/build_native_reference.sh "$PINNED_UPSTREAM" "$CALX" "$RIG"
```

## Replay the same Java build

From the same port revision, build once on Linux and archive the classes and
resources that the oracle actually runs:

```sh
CALCITE_BUILD_DIR="$WORK/build" ./build.sh build
python3 -m zipfile -c "$WORK/java-classes.zip" "$WORK/build/classes"
```

Copy that ZIP to the Windows host and unpack it on **both** hosts with
`"$PYTHON" -m zipfile -e "$WORK/java-classes.zip" "$WORK/replay"`. Use the
same local asset profile on both hosts; for these two probes, leave the
optional game bundle absent on both. Set `SYSTEM=linux` or `SYSTEM=windows`
for the report filename only, then run:

```sh
"$PYTHON" tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --classes "$WORK/replay/classes" --java "$JAVA" \
  --native-adapter "$RIG" --native-receipt "$RIG.json" \
  --probe collections --probe allow_list --record-replay-inputs \
  --gate native-slice --report "$WORK/$SYSTEM.json"
```

Bring both reports to either host and inspect the merged evidence:

```sh
"$PYTHON" tools/merge_parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --gate observe "$WORK/linux.json" "$WORK/windows.json"
```

This is a narrow replay, not a full parity gate. The Linux procedure and
archive round trip were verified; native Windows execution remains to be
verified. A failed local slice is still evidence to inspect, not a reason
to change platform tags or omit the failing report.
