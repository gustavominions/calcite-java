# Full parity gate

The gate counts each published sealed case once. A portable case must match on
both Linux and Windows. A platform-specific case must match on its own system.
Failures, missing reports and unimplemented cases remain in the denominator.
Quarantined cases remain outside the published inventory as specified by the
reference manifest. Command syntax cases are included, so this percentage does
not measure playable server completeness.

Build the Java classes once and reuse the identical classes and assets on both
hosts. Build the pinned native release adapter and its receipt on each host.
Follow [the oracle guide](JAVA-ORACLE.md) for the full replay options and
[the Windows guide](JAVA-WINDOWS-PARITY.md) for platform restrictions. Use
`--record-replay-inputs` and `--gate observe` on each replay. Reports can be
split into disjoint probe shards. Keep the original reports and receipts.
The merger checks the recorded reference, Java class and asset hashes, replay
options, native binary and receipt fingerprints, and per-platform Java runtime
fingerprints. The documented Linux-only options may differ by platform.

From `java/`, supply every Linux and Windows report to the merger. For example,
with the synced reference and two complete reports

```powershell
& 'C:\Users\tokkime\Downloads\fastsh-windows-x86_64.exe' run -q "python tools/merge_parity_inventory.py --reference faf2c24c --upstream '$Upstream' --gate native-99 '$LinuxReport' '$WindowsReport'"
```

`native-99` gates original Calcite matches. `vanilla-99` gates published Vanilla
hashes separately. Exit 0 means the requested threshold is met, 1 means it is
not met, and 2 means the inputs are invalid or insufficient. The JSON includes
`threshold_99` for each axis, with exact counts and the number of additional
matches needed. For 85,976 sealed cases, 85,117 matches are required. Displayed
percentages are informational and never determine the gate.

These reports contain recorded provenance, not signed attestations. Retain the
native receipts and binaries locally for verification. Never publish official
bundles or native executables with the reports. Functional parity does not
establish performance or full server parity.
