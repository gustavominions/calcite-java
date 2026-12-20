# Native Windows parity gate

The sealed Windows inventory contains 385 platform-specific cases.

| Probe | Windows cases |
| --- | ---: |
| `allow_list` | 381 |
| `packs` | 4 |

The gate runs both probes on native Windows, compares exact output with the
pinned Calcite adapter and published Vanilla hashes, and requires all 385
Windows cases to match on both axes. The report also retains portable cases
from `packs` and the Linux exclusions. Those remain available for the full
cross-platform merge. The gate does not claim full server parity.

## Prepare the inputs

Use Windows x64 Python 3.11+, JDK 21, Git Bash and the x64 Visual Studio
Native Tools environment. Follow the [native toolchain instructions](JAVA-CROSS-PLATFORM-ORACLE.md)
for the checksum-pinned Calx and LLVM archives. Use a detached, unchanged
Calcite checkout at `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1` for the synced
profile, or the baseline commit documented in [the oracle guide](JAVA-ORACLE.md).
The native executable and receipt must be built on Windows. WSL results are
Linux evidence.

The official unmodified bundle must be available locally at
`<upstream>/oracle/jars/server-26.4.1.jar`. The adapter reads it from that
checkout. Do not distribute it with the port or upload it as a CI artifact.
The runner checks the pinned bundle identity. Use the same bundle for
`--vanilla-bundle`.

For cross-platform merging, build the Java classes once and copy the class
tree, including resources, to both hosts as described in the quick check.
The merger requires identical class and asset hashes. Native adapters and
Java launchers are recorded separately per platform.

In Git Bash from `java/`, with `CALX`, `PINNED_UPSTREAM` and `RIG` set to
paths in the Git Bash environment, build the synced adapter with

```sh
PYTHON=python bash tools/build_native_reference.sh --reference faf2c24c "$PINNED_UPSTREAM" "$CALX" "$RIG"
```

## Replay on Windows

From native PowerShell in `java/`, set the variables to local absolute paths.
`$RigReceipt` is the JSON file produced alongside the native executable.

```powershell
python tools/windows_parity_gate.py --reference faf2c24c `
  --upstream $Upstream --classes $Classes --java "$env:JAVA_HOME\bin\java.exe" `
  --native-adapter $Rig --native-receipt $RigReceipt `
  --vanilla-bundle $Bundle --report target/windows-parity.json
```

Exit 0 means the 385 Windows cases match both references. Exit 1 means at
least one does not match. Exit 2 indicates invalid setup or an execution
error. Inspect `axes.*.remaining_cases` in the report for case IDs and reasons.
Keep failed reports as evidence. The gate does not pass portable pack cases
automatically.

For a full inventory, replay all probes with the applicable options from
the [oracle guide](JAVA-ORACLE.md). World-folder and filefix traces have bounded Windows profiles.
Older Windows reports omitted those flags; they do not prove a missing
probe. When enabled on Windows, the Java adapter must advertise the matching
probe version and its options must match Linux for the same probe. Both
hosts still need their own receipts and outcomes.

## CI

The manually dispatched **Java Windows parity** workflow uses a provisioned
Windows x64 self-hosted runner labeled `java-parity`. Configure repository
variables `PARITY_UPSTREAM`, `PARITY_NATIVE`, `PARITY_RECEIPT` and
`PARITY_BUNDLE` as absolute local paths. The workflow compiles the checked-out
revision with Maven. The runner needs Python, Maven and Java 21 on PATH.
Rebuild the native adapter when changing reference profile.
Only the JSON report is uploaded. The workflow does not fetch or publish the
official bundle. For cross-platform merging, retain and reuse the exact
compiled class tree from the Windows run on the other host.
