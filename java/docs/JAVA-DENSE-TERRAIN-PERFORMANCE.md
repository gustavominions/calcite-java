# Reuse horizontal interpolation in stock density cells

After the first coarse-corner cache, dense Overworld volumes still interpolated
the same two X/Z planes for every block height inside one Y cell. Keep those
two intermediate values in a bounded, context-owned table for one volume.
The key includes node, horizontal coordinate, Y-cell origin and all grid
sizes; collisions replace entries and do not change values. Keep the existing
float arithmetic order, top-edge clamping and separate fallback for strided,
single-axis, legacy-blended and nonstock requests.

In a same-host paired pre-surface benchmark versus Java `f5119bd`, median
generation time for a full-height seed-42 Overworld chunk fell from 154.74 to
72.07 ms (2.15×). Both groups ran four fresh JVMs alternating order on logical
CPU 2, five warmup rounds and eight measured rounds of three chunks per JVM.
The shared host had other load, so the absolute durations are not directly
comparable to the earlier 88 ms result; only this paired run is. Exact terrain
witnesses matched. Run `TerrainBench overworld 5 8 3` to repeat.

On the separate three-case native adapter comparison
(`overworld-origin`, `overworld-far`, `aquifers-0`), this Java candidate was
174.55 ms per sweep versus 10.90 ms for Calcite `faf2c24c`, with matching
case hashes. That comparison still favors the native adapter roughly 16×
and is not a live-server or per-chunk latency measurement.

Checks: 83 terrain, 210 biome and 1,001 noise exact oracle hashes; 11,416
raw float checks, including stock/legacy blending and strided/shifted volumes;
native witnesses for terrain handoff, fresh lighting and generated features.
