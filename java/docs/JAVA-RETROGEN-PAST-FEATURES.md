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

Remaining native scope after the TERRAIN cut includes the distinct
datafixed NOISE/SURFACE→BIOMES lost-terrain body, covered next, as well
as older, partial or malformed palettes, arbitrary positive saved
structures, external imposter writes, original positive mobs and
custom registry/biome/provider data. Existing
EMPTY/NOISE_BIOMES SPAWN/FULL pre-terrain direct path is preserved; its
broader border scheduling is separate. No whole native server parity
claim is implied by the bounded physical Java cut.


### BIOMES target: the old terrain was lost by a different datafix

Native `datafix/chunk.calx:merge_terrain_status` (5013) maps historical
NOISE/SURFACE to BIOMES and, when that was the retrogen target, removes
all block containers, heightmaps and blending. MoveNoiseBiomesFix (5116)
keeps the true below-zero marker and ordered rerun interval; 5122 skips
blending for a BIOMES target. This is **not** the preserved old
terrain receipt. Native `predict_status` first promotes an older
bedrock-bearing pre-noise status to NOISE or later; BIOMES is therefore
the earliest canonical target in this historical datafix family.
`saved_of` returns Saved.Retrogen with past_features=false and
past_spawn=false. `old_chunk_of` has no old-area input in the absence
of blending, so the scheduler uses the fresh biome grid (still with
possible blending from neighbors), not retro_biomes over stale saved
quarts. `make_retro` generates only -64..-1 over the padded old air
body; ordinary unrestricted decoration and the initial-mob step are
still due.

Admit only the already-current exact migrated shape: pre-BIOMES
status, typed true marker ending at BIOMES, no old blend, no block
containers anywhere, no heightmaps/upgrade/tick/entity/structure
payload, optional valid stale biome palettes, and unique in-range
section records. The matching stock Overworld owner requires the
empty original-mob proof and a plain FULL halo. Imposter writes
refuse rather than disappear. The old complete preserved-terrain
admission remains separate. Sparse old section records and complete
old obsolete biome-only sections are given the same generated
section identity/order on publication; unknown source metadata is
not discarded. No arbitrary partially missing-block old terrain is
interpreted as this datafix.

An actual level-34 detaching owner may park the lost-target result
at INITIALIZE_LIGHT without its marker or blend. The cold source is
then native ordinary Saved.Decorated. For an exact complete ordinary
unlit stock body with an actual 225-slot plain generator dependency
closure, the matching stock/empty-mob owner resumes saved terrain,
runs no feature pass, then finishes FULL lighting and heightmaps.
The previous direct promotion remains available if that complete
closure or matching generator is absent. There is no synthetic lost
marker, and no new authority over neighboring columns.

`InterruptedBelowZeroRetrogenTest lost_terrain` creates eight real
historical 5012 images (NOISE/SURFACE × four saved stages), runs the
existing 5013/5116/5122 migration and stamps current version before
writing them to actual Anvil slots. Both sparse and complete old
section shapes produce byte-identical 66,411-byte FULL bodies and
62,653-byte packets, including cold reopen, while regenerating all
12,288 tested stale-desert quarts to the actual fresh plains and
16,280 lower blocks. Independent terrain cuts preserve all 81,920
air cells above zero in each run. An additional physical old FULL
neighbor supplies 1,024 ocean-blended quarts to the lost-source
fresh grid without retaining the source's stale desert quarts.
The actual held FULL receipt and marker-free ordinary cold park
both match the direct result byte-for-byte, without feature replay.
A distant partial halo retains the previous ordinary promotion;
positive live imposter writes leave source and halo unchanged.
Malformed mixed preserved/lost blocks, blend, heightmaps or rerun
list, and a positive original-mob draw all refuse. These are exact
physical Java results and source-level native datafix/scheduler
proof, not an unrestricted old-version migration or end-to-end
native server claim.

Canonical historical retrogen target families from BIOMES through
FULL now have scoped physical source coverage. The remaining older
EMPTY/NOISE_BIOMES SPAWN/FULL level-34 schedule receives the separate
strict receipt below; mutable imposter/partial dependencies,
positive original mob/entity/structure/provider data and arbitrary
legacy/corrupt records remain outside this scoped port.

