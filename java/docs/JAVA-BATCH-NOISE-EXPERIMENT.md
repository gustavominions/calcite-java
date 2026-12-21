# Batch noise experiment

## Result

The per-axis cache experiment was reverted. The uninstrumented eight-case sweep did not improve throughput. The experiment cached lattice cells, fractions and fades by raw coordinate and sampler identity in the owning context. A second variant also covered shifted noise in volume evaluation. The original scalar arithmetic and sampler order were retained.

## Warm comparison

Windows 11, Temurin 21, two forks, two warmups and three measured rounds. The uninstrumented sweep verifies the sealed native outputs before timing.

| Implementation | Eight-case median ms |
| --- | ---: |
| baseline | 3712.974 |
| candidate | 3753.686 |
| native | 448.559 |

The separate instrumented breakdown below averages the per-fork medians. Times are round trips in milliseconds. Java allocation is worker MB per request.

| Case | Java baseline ms | Java candidate ms | Calx ms | Baseline MB | Candidate MB |
| --- | ---: | ---: | ---: | ---: | ---: |
| decorate-amplified-origin | 1762.439 | 1835.388 | 93.058 | 35.189 | 35.420 |
| decorate-biome-beach | 376.119 | 377.769 | 58.255 | 30.444 | 30.452 |
| decorate-biome-end_highlands | 18.412 | 18.426 | 7.119 | 11.565 | 11.566 |
| decorate-biome-forest | 302.773 | 301.762 | 51.775 | 29.341 | 29.349 |
| decorate-biome-jungle | 324.872 | 320.379 | 54.690 | 30.083 | 30.092 |
| decorate-biome-nether_wastes | 100.958 | 98.729 | 19.077 | 17.387 | 17.395 |
| decorate-biome-snowy_plains | 436.325 | 430.096 | 68.043 | 30.838 | 30.846 |
| decorate-overworld-origin | 430.460 | 433.830 | 98.726 | 37.455 | 37.463 |

Amplified engine entry time was 1761.908 ms baseline and 1834.856 ms candidate. The corresponding worker CPU measurements were 1765.625 ms and 1835.938 ms. The separate uninstrumented Amplified comparison gave 1778.181 ms baseline, 1829.488 ms candidate and 34.398 ms Calx. These two runs use different sampling schedules.

The candidate passed the eight sealed output checks and the focused TerrainNoiseTest, TerrainBulkCornerCacheTest, OverworldDenseGridTest and OreCornerReuseTest. The dense test compared 4,997,120 raw floats and checked blocks, heightmaps and fluid marks. This does not prove exhaustive RNG parity for all worlds.

## Next steps

### Stock graph specialization

ClimateRouter already compiles nodes into samplers. Inspect the stock graph shape and extend the guarded plan approach used by OverworldDenseGrid to the amplified graph. Preserve lazy branch evaluation, sampler initialization and the generic custom graph path. Measure the amplified feature and eight-case sweep before retaining a change.

SurfaceTerrain.compileRule already builds rule closures. Profile rule selection and specialize only static rule subtrees that dominate. Preserve short circuiting, coordinate-dependent state and random draws.

### Terrain and section writes

SurfaceTerrain.chunk currently copies base states into a flat array before applying material rules, carving and fluid marks. Evaluate a stock-only path that writes final states directly where dependencies allow. Keep heightmap and fluid updates, empty-section canonicalization, neighbor-dependent surface rules and carving order intact. Inspect NoiseTerrain and chunk section storage before changing palette growth or block counts. Benchmark fresh chunks and sealed feature output independently.

Keep SIMD and native code deferred until these Java experiments have measured results. Avoid FMA or reassociation and compare raw bits and native witnesses for every retained change.
