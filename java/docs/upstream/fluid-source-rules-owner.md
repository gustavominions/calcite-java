# ordinary stock fluid source conversion rules

Pinned Calx `0a957126`, compiler `ff3db0fa`:
`world/flowing.calx::flow_of` takes the dimension's current
`Level.converts_to_source` into its local flow settings; native
`server/network.calx::set_world_state` restores both conversion rules
and `rule_changed` delivers subsequent changes to all levels. Both
water and lava use the rule, independently of fast lava's amount/delay.

The existing ordinary Java stock factory now binds its live
`StockGameRules` to the existing `LiveFluidWorld` through the
`TicketedStockWorld.MultiDimension.bindRules` owner. Its former frozen
constructor values remain the fallback for replay, managed/private and
modified-pack adapters. Only non-replay, unmodified vanilla stock
Overworld, Nether, End identities are enabled. The already selected
fluid callback and current-cell checks are unchanged; no placement or
new fluid tick admission, permission, worker, plugin, callback, lava-fire
or spread-order change. The existing `FlowingFluid.tick` still reads the
conversion flag once into its settings.

## Evidence

`java/tools/native-witnesses/fluid_source_rules_witness.calx` constructs
actual native held FULL levels, real stock states, and uses
`Level.run_fluid_ticks` with the stock level's actual seeded Random.
Both native `fast_lava` and `lava_delay` use Network's corresponding
dimension settings. In each dimension it tests water/lava, two/one
adjacent sources, default rules, same-level inverse rules, and fresh
level with the inverse rules. The 36 native rows contain the actual
original/result state, raw RNG before/after, and 90 newly queued tick
receipts. TSV SHA256:
`6dc48410a85be070b67749b40c16279ba7579fd880604ba59af3c577eafcf1e5`.

`StockFluidSourceRulesTest` constructs actual signed Anvil FULL
columns in all three stock dimensions and opens the real online world
factory with explicit deterministic level seeds. Frozen owner turns
register the real held columns/queues, then the test invokes the
existing callback for separately selected scheduled fluid work (not
unrelated gameplay, random ticks or a full server turn).
The actual gamerule command refuses permission 1, then permission 2
sets both live shared flags. The actual checkpoint stores the flags
and prior edits; a fresh factory opens the physical saves, reads all
24 prior states, and runs 12 more native-matched cases. Independently
read Anvil palettes match all 36 native result states. All 72 raw
before/after RNG values, and queue kind, coordinates, priority and
membership match native. This fixes 11 of the 36 old state decisions.

There remains a pre-existing schedule-order difference: for rising
lava the native same-place default scheduling can win before the
explicit randomized extended delay, whereas existing Java keeps the
4x center delay. Precisely 7 of 90 queue entries differ in delay (4
warm cases, 7 overall); the other 83 match exactly. The same test run
on separately recompiled unchanged production sources, using
`--baseline`, matched the prior expected states, the complete Java
queue timings and RNG, including exactly the same 7 differences.
No scheduling code changed. Full fluid tick/neighbor callback parity,
and the wider world/simulation architecture, remain unclaimed.