### Existing past-SPAWN preterrain source: strict border receipt

For EMPTY or NOISE_BIOMES with target SPAWN/FULL, native saved_of
still returns Saved.Retrogen and preserves both past_features and
past_spawn. Its terrain is regenerated below zero, its old upper
range stays read-only for decoration, and parked_with keeps the
marker at INITIALIZE_LIGHT strictly below that target. The previous
Java direct FULL source and its historical broader fallback remain
unchanged.

An explicit strict legacy border bit travels from the physical
border inspection through the exact stock generation lane and the
private ResumedTerrain receipt. It is issued only for a complete
canonical old-range modern source and complete plain FULL halo.
The detached generator treats those FULL neighbors as read-only
imposters, refusing a real feature write; only the center may park.
The original source, generator settings, whole halo and live
permit must still match at withdrawal or FULL promotion. The
ordinary initial-mob first draw is irrelevant for a real
past-SPAWN target, which is already upgrading. No new marker,
source status or generic positive initial-mob path is inferred.
If the source or halo changes after the receipt, no reuse or park
is authorized; the previous direct legacy FULL path may still
perform its existing supported read and regenerate. A missing
complete halo or noncanonical old marker retains the old occupied
border/direct FULL behavior.

`InterruptedBelowZeroRetrogenTest legacy_border` compares four real
EMPTY/NOISE_BIOMES × SPAWN/FULL level-34 withdrawals and cold FULL
resumes under a seed whose ordinary initial-mob first draw is
positive. PARKED marker-bearing INITIALIZE_LIGHT bodies are
17,176/17,191 bytes for SPAWN/FULL. All direct, held and cold
promotions equal the prior direct owner byte-for-byte: 52,194-byte
FULL and 48,309-byte packet, all 81,920 old nonnegative-Y cells
unchanged, 224 physical neighbors intact, no repeated feature
pass on cold reopen. Four held FULL receipts report Promote;
a stale halo correctly reports Resume. Stale center/halo and a
withdrawn worker cannot park. A real FULL-neighbor feature
mutation refuses the strict body without changing either source
or halo; incomplete halo and the historically accepted source
without an explicit light flag still use the previous direct
fallback but cannot acquire the new border receipt.

These guarded cases cover the canonical historical below-zero
status and target families, not all native scheduler lifecycles.
Positive actual generator mob/entity/structure work, live
imposter commits, arbitrary partial sources, custom providers and
older/corrupt physical layouts remain distinct missing work.

### Structure-enabled stock: exact zero native influence, not placement

Native scheduler `retro_starts` retains saved starts and only adds
fresh starts whose whole pieces' boxes lie inside -64..-1 and whose
set was not already saved. Native `refs_of` / `create_references`
uses saved or fresh starts within eight chunks of the receiving
column. A saved empty center alone does not establish empty
influence; a real saved start in the outer ring or a fresh start
may still affect it.

For the guarded pre-terrain sources and complete marker-free
reached TERRAIN/DECORATION above, a structure-enabled stock
Overworld may now complete FULL only when the actual matching
generator and storage owner acquire both proofs:

* Current physical 17×17 start/ref window (center plus all 288
  neighbors) from the existing world-owned region read, including
  the outer ring that the feature terrain closure did not require.
  Every neighbor is physical FULL; all 289 metadata compounds
  contain no saved starts or references. A missing, historical,
  malformed or positive source refuses the receipt.
* The actual stock `FreshWorldTerrain.structureProof` for that
  center has no fresh starts/references and no density adaptation.
  This is stronger than the native below-zero fresh-start filter:
  any positive fresh influence is refused, not silently ignored.

The immutable proof binds the exact seed, noise settings, biome
source, bounds and center. The private body uses the existing
non-placement generator only when that influence is proven empty;
its FULL neighbors are strict read-only imposters. Original-mob
admission remains unchanged. Before save the actual storage owner
rereads and compares the extended physical closure, including
all outer-ring bytes. This first cut is a FULL demand source; the
explicit existing border owner follows below. Neither adds start
generation, structure tickets, missing neighbor authority or
structure writes. Existing ordinary fallback remains separate.

