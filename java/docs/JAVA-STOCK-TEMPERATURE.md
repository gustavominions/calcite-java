# Stock temperature decision owner

The ordinary verified stock temperature owner now ports native
`worldgen/temperature.calx::warm_enough_to_rain` and the two lazy column fields
used by `worldgen/material_fast.calx` temperature spans and
`worldgen/features.calx::cold_at` (freeze top layer). Native's conservative
simplex bound is `|temperature_noise.get2 * 8| < 22 < 25`: definite warm and
cold results avoid the noise evaluation; uncertain results still use the
original f32 operations and frozen patch noise. The old exact raw temperature
API and iceberg's stricter `>0.1` threshold remain unchanged. Outside the
bounded stock vertical domain, the public rain predicate uses the scalar API.

The existing `SurfaceTerrain.Cursor` and actual freeze-top feature retain only
one lazy XZ sample of each field, reset for every column; biome metadata may
change with Y. No cross-chunk/global cache, random-stream change, biome
admission, weather ownership or terrain-rule order change. Actual lake freeze,
scattered structure temperature tests and ordinary live biome rain use the
same bounded native predicate. Surface raw temperature checks preserve original
f32 results, and a cold feature still uses the actual biome, precipitation,
state and survival gates.

`java/tools/native_stock_temperature.calx` uses actual native
`Temperatures.read/at/warm_enough_to_rain/rains` and the pinned vanilla jar for
all 68 native biome IDs. `calcite.world.NativeStockTemperatureTest` takes the
raw native file (optional) and `CALCITE_TEST_SURFACE_ASSETS`. All 208,896 raw
temperatures and threshold decisions are exact, 50,636 cold and 104,692 native
raining. Signed world borders, snow line, both frozen patch types, near-bound
heights, four sea levels and alternating biomes within a column are covered.
Native 1,253,784 bytes SHA-256
`ef1ccd22976abeace1f137d533b2f74b9af6929abe45098f8db7639169f20e15`;
Java temperature+warm rows SHA-256
`ddf7ac278bd7d90ca916381ba5e92ab944a2e2f7f426af1268723eac3a16d714`.
`java/tools/verify-native-stock-temperature.py` checks the real native adapter:
12 complete material/carver/feature frames, 23 operations and 1,211,672 exact
bytes (frozen ocean/deep frozen, mountains, taiga, authored temperature,
actual freeze top and full frozen-ocean/snowy-plains decoration).

Scoped Java-only paired A/B, JDK21 CPU6, three fresh forks, four warmups and
five measured pairs per fork, matching output hashes: 557,056 actual
`StockSpawnSettings.rains` queries per sample across 68 stock biomes and heights
of -64..319. Pooled p50 elapsed 31.898→22.871 ms and thread CPU
16.440→11.995 ms; 15/15 elapsed and 14/15 CPU wins, median paired 1.359× elapsed
and 1.467× CPU. The six-column default material workload (frozen ocean and
snowy slopes) was mixed: pooled elapsed 636.833→639.829 ms, CPU
312.070→308.009 ms, only 8/15 wins each. That full workload is **not** a
confirmed performance gain. This ports the native temperature owner; it is
not a full server or Calx-vs-Java speedup estimate.
