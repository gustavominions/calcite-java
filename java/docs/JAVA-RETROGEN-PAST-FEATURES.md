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
The earlier pre-terrain SPAWN/FULL owner and the prior lit guards remain unchanged.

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


## Pre-terrain physical FULL resume

Native `server/chunk_jobs.calx:saved_of` returns `Saved.Retrogen` when
the effective status has no terrain and a true below-zero marker exists.
`worldgen/scheduler.calx` retains the same independent flags, feeds
past_spawn to TERRAIN and past_features to DECORATE. For an EMPTY or
NOISE_BIOMES source with target FEATURES, INITIALIZE_LIGHT or LIGHT, the
old body's terrain must actually be regenerated under Y=0 while the
ordinary original-mob step is still due after lighting.

Admit this only through the matching unkeyed stock Overworld noise FULL
owner, no structures or custom registry/data changes, exact old 0..255
blend range, canonical marker and complete unlit palettes, no pending
source ticks/marks/entities, an exact empty first original-mob draw, and
a plain physical FULL dependency closure. The saved halo is rechecked
before publication. The FULL promotion clears the retrogen marker.
The earlier SPAWN/FULL admission stays unchanged; no positive
original-mob or partial-neighbor generation.

`InterruptedBelowZeroRetrogenTest early` uses datafix-shaped ordered rerun
intervals and six early-target physical completions against two same-seed
SPAWN-target baselines. Each regenerates 16,319 cells below zero, preserves
81,919 old nonnegative-Y cells and applies the one original bedrock-to-
deepslate change, keeps the missing-bedrock column air, and writes exact
52,147-byte FULL bodies and 48,309-byte chunk packets on cold reopen.
All 224 FULL neighbor slots remain unchanged for each run. A stale halo
cannot publish; a foreign owner, cancelled read, malformed marker/body,
missing FULL dependency and positive first original-mob draw are
refused. These are actual Java generation/storage results with a native
source and RNG witness, not new end-to-end Calx server equivalence.


### Actual level-34 withdrawal and FULL rehold

Native `worldgen/generator.calx:parked_with` chooses the maximum actual
part-way stage (INITIALIZE_LIGHT after decoration) and retains the
below-zero marker only while that stage remains behind its target.
The same proven early pre-terrain source can now acquire the existing
private `ResumedTerrain` border body. No physical write occurs on the
worker. A withdrawal parks it only under the matching stock owner and
the existing permit/source/halo/no-POI storage fences. FEATURES and
INITIALIZE_LIGHT targets lose the marker; LIGHT retains the exact
original marker and rerun interval. The subsequent FULL read uses the
existing immutable receipt if it is still exact, otherwise regenerates
from the current physical closure. This admits no neighboring write
or unsupported seed.

Six real 34→withdrawal→cold FULL runs produced independently checked
18,894-byte marker-free parked bodies and 19,207/19,123-byte LIGHT
marker bodies (EMPTY/NOISE_BIOMES). Each cold FULL and packet matches
the direct same-seed 52,147/48,309-byte completion, with zero repeated
feature passes and all 224 neighboring slots intact. Two actual 34→33
held transitions return `SavedRead.Promote`, a changed halo returns
`SavedRead.Resume` instead, and two additional parked reholds complete
exactly. Stale center/halo, withdrawn worker, physical partial neighbor,
foreign owner and positive initial-mob controls cannot publish a
parked body.


### Remaining stock pre-terrain status IDs

Native `saved_of` uses `!has_terrain(effective_status)`, not an
EMPTY/NOISE_BIOMES whitelist. The same true below-zero source also
arrives from STRUCTURE_STARTS, STRUCTURE_REFERENCES or BIOMES.
`worldgen/blending.calx:old_chunk_of` sets `biomes_done` from
`format.has_noise_biomes(data.status)`; the scheduler retains that
saved noise grid when ready, otherwise `retro_biomes` generates the
lower range while retaining the old upper range. BIOMES therefore
retains the exact saved quart grid even if the old rerun interval
still contains BIOMES. Actual terrain generation recomputes per-block
biomes using these quarts, like native `Worker.terrain`.

