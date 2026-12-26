# Stock reentrant source-water sponge

Pinned native source: `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/world/water_blocks.calx` (`sponge_absorb_with_notice`,
`remove_water_with_notice`, `take_water_with_notice`),
`src/world/block_updates.calx` (`update_order`, `shape_order`,
`liquid_changed`), `src/worldgen/shapes.calx` (SHAPE_LIQUID), and
`src/server/level.calx` (collecting neighbor updater,
`add_and_run_with_notice`, `run_updates`, `run_next`).
The original native `src/test/water_blocks.calx:sponge_most` specifically
observes 65 removals in a 13-by-13 lake: one outer source and 64 inner
sources, rather than one search taking 64 total. The native `sponge`
fixture independently observes two absorb sounds.

The actual ordinary held stock AIR -> dry sponge production placement
now handles a multiple-throat pure-source footprint where the first
outer source removal invokes the sponge's neighbor callback once. The
inner BFS follows native direction order, depth 6 and cap 64 water
cells (65 including origin). With the outer Multi update still running,
each inner source's Multi and six Shape updates are added to the
collector; they execute in insertion order, sampling remaining water
after the inner wet publication and first sound. The original Multi
then resumes and its Shape updates run. This cut proves the outer
origin/first-source frontier is already dry at that point, so the
outer search takes no more water. Its final wet set is a no-op, but the
native second absorb sound still occurs.

The same-column preflight admits only ordinary stock plain sources,
air and stone, with held known contacts and no unsupported effects.
There must be at least two initial adjacent sources and a normal
512-or-unlimited neighbor budget; it does not enter this specialized
path inside another ordinary block publication. It never admits an
unknown/remote source, shaped or waterlogged cell, flowing fluid,
another sponge, lava or bubble-maker, an outer continuation with
additional water, or any custom/plugin authority. The previous
single-throat path remains unchanged.

All actual water removals and the final wet sponge share one existing
physical column edit/lighting receipt. Nothing publishes on denied
storage; retry publishes the ordered flags11 water cells, exactly
one flags2 wet cell, first registered absorb sound, native queued
water tick receipts, then second registered absorb sound. Ordinary
saved tick ownership persists the resulting queue; no new crash
transaction or generalized neighbor collector is claimed.

Reproduce the native source-backed fixture with
`java/tools/reference/reproduce-stock-source-sponge-reentrant.sh`
and the Java physical test `calcite.runtime.StockSourceSpongeReentrantTest`.
The native witness extracts the actual three sponge functions, native
neighbor/shape order and actual plain water handlers, with a concrete
closed source-only level modeling native collected Multi/Shape order.
The Java test uses actual Anvil palettes and owner callbacks, a denied
lake receipt/retry, registered sound frames, no level RNG, and physical
cold queue reopening/execution of stale ticks. Four geometries
(two, cross, depth, lake) produce 84 ordered removals, 97 timer
attempts, 31 unique saved queue entries and eight sounds; all four
trace rows match byte-for-byte (SHA-256
`31407c4418267ef58baa43d9b6f05e7bae909f1bca361d9bcfef6e9852e9286f`).
The outer-continuation, shaped, cross-column and low-budget controls
remain outside the specialized owner. This is not full sponge or
full-server parity, and does not close a separate upstream revision.
