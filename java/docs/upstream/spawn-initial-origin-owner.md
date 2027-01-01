# Initial natural-spawn category owner

Source: Calx `0a957126`, `world/natural.calx` (`spawn_for_chunk_span`,
`spawn_category_for_chunk`, `chunk_conducts`), `server/level.calx`
(`chunk_flat_surface`, `chunk_flat_layer_state`, `surface`, `chunk_state`,
`known_conductor`), and `world/flat.calx` (`FlatWorld.layered`).
The existing ordinary initial category attempt now keeps the surface, bounded
Y draw, and conductor test on one current FULL body. A stock immutable flat
template carries its already-built constant surface and layer IDs. It is
eligible only through the existing dry exact holder match (including current
live heightmaps and rows), not merely because the dimension is flat. A
changed-then-restored body remains materialized until an actual new FULL
admission, and its live row/conductor lookup is used in the meantime.

X then Z then Y retain the same draws. Exact known RNG owner classes only;
callbacks/custom sources, taped replay, absent FULL, closing/private managed
walks or split resident reads use the existing path. After the draw a
publication/version mismatch uses the existing conductor query on the same
already-selected Y, never another draw. No worker is given a mutable holder,
no new chunk is loaded or ticketed, and cap checks, pack walking, placement,
protection, species, births and other gates are unchanged.

## Evidence

The executable `java/tools/native-witnesses/flat_spawn_origin_witness.calx`
uses the pinned stock registry, actual Calx `FlatWorld.layered`,
`Chunk.height`/state, `LegacyRandom`, and `Natural.spawn_for_chunk_span`.
Each of 768 inputs (four actual layer profiles, 192 seeds each, signed chunk
coordinates) checks real native flat and held category RNG equality.
For 399 closed/bottom picks it also checks the actual native category return
equals exactly the raw seed at the initial Y draw. For 369 open picks it
records the initial outcome separately; remaining pack work is deliberately
not asserted as Java/native whole-category parity. The native fixture's
complete TSV SHA-256 is
`2aa7cf90cd0b3ef6db11c9ccbd59a5ec63ab5039e25bb7c24d1ca6986e00142e`.

`StockFlatSpawnOriginTest` compares those samples with the old scalar result
and new source-owned result on eight physically generated and saved Anvil
columns, then reopens all eight in fresh owners (768 cold comparisons).
It also runs all 399 native closed picks through the actual ordinary
`LiveNaturalSpawning.attempt`, compares 192 mixed-live reads before and
after physical edits/restoration, and has eight custom-RNG/unheld refusals.
Read-only probes do not save terrain or load absent columns; restored live
body identity and sticky materialization survive until withdrawal/reopen.

This completes the initial stock held-probe source at this boundary. No
claim is made for the broader native raw-LCG multi-category fast loop,
worker RNG/continuation/terrain loans, unsupported spawn species or whole
region simulation. No elapsed-time improvement is claimed without a paired
measurement.
