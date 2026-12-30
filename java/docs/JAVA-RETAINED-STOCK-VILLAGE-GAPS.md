# Retained old stock village gaps

Native reference: Calx `0a957126`, official Minecraft 26.4.1 stock
registries, source tool `java/tools/native_retained_village_gaps.calx`.
The five ordinary village IDs are now recognized by the existing active,
no-piece-placement retained owner. Each admitted reference map has exactly
one known village ID. The physical 17×17 native start/ref window remains
unchanged. This does not admit mixed structure IDs, intersecting pieces,
unknown or custom pools, new below-zero starts, initial-mob work or
structure placement.

The reference tool generates actual seed-42 starts at (9,11) with the
respective fixed eligible stock biomes, reads the genuine saved jigsaw
elements and compares the native retained start, references and beardifier.
Each selected gap contains an adapted old reference but no intersecting
piece, so native placement in an actual blank nine-column region writes
no block, block entity, entity, tick, mark or RNG state. All five old
village structures are above zero; their actual beardifier values below
zero are zero. The witness also records the conservative dependency cut
derived from the native rank and DECORATE/FINISH geometry; it does not
assert that a native scheduler requests every column of this cut from a
cold blank world.

| Stock village | Gap | Native pieces | Required terrain slots | Outside 17×17 |
| --- | --- | ---: | ---: | ---: |
| plains | (6,7) | 77 | 225 | 0 |
| desert | (6,8) | 135 | 225 | 0 |
| savanna | (9,7) | 76 | 225 | 0 |
| snowy | (4,10) | 78 | 225 | 15 |
| taiga | (7,7) | 53 | 225 | 15 |

Rank-expanded outer terrain slots are read-only; only the exact required
slots may supply physically present, current-version, position-matching,
canonical lit FULL imposters with complete block state, block biome and
final heightmap data and empty sidecars. No retrogen, blending or upgrade
metadata is allowed there. FULL does not own a transient noise biome
palette; the narrowly scoped outer imposter restore uses its already
validated block biomes while the existing quart reader derives the
generation lookup. No generation, ticket, placement, additional
start/ref authority or write is acquired outside the original cut. Demanded
and retained-positive ticket paths compare the same physical input
receipt; a changed slot invalidates publication.

Native comparison: 419 pieces, 491,520 raw float32 density values,
2,192,523 canonical bytes, SHA-256
`54b36d5d4c2d40f8ffa76f75bcb32977aff1943a310ce976c32a9c9e735ed7bb`.
Original native binary SHA-256
`474959aba6b24eb198711e150c8e2547e19438a8809eedef07e4d256360a303c`.

`RetainedVillageGapsTest` uses the actual physical ticket and cold MCA
owners with four newly admitted families and two stages each (the older
plains physical case is covered by `StructuredLitRetrogenResumeTest`).
Eight byte-identical FULL and chunk packet pairs against the independent
Java legacy terrain/lighting path, all eight cold reopen pairs and
2,364 unchanged neighboring raw NBT records. The independent control
supplies its ordinary transient quart palettes derived from the external
FULL block biomes without modifying the physical input. Exact previous
below-zero terrain, saved quarts, scheduled ticks and postprocessing mark
survive the parked TERRAIN cases; the preterrain path never changes the
above-zero saved blocks. Unbound loaders, old piece intersections and
mixed structure keys are refused. Snowy and taiga additionally exercise
the required outer cut; invalid status, obsolete raw DataVersion, block
entity row, wrong coordinate, missing slot and stale changed raw source
are rejected without changing the center.

This is a bounded old-save/no-placement stock source closure. It does not
establish general active old-structure placement, arbitrary jigsaw
families, modded generation, actual native/JVM region-file layout equality,
or broad live saved-chunk admission.
