# Native managed initial farm generation (#1828 / CAL-3259)

The native `plugin_live_seeds` test creates noise Overworlds seeded 5 and 12
beside a server with a different seed; `spawnOriginalMobs`, slime chunk
classification and `/seed` use each level's own generator seed. Java already
had an explicit private paused managed noise owner and native local seed/slime
queries, but its old default had to reject positive first-creature draws.

The existing explicit local `--run-managed-world ... farm=true` PREGEN variant
now uses the actual `TicketedStockChunks` stock generation worker, immutable
same-column `FreshStockLighting.CenterLight`, `StockGenerationFarm.plan` with
the managed generator seed, and the existing precise native saved constructor
owner on the level thread. No resident/item owner is installed or ticked. A
single-use same-body/generator/center receipt proves the actual checked stock
plan and constructor rows even when it is empty. Unproved geometry, late
foreign changes, block-generated entities or POIs are refused; ordinary
stock and prior zero-only managed owners are unchanged.

The dedicated local single-center owner preflights canonical FULL and the
optional exact generated farm sidecar, commits the native terrain/entity
records in one journal frame, forces both physical MCA images and directories,
and seals the existing descriptor/journal/center receipt with both complete
byte digests (including exact absence). Cold recovery admits only that paired
journal or sealed physical pair, not unowned terrain, orphan/mismatched
records, or changed entity bytes. Explicit `farm=true` cannot be combined with
resident ticks or local setting changes. No plugin/world-create authority,
player admission, active natural spawning, trial spawner dispensing, or full
native server scheduler is implied.

`tools/reference/managed_initial_farm_seed.calx` runs pinned native
`WorldgenRandom<LegacyRandom>` at center (2,2), source seed 5, 12 and control
root seed 77. Native first float bits: `1065300744`, `1016920416`, `1020109024`
respectively, with the first negative and the others positive relative to .1f.
The existing stock native `stock_generation_farm` retry witness establishes
four sheep x/z/yaw/color/baby/follow-range/left-hand values for the actual
normal terrain seed12 at 2,2, heights 71/72/72/72. The actual managed ticket
now publishes precisely those four bodies. Their fresh native constructor
UUIDs are generated only once, retained in the physical sidecar, and do not
become live IDs in this paused owner.

`calcite.world.ManagedInitialFarmRuntimeTest` uses two actual distinct managed
FULL sources over the same center; seed5 zero has no sidecar, seed12 positive
has four native-exact sheep with unique precise constructor UUIDs. The positive
terrain/entity raw images are 40,497 / 2,305 bytes. It interrupts after the
single paired durable journal frame before either MCA write, cold-recovers
both exact images, verifies `/seed` packets, root seed77/time0 unchanged,
local slime classification, direct no-proof refusal, resident-tick refusal,
positive-sidecar mutation refusal, restored exact-image readmission and no
redraw/duplicate publication. Prior negative-only seed12 rejection remains.
Use `CALCITE_TEST_PLAY_ASSETS` pinned 26.4.1 stock assets directory. Native
compiler `d41d6e119a66983359184bdde464281da7c4debb` release x86-64-v3.