`InterruptedBelowZeroRetrogenTest zero_structures` needs the
pinned stock structure and server assets in addition to the
standard terrain assets. A real structure-enabled stock Overworld
at (20,20), fixed the_void, same seed as the structure-disabled
control, has an actual empty fresh proof. The physical early
LIGHT-target result is byte-exact to the disabled control:
43,338 FULL and 40,069 packet bytes, including cold reopen.
Separate marker-free reached TERRAIN (one feature pass due),
reached FEATURES (zero repeat) and migrated lost-BIOMES cuts
also match their independent same-seed structure-disabled results.
All 288 physical FULL neighbors survive. A missing, historical
or stale outer slot, a real positive saved reference in the outer
ring, foreign generator and positive original-mob draw refuse.
A known normal stock seed-42 shipwreck scene at (-46,28) supplies
an actual positive fresh proof despite physically empty saved
starts/refs; that entire source is refused before any publication.

No positive below-zero structure placement or saved-structure
reload/merge is claimed; arbitrary provider or native scheduler
interactions and mutable live imposters remain distinct work.

### Zero-structure demanded border and cold rehold

The existing level-34 demand can now carry an explicit zero-structure
TerrainInput mode and a private ResumedTerrain receipt with that
mode, distinct from ordinary and strict legacy-border receipts.
Its only extra read is the same physical 17×17 saved starts/ref
window within the existing world storage owner's region span; it
does not issue a new ticket or create a missing slot. The worker
must obtain the same actual empty fresh structure/density proof,
guarded mob state and read-only FULL halo before retaining a
decorated body. A changed center, missing/stale outer source or
positive saved/fresh structure refuses the private result.

On actual withdrawal, the owner revalidates the live permit, raw
source, whole extended neighborhood, matching generator and
no sidecar authority. It can park the completed body at
INITIALIZE_LIGHT, retaining the old marker only below its target
or dropping it exactly when reached. A held FULL rehold consumes
only the same zero-mode saved receipt and compares the whole
17×17 input again; stale input requires a new proof and generation.
Cold marked parked sources also require the exact zero proof,
rather than guessing that an empty saved center is sufficient.

The lost-BIOMES marker-free park is native ordinary Saved.Decorated.
For that exact complete ordinary unlit shape in a structure-enabled
world, the existing matching generator can optionally use the zero
receipt and finish saved terrain without repeating decoration. If
the complete physical/fresh proof cannot be established, the older
ordinary FULL/light promotion remains available. No still-marked
zero-retrogen path infers new structure authority from that
ordinary fallback.

The directed `zero_structures` test now executes three actual parks:
LIGHT (marker retained), reached TERRAIN (marker retired, old blend)
and migrated lost BIOMES (marker retired, no blend). All cold
resumes run zero feature passes and match their independent direct
disabled controls byte-for-byte. The real held LIGHT and reached
FEATURES FULL transitions report Promote; a changed outer-ring
receipt reports Resume and recomputes the proof. Withdrawn/stale
center/outer, missing/old outer slot, positive saved ref, positive
fresh stock shipwreck and positive original-mob controls cannot
park or publish a new retrogen body. A partial outer halo for the
ordinary marker-free lost cut uses the previous ordinary fallback.

No positive saved/fresh structure placement, live imposter commits,
custom providers, new tickets or background region scans are
claimed.

### Exact native ordinary FULL in zero-structure active terrain

The original empty stock start proof is unchanged. An active old
preterrain or TERRAIN source may now read current complete lit ordinary
FULL imposters without the transient `noise_biomes` palette. The same
native finalized FULL reader as the positive village gap verifies the
actual block/biome palettes, final heightmaps, light and empty sidecars.
In the zero owner the physical structures compound must independently
be empty. Existing two-palette legacy imposters and the already
decorated terminal light owner retain their earlier paths. Provider
biome metadata and old/corrupt ordinary FULL are not substituted for
the actual source.

The 17×17 starts proof does not expand. The rank-ordered terrain cut may
also contain 15 required read-only FULL slots outside that proof; the
physical raw version of a finalized ordinary source there must be current
before the datafixer can normalize it. This exact check applies to the
same active cut during demanded reading, held level-34 acquisition,
withdrawal and definitive publication. The old two-palette legacy route
retains its previous version gates. No new ticket, generation, placement
or start/ref authority is acquired outside the native cut.

