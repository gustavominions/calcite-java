# Weather selection admission (ordinary Java proposal path)

Native reference: `src/server/network.calx` (`WeatherAdmission.resolve_route`,
`check_ready`, `WeatherPlan.prepare`, `tick_regional_weather`) and
`src/server/level.calx` (`weather_ready_key`) at the 0a957126 source cut.
The source distinguishes a center with no worker, an interior center and a
border center. Both owned routes need a complete 3×3 FULL halo. The minimum of
eight is counted *after* rejecting unowned centers and missing halos, including
centers with no randomly ticking sections.

The existing Java ordinary proposal wave now builds one immutable receipt in
the order of the actual ticking columns, using the previous barrier's eligible
layout and all its dimension slots (also ticket-only slots). Overlapping halos
reuse reads within that cut. Each positive receipt names the nine physical
FULL publication orders. Admission only reads these numbers; it never requests
a chunk, generates terrain, awaits a task, or mutates a ticket. Before a proposed
section is consumed, and after any callback in that section, its halo must still
be the same generation. Otherwise the existing scalar selector continues at
the next unconsumed roll. Callback, level random, mask, and position stream
ownership remain at the original caller. There is no mutable terrain in the
worker input.

`WeatherProposalPlanTest` uses 57 physically written and reopened Anvil columns
and real ticket withdrawals. The ordered nine-center input includes native
route-test positions (0,0), (2,-2), (3,0), two player slots and a ticket-only
slot. When one halo corner leaves, eight admitted centers fall to seven, no
jobs are called, and the center is still held. Reinstalling the same bytes
recovers eight but cannot resurrect the prior receipt. A new layout cut
excludes old positions without changing the old snapshot. Preparation does
not consume the level stream. All 57 initialized, settled FULL documents are
byte-identical on cold readback.

The independent `StockWeatherRangeOrderTest` retains the published native
335-row scalar/range digest `70128cdf4328df4ea64f17d3af8d379b60e36e4ed72d8a6b1d4a6ed24f8310c2`.
Its concurrent A/B emits the same 70 owner callbacks, RNG and final blocks
(`dab5264ab189b74ee61b4ff45abba9814cc80cd3d36526592dc42cb40a8c2969`).
The admission assertions follow native source; no new native executable was
built for the nine-center fixture.

Not implemented here: independent native work-cut topology, mutable loan dirty
revision/view reuse, writable terrain loans, per-center fork/undo/redo, border mail,
and general regional simulation/entity ownership. The existing conservative
Java proposal bounds still apply, including two active worker lanes; they do not
make a worker authoritative. This does not close #1785 or measure a speed gain.


## Kept readiness cuts (CAL-2561)

Native references: `Level.take_weather_readiness`, `track_weather_readiness`,
`note_weather_readiness`, `WeatherPlan.queue_halo` and `WeatherPlan.prepare`.
The Java ordinary owner now keeps a bounded, deduplicated publication-change cut.
Its changes are gathered at the actual owner callbacks `becameFull` and
`leftFull`, over settled FULL demand/holder transitions. Re-publication is a
change even when the final readiness boolean is unchanged, because this
proposal path also requires the exact holder generation. The graph's FULL
demand changes are reconciled in `settleBetweenTicks`; a dirty/incomplete cut
never authorizes reuse. A count meeting the previous ticking-list limit makes
the log incomplete, exactly as native. No tracking survives leaving the
eligible ordinary proposal path.

The previous immutable plan carries a retained owned center's readiness when the
layout changes, but rechecks when its 3×3 halo touches a changed key. A formerly
unowned center must be checked when it gains a slot. The plan itself and its
ordered membership are not mutated. With the same snapshot and same ordered
membership, a complete empty cut entails zero routing and zero halo checks.
This only retains admissibility and FULL-generation stamps; worker result
construction, actual RNG, terrain mutation, callback rechecks and fallback
order are not cached.

The physical 56-column ring extension of `WeatherProposalPlanTest` reproduces
the native CAL-2561 test sequences `weather_plan_rechecks_only_halos_around_readiness_flips`
and `weather_plan_carries_admissions_across_ticking_changes`. Every incremental
receipt is compared with a fresh full scan. Checked counts are
25/0/1/15/25 (stable, corner leaves, overlapping flips, overflow)
then 5/5/7/0/0/25 (shifted list, new edge, return and two withdrawals,
layout moves, unowned, reowned). The 56 actual Anvil roots include physical
withdrawals and same-position re-FULL. The original 57-column cold fixture,
both stock selection implementations of the existing 70 callback / 335 native
row witness, and the full ordinary readiness test suite pass. These counts
measure admission work, not end-to-end speed. No new native executable was built.
