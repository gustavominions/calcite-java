# Detached chunk distance manager (Minecraft 26.4.1)

`distance` v1 reuses the Java chunk-level graph and ticket store to reproduce
the original manager's four distance graphs, holders, player-ticket dispatcher,
main task queue, ticking readiness, undoable pending unloads and visible
ordered snapshots. The owner explicitly advances each queue, just as the
pinned oracle does. No fixture-specific decisions appear in the manager.
The normal server setup does not yet attach this manager to chunk generation,
lighting, or the live play admission path.

From `java/`, with a full JDK 21 and the pinned Calcite checkout at `$UPSTREAM`:

```sh
./build.sh test
python3 tools/parity_inventory.py --upstream "$UPSTREAM" \
  --classes target/jdk-build/classes --probe distance \
  --native-adapter "$PINNED_CALX_RIG" --native-receipt "$PINNED_CALX_RECEIPT" \
  --gate native-slice --report /tmp/calcite-distance-parity.json
```

All 102 sealed cases match ordered bytes from pinned original Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` and separately published Vanilla
26.4.1 digests. This probe needs no Mojang archive or snapshot input. Reentry
and held-ticket lifecycle assertions are supplementary and do not increase the
85,976-case sealed denominator.