`InterruptedBelowZeroRetrogenTest zero_native_full <native-rows>`
uses the existing actual Calx 0a957126
`native_retained_full_imposters.calx` source (raw SHA-256
`10195e6b2352f57cc0a1ee0c6cf194ceab32fb7692eb7f598685fd86d86bdae1`).
The source is a genuine native lit FULL with mixed final block biomes
and empty structures, assigned to each non-center physical slot.
Rank-6 (4,10) has the already native-proved 225 terrain slots, including
15 exterior to 17×17. The active stock fixed-the_void generator
independently proves its empty preserved structures and density.
The structure-disabled control uses identical blocks/biomes and derives
its ordinary transient quart fixture only for the comparison.

Two demanded native-source FULL/packet pairs are exact to this
independent owner: preterrain 44,424 / 41,097 bytes, parked TERRAIN
44,427 / 41,098. Both cold reopens are exact. Real stale exterior
level-34 park refuses without center publication; actual valid park
reopens cold without a repeated feature pass, and held promotion
equals the direct FULL/packet result. Three physical sweeps retain
909 unchanged raw neighbor records. Obsolete raw outer version,
provider biome metadata, nonempty exterior references and a missing
required outer slot refuse without writing the center. No positive
structure placement, provider or ordinary unknown input admission.

### Structure-disabled native ordinary FULL active source

The existing stock structure-disabled guarded preterrain, parked TERRAIN
and strict legacy-border owners now have an explicit finalized-FULL
receipt. It is selected only by the matching physical storage owner's
known current raw active empty-structure center, never by the generic
legacy resume/fresh/historical fallback. The same ordinary native FULL
contract as the earlier positive/zero structure work requires the
complete current lit block/biome/final-heightmap input, empty explicit
structures and empty sidecars, with no provider or legacy metadata.
All required non-center slots must meet this contract when any native
finalized ordinary FULL input selects this new mode. Legacy two-palette
inputs still use their former independent route; mixed input is refused
by the new owner rather than guessing missing transient palettes.

The existing rank-ordered terrain cut is unchanged, with no additional
17×17 start window, ticket or slot acquisition. Physical raw DataVersion
is checked before normalization, the worker acquires the same exact
current source and complete read-only terrain cut, strict imposter
writes remain refused, and the same source bytes are rechecked at
definitive FULL publication or existing level-34 withdrawal. The
already-decorated terminal light owner and historical generic fallback
remain separate. A strict legacy-border probe can recognize the new
complete native FULL cut without creating missing columns.

`InterruptedBelowZeroRetrogenTest plain_native_full <native-rows>`
reuses the native actual lit FULL rows from
`native_retained_full_imposters.calx`, raw SHA-256
`10195e6b2352f57cc0a1ee0c6cf194ceab32fb7692eb7f598685fd86d86bdae1`.
The rank-6 fixture (4,10) puts the genuine native stock FULL body at only
the 224 required non-center terrain positions, with physical coordinates
assigned; no starts window is needed. The native rank geometry was
already established by the village witness. An independent previous
structure-disabled owner uses the same saved blocks/biomes projected to
its transient quart fixture.

Three physical demanded FULL/packet pairs match exactly, including
cold reopen: guarded preterrain 44,424 / 41,097 bytes, parked TERRAIN
44,427 / 41,098 and strict past-SPAWN with positive ordinary first mob
draw 53,073 / 49,314. In the guarded case a stale exterior level-34
park is refused, an actual valid withdrawal parks at INITIALIZE_LIGHT,
and cold completion reproduces the direct result without another
feature pass. In the strict past-SPAWN case the existing physical park
eligibility refuses that particular body without changing the source;
the exact same held FULL result remains demand-promotable. The park
eligibility was not weakened. Five physical sweeps retain 1,120
unchanged neighbor records; an unrelated physical slot remains absent.
Obsolete raw versions, provider biome metadata, nonempty structures,
mixed new/legacy input, missing required exterior slot, and a foreign
generator are refused. No new structure, provider, legacy normalization,
original-mob or sidecar authority is claimed.
