# Java port release checklist

The sync adds source coverage without establishing release parity. Keep each
reference, platform and live-session result separate. The latest documented
synced Linux snapshot is Java `42ae7411`, with 81,861 of 85,976 native matches,
3,730 unimplemented cases and 385 Windows exclusions. The published Vanilla
axis has four documented deep SNBT differences. These are historical results,
not measurements of the current working tree. See [parity status](JAVA-PARITY-STATUS.md).

## Functional gates

- [ ] Compile the current tree and run the affected Java tests. Record the
  revision, class/resource hashes, runtime and local asset hashes.
- [ ] Replay the sealed inventory against both `baseline` (`2246d810`) and
  `faf2c24c` with their own unchanged upstream checkouts and native receipts.
  Preserve case IDs and separate native and Vanilla outcomes. Unsupported,
  failed, skipped and excluded cases remain in the denominator.
- [ ] Collect native Windows and Linux reports using identical Java classes and
  shared inputs. Follow the [Windows gate](JAVA-WINDOWS-PARITY.md) and
  [inventory guide](JAVA-COVERAGE-INVENTORY.md). Record platform-specific
  options and validate receipts before merging.
- [ ] Run the [isolated TCP suite](JAVA-REPLAY-SUITE.md), including login,
  Play cleanup, reconnect, saved admission, liveness and cold restart. Resolve
  skips and failures. Compare Java-written regions with each pinned native
  reader where applicable.
- [ ] Verify authenticated production sessions with multiple clients, world
  streaming, interactions, dimension changes, autosave and restart. Exercise
  disconnect and write-failure isolation. Isolated fixtures do not close this
  gate. Use the [stock-client acceptance runbook](JAVA-STOCK-CLIENT-ACCEPTANCE.md)
  for the two-player edit and cold restart check.
- [ ] Verify live world generation, simulation, persistence and migrations on a
  pinned seed/edit/restart corpus. Include historical saves and unknown data.
  Keep supplemental fixtures outside the sealed denominator.
- [ ] Verify supported plugin ABI callbacks and state on the live server,
  including cancellation, lifecycle and failure isolation. Detached probes
  alone do not establish live dispatch.

## Evidence and performance

Use the [replay suite guide](JAVA-REPLAY-SUITE.md) to compare independently
validated reports. Run commands from `java/` through FastSH as described in
[the continuation guide](../README-PORT.md). For example, with the local
checkout variables set in the shell environment:

```powershell
& 'C:\Users\tokkime\Downloads\fastsh-windows-x86_64.exe' run -q 'python tools/compare_reference_replays.py --baseline-upstream "$BASELINE_CHECKOUT" --baseline-report baseline.json.gz --synced-upstream "$SYNCED_CHECKOUT" --synced-report synced.json.gz'
```

The comparison supports `--gate native-full` and `--gate vanilla-full` for
the respective complete axes. Preserve reports even when a gate fails. The
comparison does not certify live gameplay.

- [ ] Once functional gates pass, measure throughput, tail latency, memory and
  GC against the original under equivalent workloads. Archive workload and
  runtime settings with the results.
