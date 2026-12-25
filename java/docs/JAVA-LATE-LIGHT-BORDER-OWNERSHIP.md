# Ready-light retirement and late border rehold

Source audit on Java-port base `05356a51` against original Calcite
main `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

## Native source and Java scope

- [#1848](https://github.com/ellipog/calcite/pull/1848), merge
  `2b185500a325549f042be055dc1f120dda457978`: fixes held completion
  loss, completing ready light before `Full(false)`, ghost-neighbor
  readiness, acknowledgment order and stale old-body notifications in
  the native split bulk-pregen light service. See
  `src/server/light_service.calx`, `src/server/level.calx`,
  `src/test/cal_2604.calx`. Native has multi-thread shard/copy machinery
  for this specific mode; the Java owner here remains a single
  `LiveChunkLighting` and does not implement that native split protocol.
- [#1851](https://github.com/ellipog/calcite/pull/1851), merge
  `35a219797ec7cf1a206ccea95cc340deca5cdd3d` (CAL-3129): a parked
  chunk read must restore its decorate-only INIT_WANT after an old
  save's INIT_GONE, rather than accidentally requesting FULL. The
  source change is in `Level.save_now`, with
  `src/test/cal_3129.calx` as the native regression. Java already has
  independent FULL and level-34 border demand epochs, detached/read-only
  border jobs, and old-permit/withdrawal-future gates. It has no native
  INIT_WANT/INIT_GONE message pair to port literally.

## Narrow one-owner change

The CAL-2659 retirement invariant applies to Java's own bounded
lighting steps. A completed arrival batch can leave an eligible
unlit FULL body awaiting its previously initialized 3x3. Previously
`TicketedStockChunks.retire` flushed already-collected light writes,
then removed its column from `LiveChunkLighting` without finishing
all eligible work that depended on this column. That can discard a
ready body's light, or make one of its neighbors lose an already
complete halo and leave the persisted FULL body unlit.

`LiveChunkLighting.readyLightDependsOn` examines only the departing
column's nine possible dependent centers and checks the existing
awaiting-light and complete-halo invariants. Withdrawal refuses to
remove a column that still satisfies a ready pending halo. The owner
runs the existing bounded light steps in their original order and
flushes their actual document writes until that departing column is
no longer needed by any eligible ready body. Only then notify
eviction and remove the column. Incomplete halos remain incomplete;
no extra ticket, fake neighbor, early FULL promotion, or speculative
storage update is introduced. A failed write leaves the owner and
its pending write available for retry. The owner/saved-column flags
and original storage lease checks remain in force.

## Verification

`ReadyLightWithdrawalSaveTest` prepares real Anvil records in an
exclusive local `SavedWorldStart` realm. It stages 65 loaded FULL
bodies together directly at the existing owner arrival seam (the
ordinary per-position loader currently arrives in smaller groups).
After the first 64-column lighting step, the last is still
eligible and unsaved. The old Java source fails with
`ready FULL light discarded at SELF withdrawal`. This is a
controlled Java-owner invariant witness, not an assertion that
the native split-only race occurs in Java production.

The fixed owner withdrawal matches the exact decompressed Anvil
document from explicit normal light completion before withdrawal
in both the self-removal and halo-corner-removal cases. A simulated
refusal before the actual saved light write preserves the owner and
the old disk document; a retry reaches the same explicit completion
result. A genuinely missing corner never makes its target lit.
All tested eligible saved target documents retain the FULL stage,
unrelated NBT marker and glowstone value 15 after closing/reopening
the actual lease.

`DecoratedBorderTest` additionally parks an existing FULL
publication, removes the original FULL/border epochs, and re-holds
the column only as level 34 until the old worker has acknowledged.
No fresh durable record or FULL holder is published; only a later
explicit new FULL ticket promotes it. The complementary saved
`minecraft:spawn` fixture retains exact physical saved bytes,
status and marker while the old FULL continuation waits, and while
a new border-only ticket is admitted read-only. A later explicit
FULL demand alone promotes that saved stage. Both new border tests
pass on the original Java implementation, so no speculative INIT
message emulation or forced native scheduler redesign is added.

Related tests pass with the patch: `TicketedStockHaloTest`,
`FinishedLightContinuationTest` (64+64+22, 164001 exact reopened
packet bytes), `LiveChunkLightMarksTest`, `LightArrivalBatchTest`,
`LightColumnWithdrawalTest`, `SavedLightingWorldTest` (435400
exact native bytes) and `GeneratedLightHandoffTest`. The real
`DecoratedBorderTest` passed with and without the source patch;
optional asset-dependent extended generator cases not run in this
focused sweep. This is a bounded source-port invariant and
regression fixture, not a full split-light, native live-pregen,
throughput, or universal worldgen parity claim.
