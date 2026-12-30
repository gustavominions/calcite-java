# stock material runs and partitions

The native material interpreter (`worldgen/material.calx:Runs`,
`apply_spans`, `split`) treats each original continuous solid run as
an unresolved partition. Java formerly traversed the entire recursive
material graph separately for each voxel. The stock Java painter now
retains the original run's ceiling, accumulated floor depth and fluid
height, and passes only yet-unanswered positions to the next rule in a
sequence. A condition splits eligible positions; those for which its
child provides no block rejoin the unresolved set.

Constant block rules paint contiguous unresolved ranges. Vertical
anchors, water, stone depth and preliminary surface split at the exact
native integer boundaries. Column noise, hole and steepness make one
column/run decision, and vertical-gradient random sampling is restricted
to its transition band. Negation inverts only the unresolved set.
Biome, temperature, 3D noise, bands and ore retain their existing exact
per-position functions where required. Same block-Y biome reads are
retained within one column (native `Runs.block_biome`). The caller's
quart lookup/clamping, RNG factories, noise math, seeded ore-volume
owner and allowed stock rules are unchanged.

Carving consumes the precomputed material of the original solid runs.
The native dirt re-evaluation after a carved top still uses the scalar
rule at floor depth one. No new provider, pack, save or live-world
authority is introduced.

Run `java/tools/reference/verify-native-stock-surface-spans.py` with
the local native and Java adapters and the pinned source checkout.
Against Calx 0a957126, 22 independently executed material frames and
five fused-carver frames (54 full columns, 4,952,064 expanded block
states) were exact across seven presets, fixed badlands/frozen/sulfur
biomes, checkerboard sources, ore rules, 3D noise, ceiling, water and
clipped extents. Their 1,066,340 wire bytes, including heightmaps and
ordered fluid marks, match. Ordered native row digest (compact JSON
list of probe, case, framed output hash, byte length):
`be8cd93e864a98a363413d927945fb82ecea5a51fc21be3abf01db90a1d5c868`.
