# Gather dirty item saves once

The owner previously searched the entire insertion-ordered item map for
each dirty column, even if almost every held item was clean. A flush
with several dirty columns now gathers only items in those columns in
one traversal. The original per-column loop still serializes untouched
rows, items, orbs, fireworks, snowballs and mobs in that order. Item
insertion order is preserved, removed items are ignored and single-column
flushes use the original scan. No persistent index, new owner, change in
dirty lifecycle, or alteration to the storage compare/write path is needed.

`DirtyItemSaveOrderTest` verifies interleaved insertion across three
columns, negative coordinates, untouched entity records, unload/reopen,
and refusal of a stale multi-column save before any payload write.
Four existing resident item suites (merge, body timers, inertia, rest)
also pass.

## Actual sidecar flush A/B

Java 21, CPU 1, one active processor, fixed 384 MiB heap, tmpfs; independent
A/B/B/A forks. Fixture holds 8,192 resident items in 128 clean columns;
each requested dirty column receives three additional items each round.
Setup, activation, drops and reload verification are outside timed flush.
The warmed runs discard the first four of twelve flushes; reported values
are medians of the two independent eight-flush totals for each variant.
This is an intentionally sparse update workload, not whole-server TPS.

| Dirty columns | CPU ms before → after | Wall ms before → after | Allocated bytes before → after |
| ---: | ---: | ---: | ---: |
| 1 | 41.83 → 37.34 | 84.44 → 75.95 | 4,953,568 → 4,958,512 |
| 8 | 189.36 → 119.33 | 531.15 → 378.85 | 34,668,444 → 27,064,952 |
| 64 | 352.78 → 255.39 | 893.74 → 733.55 | 198,153,396 → 195,157,812 |

The single-column route is unchanged; its timing varies between forks.
One-flush cold measurements for 64 dirty columns were 124.13 → 63.60 ms
CPU and 16,564,840 → 3,926,260 allocated bytes. Do not treat these cold
gains as steady-state or multiply them with generation improvements.
All independent forks have byte-identical entire Anvil files for the
same workload (cold and warm, 1/8/64 dirty columns), including unchanged
clean slots and all saved entity rows. Reopening has the expected retained
entity count. The full warmed 64-column result is 1,056,768 identical bytes.

Run `calcite.runtime.DirtyItemSaveBench init NEW_FIXTURE 128` against the
reference build once. Copy the fixture to a fresh directory per fork; run
`calcite.runtime.DirtyItemSaveBench run COPY 128 64 12` against the reference
and candidate builds in alternating order. Repeat for 1 or 8 dirty
columns; omit the last argument for a single cold flush. Compare the
entire `.mca` files, reported row-body digest, and CPU/GC-independent
allocation counters. `DirtyItemSaveOrderTest` is a standalone regression.
