# native stock original-mob biome probability (CAL-3259)

The pinned 26.4.1 bundle has five scalar
`minecraft:gameplay/creature_world_gen_spawn_probability` biome overrides:
badlands/eroded_badlands 0.03, wooded_badlands 0.04, ice_spikes/snowy_plains
0.07. It has no dimension-type override. Native
`world/natural.calx::creature_chances` evaluates the static dimension
and biome layers as f32 with the attribute range [0, 0.9999999].
Previously the normal generated-FULL farm owner declined all five biomes,
even rolls that the native source proves never enter the pack.

Load the finite scalar stock biome overrides into the existing verified
bundle owner. A non-scalar override or unknown biome/dimension remains
unproved, rather than taking a default. The normal generated-FULL owner
now uses the effective f32 threshold for every pack roll, both the first
and all subsequent packs. No region random/constructor work occurs on a
native negative first roll. The top-corner biome still chooses weights and
chance; the actual body position's biome independently chooses traits.
The negative-only private managed proof, all provider and lifecycle
restrictions, supported species and geometry gates remain unchanged.

`tools/reference/reproduce-stock-generation-farm-probability.sh` extracts
the native selection/attempt/wander loop and the pinned native decoration
and region RNG modules at Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
The exact pinned scalar stock chance, pack list, open-grass geometry and
ordinary one-choice warm/temperate variant and sound registries are
controlled fixture inputs. The scope of the scalar finalizer is the
native cow/pig/chicken draw sequence, not arbitrary native mob simulation.
Unsupported selections terminate the scalar fixture at the species
boundary, not as simulated successful mobs. The 43 output rows have
SHA-256 `852b317c69b02112fa6f2eb9af2b10e4273bf729bdd89e4638827d8262295804`.

`calcite.runtime.StockGenerationFarmTest probability` compares five
non-default negative branches (first sample below 0.1 but above the real
biome chance), 24 raw f64 position/f32 yaw/variant/sound/age/follow/
handedness rows for actual positive pig/chicken/cow plans, and four
additional corner-versus-resident biome rows using the same seed. The
seed318 second sample is 0.07724297046661377: it must end a 0.04 pack loop
rather than use the default 0.1. Seed336 has two genuine successive packs
(chicken then cow) with a newly reset native ageable group. Each of the
five positive uniform-biome plans is published through the actual
normal generator's saved FULL/Anvil body and region constructor owner,
then cold readmitted with the same entity rows and no duplicate bodies.
The body biome is independently varied in a detached corner fixture;
it is not represented as a new generated-world claim. Armadillo and
rabbit positive draws still decline the whole plan. Every explicit
biome, including negative rolls, still fails the private managed
default-only receipt predicate, and the actual managed positive-first
roll refusal remains tested. This is not a live dynamic world or a
new native species authority.
