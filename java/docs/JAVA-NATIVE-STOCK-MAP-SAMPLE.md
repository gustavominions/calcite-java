# Native stock held map sample

The local non-ceiling pixel source of Calx `MapData.update` in
`world/maps.calx` reads the WORLD_SURFACE height, descends through
color-none blocks, calculates native fluid depth and visible color,
then counts colors in ddx-outer/ddz-inner order. The first of tied
colors is retained and the height adds each f64 divided sample, in
that exact order.

The existing Java `WorldChunk.stockMapPixel` reads only an already
admitted owner body. For the exact stock property table and scales
1--4 it now reads the same height/section slots directly, skipping
only a proved empty section during color-none descent (every old
`block` read in that section reports the same pinned air state).
It never skips an uncertain or mixed palette. The native minY
stop, bedrock fallback, fluid IDs / FULL support, minimum-depth
cursor order, integer depth average, native f64 accumulation, and
ordered color winner stay unchanged.

The local tally has two fixed scratch arrays per executing thread.
Only previously touched entries are cleared before each sample,
including a previous refusal. State IDs, the chunk, fluid facts and
prior sample results are not retained. The stock sample's existing
aligned world coordinates, validation, unknown/unsupported fluid
refusals and custom-registry gate are unchanged. Rebound properties
keep the original scalar loop. **Scale zero also keeps the original
scalar default**, based on the controlled timing below. There is
no change to raster scan/resume, holder, weather, peers, map carrier,
dirty rectangle, ticket or packet ownership.

## Native and physical proof

Pinned compiler `d41d6e119a66983359184bdde464281da7c4debb`.
The source hashes are checked by the reproducer:
```sh
java/tools/reference/reproduce-native-stock-map-sample.sh /path/to/pinned-calx \
  > /tmp/native-stock-map-sample.tsv.gz
```

The fixture invokes the **actual native MapData.update** owner over
five actual stock native Chunk palette/heightmap bodies. An isolated
read-only adapter repeats the known body at each fixture position
and traps all unexpected hooks. It is not a server holder or chunk
loader. Five scales, sixteen turns each, 25 complete rasters and
409,600 exact color bytes. Uncompressed output SHA-256
`9c524b9eb50bbb9581c4263143db363cae4261c61187e893921340d045a9b0e6`.

Java independently builds these five bodies, saves and reopens them
in physical Anvil, and calls its existing local raster draw over
the same fixture inputs. Dry rolling heights, empty-column and
bottom color-none edges, transparent spires with enormous empty
gaps, dense transparent descents, mixed fluids and sturdy/nonsturdy
waterlogged states are all included. The original production
reference, the measured candidate, and the final default selection
match every native raster byte (SHA-256
`61cf058f4317c70f09d49402671792145ea759a0e6d479532078150dd2a0a3f9`).
Additionally, 1,705 aligned primitive samples agree on the live,
rebound-scalar and cold bodies, including refusal/reset, all five
scales, and a separate 254-section signed-height control.

Five existing actual holder/raster suites pass:
StockMapDryTerrainOwnerTest (current/full/refused/withdrawn holder
and no demand or write widening), StockWaterMapRasterOwnerTest
(37,840 fluid flags, 32 liquid levels, two physical holders and
cold rescue), StockDryMapRasterOwnerTest, StockCeilingMapRasterOwnerTest
(unchanged 320 ceiling samples and cold rescue), StockEndMapRasterOwnerTest
(25 physical FULL columns, independently stepped physical holders).

## Scoped measurement and selection

The pre-selection comparison used the exact original and direct
source candidate at all five scales. Same JDK 21, CPU 8 affinity,
fixed heap 256 MiB, three fresh JVMs each ABBAAB, 70 warmup passes
per scale over the five aligned bodies. Eight measured batches of
20 full-body passes at each scale (1,280 columns/pass total). The
same primitive result digest
`d81178f2e6c42b5a65ff9fa2d8144a6edf35d5554c6ca87845762dedb6d0a0d1`
holds in every fork. The raw batch record is
`evidence/native-stock-map-sample-java-ab.tsv`.

Median of fork medians for source sampling:

| Scale | Wall A -> candidate (ms) | Thread CPU A -> candidate (ms) | Allocation reduction |
|---|---:|---:|---:|
| 0 (not selected) | 13.715 -> 16.305 | 9.228 -> 8.130 | 91.66% |
| 1 | 6.841 -> 5.413 | 6.323 -> 4.655 | 91.67% |
| 2 | 5.193 -> 4.376 | 5.236 -> 4.389 | 91.66% |
| 3 | 5.031 -> 4.665 | 5.038 -> 4.690 | 91.65% |
| 4 | 7.198 -> 4.894 | 7.067 -> 4.920 | 91.59% |

All direct-candidate allocations fall substantially and consistently
in every scale/fork. The timing dispersion is visible in the raw
measurements: not every fork is faster, and scale-zero's median
wall worsened despite the CPU and allocation gain. The final owner
selects scales 1--4 only. The original scale-zero default remains
unchanged, **so the candidate's scale-zero reduction is not a
shipped gain**. The private direct method retains its scalar
one-sample comparison path; to reproduce the original experiment
in an isolated source copy, temporarily omit the `area>1`
selection condition and run the same BenchmarkStockMapSample.
No live option or per-peer override is added.

This measures the Java held source sample, not a whole-map
render/checkpoint, holder acquisition, network, TPS, or native-vs-Java
server comparison.
