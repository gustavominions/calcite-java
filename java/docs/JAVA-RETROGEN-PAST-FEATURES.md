# CAL-3243: past features is not past spawn

Source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, #1821:
`storage/chunk.calx` derives past_features and past_spawn independently;
`worldgen/scheduler.calx:goes_on_below_zero` stores both flags on a saved
TERRAIN/DECORATED re-admission. Its next DECORATE uses past_features
for the below-zero write bound, not past_spawn. A saved marker is
retained only until its target stage.

Extend the same existing guarded unlit stock Overworld prefix to targets
FEATURES, INITIALIZE_LIGHT and LIGHT, only while the saved stage is
strictly below its target. These already had features and need their
negative-Y feature bounds, but have not spawned. Require the exact
stock ordinary owner and existing empty initial-mob proof; no positive
initial mob generation is activated. Both the actual disk adapter and
detached stock generation constructor refuse a seed without that proof.
The pre-terrain retrogen owner and all prior lit guards remain unchanged.

The native generator uses a LegacyRandom WorldgenRandom seeded by
set_decoration_seed and iterates packs only while the first float is
below the stock biome's creature_world_gen_spawn_probability. The
authenticated 26.4.1 server data has no dimension-type override for
this attribute and five biome overrides (0.03, 0.03, 0.07, 0.07, 0.04),
all at or below the native default 0.1. Custom data packs/registries
do not enter this proof.

Native fixture `tools/reference/reproduce-retrogen-past-features.sh`:
30 extracted status/target rows SHA-256
`d502e9517f2dca0e079d1a3d7ae9f75dbef06bcd5e309bac118be14ed4148ff0`;
`--spawn` uses actual original RNG modules for 64 signed seeds and five
signed chunk positions, 320 rows (36 refused) SHA-256
`007519a983484a1d4d58c8f522dc36cbbb0d19eb047a5ec0cba1beb2fca81466`.
These are native source/algorithm witnesses, not full server receipts.

The extended physical InterruptedBelowZeroRetrogenTest compares all
six valid earlier-target saved prefix combinations against an actual
same-seed full SPAWN-target completion. Every promotion produces exact
50,041 FULL bytes, preserves all 81,920 above-zero cells and 224
neighbor slots, and performs one feature pass only for TERRAIN.
Three reached-target marker combinations and the unproved seed remain
refused; already-supported prior unlit and lit resume tests still pass.
No claim on whole scheduler parking/renewal, positive initial-mob
generation, or custom/structure/entity/partial-neighbor handoffs.