The three extra statuses use the same matching unkeyed, structure-
disabled stock Overworld owner, empty structures and entities, canonical
old blend/marker, complete typed block and noise biome containers (the
native old-chunk parser ignores sections without blocks), and a real
per-block biome container at BIOMES. A past-SPAWN/FULL target is
already upgrading and does not need the ordinary empty first draw;
early targets still require it. The same FULL halo, stale receipt and
withdrawal fences apply. This does not add generic structure starts,
references, placement or arbitrary custom generation.

The physical `InterruptedBelowZeroRetrogenTest stages` uses a distinct
old lower-range ocean quart per negative section against fixed plains.
STRUCTURE_STARTS and STRUCTURE_REFERENCES regenerate those quarts;
BIOMES retains all four, and the final stored grid exactly matches
the generation inputs. Across the 12 physical runs, 18,432 quart
values and all final grids match; nine early-target FULL comparisons
are exact to the respective same-seed SPAWN body. Starts/references
produce the same 50,022-byte FULL/46,254-byte packet; BIOMES produces
52,182/48,310 bytes. Six additional marked SPAWN/FULL positive-draw
runs park and cold-resume exactly to their same-seed direct reference.
The three earlier-target positive-draw paths, nonstock dimension type,
positive structure metadata and missing block/per-block-biome containers remain refused.
All 224 physical neighbors remain unchanged in each admitted closure.


### TERRAIN target: actual ordinary decoration remains due

Native historical CARVERS migrates to TERRAIN in
`datafix/chunk.calx:merge_terrain_status`. Unlike historical
NOISE/SURFACE (now BIOMES, losing block-state containers), this
below-zero retrogen still has a complete old terrain and canonical
0..255 blending range. Native `saved_of` and `scheduler.retros` record
both past_features=false and past_spawn=false. TERRAIN still rebuilds
below zero; DECORATE is **not** below-zero-only. Once TERRAIN is
reached and its marker removed, the native read returns SAVED_TERRAIN
with ordinary decoration due, not a fresh terrain job.

Admit all five before-terrain status IDs and the marker-free reached
TERRAIN body through the same exact stock Overworld, no-structures,
empty-mob, full-closure owner. A marker-free terrain needs complete unlit
stock section palettes and valid saved WORLD_SURFACE_WG/OCEAN_FLOOR_WG
maps. The existing parking owner can now store the completed decoration
at INITIALIZE_LIGHT without the marker. No new authority over adjacent
FULL columns: for this unrestricted-feature family the old FULL halo is
restored as an actual read-only imposter, and a mutating feature attempt
towards it refuses the detached cohort, rather than dropping the native
live imposter write. It may still perform positive center features.

`InterruptedBelowZeroRetrogenTest terrain_target`: all five real
pre-terrain status resumes and a physical marker-free TERRAIN cut from
the independent terrain engine produce exactly 58,903 FULL bytes and
54,505 packet bytes. Generation changes 16,383 lower cells and
3,753 real upper cells; the same source with a past-FEATURES marker
preserves all old upper cells. Two actual level-34 withdrawals park
marker-free completions and cold FULL resumes run no feature pass;
an actual held dirty-cut receipt promotes directly. All 224 FULL
neighbor slots remain unchanged. A stone FULL halo produces a real
feature write into an imposter and refuses the whole cohort without
changing either source or halo. Positive initial-mob seed, impossible
still-marked reached TERRAIN and malformed saved WG maps remain
refused.

Remaining native status-family limits: datafixed NOISE/SURFACE/BIOMES
targets that discarded blocks and lack the old blend range need a
different proof; older, partial or malformed palettes; arbitrary
positive saved structures, external imposter writes, original positive
mobs and custom registry/biome/provider data remain outside. Existing
EMPTY/NOISE_BIOMES SPAWN/FULL pre-terrain direct path is preserved; its
broader border scheduling is separate. No whole native server parity
claim is implied by the bounded physical Java cut.
