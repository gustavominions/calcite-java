# Ordinary weather work cells (CAL-2454)

Native references: `src/server/hot_cuts.calx`, `Owners.of_cuts` and
`Regions.hold_all_with` / `weigh` in `src/server/regions.calx`, and
`Network.weigh_hot_regions` in `src/server/network.calx` at 0a957126.

The independent weather-work topology now partitions only an eligible hot
region's existing footprints into 16×16 cells, with floor coordinates across
the negative seams. A cell consists of the union of its footprints as
native-ordered, nonoverlapping rectangles. Region IDs precede cell IDs;
new cell IDs begin at 2^31, and a surviving grid cell keeps its ID.
Even a newly allocated cell immediately cooled at the same barrier consumes
its ID: relayout runs before the barrier's weighing. Default heat limits
are strict >2048 to split and >=1536 to keep, every 20 accepted server ticks.
An unchanged layout and set of hot marks retain the immutable work topology.

This topology is published to the **existing weather position-proposal**
selector after the completed ordinary stock, nonrecording, parallel-regions
enabled barrier, including a stationary placement. The entity layout,
spawning, permissions, callbacks, tickets and world owners are unchanged.
The weather selector's existing previous-barrier order, FULL halo admission,
stale recheck, fallback, level RNG and worker limits remain intact. A border
between two cells is a Border route even if their entity owner is the same.

The live weighing source is the just-run ordinary block/weather column
snapshot, not current ticket demand or a wall-clock measurement. For each
column, add one and the existing resident count and player count in that
column, classified by the new entity layout at the barrier. The supported
resident census includes existing live items, mobs, experience orbs, arrows,
rockets, snowballs and blaze fireballs. Missing entity-sidecar proof, opaque
or nested retained roots, or a pending player ticket/body divergence give
no claimed complete count. No extra entity is admitted or loaded by counting.
A missing count retires that region's proposal cells; a later count within the
uncertain hysteresis band does not guess the previous mark. Consequently, ID
parity is asserted for contiguous **complete** census sequences only, not a
world with unknown native cuts. This is a conservative proposal-only
fallback, not proof of the entire native entity census or native execution
mode.

## Proof

The restored pinned Calx compiler ran the four original `hot_cuts.calx`
tests with the actual native `layout.calx` module, 4/4 passing. The standalone
`java/tools/native-witnesses/weather_work_cuts_witness.calx` uses those same
modules, emitting 108 native lines of heat/cool/join, overlapping ticket
footprints, signed-grid partitions, multiple dimensions, retained IDs,
and a move-then-cool barrier. The Java witness is byte-identical, SHA-256
`80abcafb5f0c1d1de9fb883d94b11941dc925a140e3d026e31969fc3f3bf03b2`.
Its independent point- and halo-box membership checks also pass.

A second test uses actual physically held Anvil terrain, player placement,
and the live item owner with three persisted and cold-reopened resident
roots. The observed region loads are 8/4/2 with nine ticking centers.
Using lowered test-only heat limits 7/5 (production 2048/1536), a stationary
twentieth WholeRegions barrier creates the four-cell cut. On six logical
processors, actual existing private proposal jobs rise from three to five
on the following turn. The cold resident census matches the previous one
and the saved roots do not change. A physical opaque sidecar row then refuses
the census and retires the optional cut; the row is retained unmodified.
The previous 57-/56-column readiness tests, 70-callback regional owner
witness (both selection implementations), 335 native weather-range rows,
4,000 independent region-policy checks, and whole barrier/owner suites pass.

No elapsed-time improvement is asserted. This does not implement native
per-center RNG forks, mutable terrain loans and undo/redo, border mail,
split spawning/entity execution or the complete #1785 source revision.
