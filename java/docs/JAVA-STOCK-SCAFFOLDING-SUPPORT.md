# Stock dry supported scaffolding

The native `ScaffoldingBlock` placement and shape callbacks schedule a
normal-priority block tick one tick later. Its scheduled body calls
`scaffolding_distance`, then derives `bottom` from the distance and the block
immediately below. Java had the world-generation predicate but not this live
owner.

The ordinary stock owner now schedules from actual dry scaffolding writes and
shape notifications, including the same-type distance/bottom write. The tick
re-reads the held state and its support: FULL top face of the block below is
distance zero, otherwise a dry scaffold below contributes its distance and
the north/east/south/west saved dry scaffold distances contribute one more.
The native early exits and result property order are preserved. For supported
distance 0–6 only, a changed state uses the existing physical editor and flags
3. Its onPlace callback naturally queues the follow-up tick, which is quiet
when the state has settled. Duplicate shape schedules are deduplicated by the
existing stock queue.

Enabled only for ordinary stock realms with the vanilla data pack, no world
overrides and no replay seed tape. A distance-seven **result**, waterlogged
scaffolding, missing required held reads, unsupported dynamic/offset support and
unexpected block-entity rows are not admitted to this source owner. Existing
waterlogged fluid scheduling is unchanged. Neither falling entities nor
support-loss destruction/drops nor scaffold item placement rules are added.

## Native source and physical proof

`java/tools/reference/reproduce_stock_scaffolding_support.py` verifies the
pinned source file SHA-256s, copies the **actual** scaffolding shape, placement
and scheduled branches from `src/worldgen/shapes.calx` and
`src/world/block_updates.calx`, imports the actual native
`worldgen.survive.scaffolding_distance`, `Facts` and their FULL support tables,
and invokes them in a dry held local adapter. Unadmitted wet/falling/drop
callbacks panic. The fixture also checks that ScaffoldingBlock does not ignore
same-block placement and that two shape callbacks consume no RNG. No full
native Level/server trace is claimed.

Native compiler `d41d6e119a66983359184bdde464281da7c4debb`; reference TSV:
`d7952475c62b7e3854a73be02d8331909e10e2343e129bbeb64e7c2a9f2cebf0`.
256 rows cover all 16 dry old states, solid/top-slab and lateral supports 1–6,
vertical support distances 0–6, bottom slab, and competing lateral supports.
Every row independently matches the Java state projection, write/no-write,
flags and same-type retimer decision.

`StockScaffoldingSupportTest` builds real supported cantilevers in held FULL
Anvil columns in the ordinary production `OnlineWorldFactory`. Thirty producer
cases (15 repeated shape notifications and 15 actual placement edits) leave
the initial state and exactly one native-priority one-tick schedule. Cold
reopen consumes those timers through the actual simulation: 15 supported
corrections publish flags 3 and generate 15 same-type one-tick retimers; the
stable controls publish nothing. A second cold reopen drains those retimers
without further state edits. All seeded support cells remain physically
unchanged, with no items spawned. Dry unsupported and wet controls retain
their original state/absence of scaffold block schedules, and the existing
wet fluid queue remains intact. These are local stock shape/scheduled-owner
receipts, not a whole-server parity or throughput claim.
