# detached stock nearest biome source

Calx's D601 `worldgen.locate.nearest_biome` was missing a Java
generation-source owner. It is different from the stronghold
horizontal reservoir and the separately admitted structure locate
passes. `StockWorldGeneration.nearestBiomeSearch()` now constructs
an explicit, worker-local, read-only owner for the actual exact
ordinary vanilla noise generator. It supports the canonical
Overworld, Amplified, Large Biomes, Nether and End source/settings,
dimension and physical level pairs. Written/custom sources, flat,
debug, alternate dimensions/bounds and unrecognized names are not
admitted by this method; no command handler, capability, ticket,
provider, existing save or generated chunk owner changes.

The new `StockNearestBiome` uses the generator's existing source
resolver and exact sampler, preserving its last-leaf order across
sequential searches on the same detached owner. The former answer
is not retained or used as a value cache. The native possible-biome
gate, nearest-first clamped vertical offsets, 32-block XZ perimeter
and 64-block Y sampling, strict squared-distance tie handling,
per-ring sample accounting, and final X/Z/Y quart refinement are
ported directly. Bounds are inherited from the actual level
(`minY+1` through `minY+height`). The native 85,000,000 far bound
and 16,000,000 sample cutoff (checked between perimeters, not
truncating an in-progress perimeter) are preserved. A valid biome
not possible from this source is a completed negative result,
distinct from a refused configuration/invalid registry identity
or a possible search stopped without an answer. There is no
terrain generation or disk read from the search itself.

## actual native D601 comparison

`java/tools/reference/stock_nearest_biome_fixture.calx` uses the
pinned d41d6e11 compiler, verified 26.4.1 JAR registries, authentic
noise settings, `Functions`, `read_source`, `SourceBiomes`, and
the **original** `nearest_biome` implementation. Native
`src/worldgen/locate.calx` SHA-256:
c976127baebbd2004ee136ad676200984ddea87d8aa203c8ddc2853c6bad2950.

The native receipt contains 80 ordered searches (five authentic
presets, two signed seeds, eight requests per owner), 70 found
and 10 impossible/absent. The returned coordinates include 17
off-grid horizontal refinements, 21 vertical differences, signed
seams, actual exact stock biome IDs and world-border-adjacent
origins. All 80 Java searches agree with native on found/possible,
coordinate, biome, stoppedAt, and the exact retained native
last-leaf index; 64 Multi-noise rows and 16 End rows. The finite
actual receipt did not reach the 16M sample exhaustion cutoff;
the source condition is preserved but that exhaustion branch is
not separately proved by the measured cohort. No whole-server,
custom, flat, command, or provider parity claim.

The native TSV is 4,771 bytes, SHA-256
f700be6c0b7a723c2901c76423d8e5798fb8e0cc1225081eb701f45006ad7e98,
stored in `native-stock-nearest-biome.tsv.gz`. Reproduce by copying
the fixture source to the native source root and running:

```sh
cp java/tools/reference/stock_nearest_biome_fixture.calx src/stock_nearest_biome_fixture.calx
calx build --release src/stock_nearest_biome_fixture.calx -o /tmp/stock-nearest-biome
/tmp/stock-nearest-biome /path/to/server-26.4.1.jar > /tmp/native-stock-nearest-biome.tsv
rm src/stock_nearest_biome_fixture.calx
```

Use the pinned compiler and matching native source, not an arbitrary
compiler revision. `NativeStockNearestBiomeTest` uses
`CALCITE_TEST_PLAY_ASSETS` and checks source gates, actual exact
coordinates/biome/leaf order, clamped vertical sample ordering and
cold physical proof described below.

## actual generation and cold physical ownership

The native seed-42 Overworld search from block (17, 68, -20)
selects `minecraft:dark_forest` (native ID 9). The actual Java
stock noise generator at that same accepted source/settings
produces chunk (1,-2) with the ordinary verified template/BE
catalog and structures disabled. The selected quart equals the
native search before lighting. The real `finishStorage` owner
produces an 81,725-byte FULL document, writes it through Anvil
DEFLATE, closes/reopens and obtains byte-identical Java FULL
status and content.

The current Java `finishStorage` FULL preserves its existing
`noise_biomes` extension. The selected cold extension quart
equals the native searched biome, and all 39 actual cold
block-biome cells in that physical section whose established
native biome-zoom corner selects that quart also equal the
native ID. The native current FULL representation does not
retain that transient quart extension. This test deliberately
does **not** assert native raw FULL byte equality or normalize
the Java extension. The search creates no physical data itself;
the physical witness exercises the independent existing stock
generator and saver.

The source receipt comparison passed separately; the physical
receipt passed in an isolated `--physical-only path/to/native.tsv`
run. The complete default test runs both. No prior physical
admission guard is relaxed.
