# Climate router and biome sources

`ClimateRouter` evaluates the pinned 26.4.1 base pack's six climate fields
for the seven built-in noise settings. Its narrow numeric AST includes
named and shifted noise, gradients, spline interpolation, a fresh-world
blend context, and the End outer-island sampler. Quantization and
coordinate order follow the original. The stored table contains the
compiled subset needed for climate, not the full vanilla data pack.

`ClimateBiomeSource` supports fixed, checkerboard, End, and multi-noise
sources. It uses the original parameter-tree ordering and last-leaf tie
behavior, explicit climate lists, Nether and Overworld presets, biome
tags, and section-wise quart palettes. It does not generate density
columns, aquifers, surface materials, structures, or features. The
default listener and dimension-generation scheduler are unchanged.

All **210/210** original `biomes` v1 cases matched both the published
Mojang goldens and the receipt-verified native Calcite rig, pinned to
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. These cases include encoded
quart climate values, named biomes and ordered parameter lists, explicit
nearest searches, generated chunk biomes and codec rejection. The
standalone JDK 21 test samples four paths through the framed adapter and
checks the actual numeric quart palette layout.

The framed JSON reader preserves the sign only for a decimal zero:
climate interval codecs distinguish `-0.0` from `0.0`. Integer parsing,
ordinary decimal precision, document number tokens, and JSON limits
are unchanged.

## Reproduce

From `java/`, with the SHA-verified original Mojang bundle and built
pinned adapters:

```bash
python3 tools/extract-climate-router.py VANILLA_SERVER_BUNDLE \
  src/main/resources/calcite/world/climate-router-26.4.1.json.gz
python3 tools/reference/extract-biome-presets.py --upstream PINNED_UPSTREAM \
  --native CALX_RIG --receipt CALX_RIG_RECEIPT --vanilla VANILLA_RIG_WRAPPER \
  --output src/main/resources/calcite/world/biome-presets-26.4.1.json.gz
./build.sh test
python3 tools/parity_inventory.py --upstream PINNED_UPSTREAM \
  --classes target/jdk-build/classes --native-adapter CALX_RIG \
  --native-receipt CALX_RIG_RECEIPT --probe biomes --native-probe biomes \
  --gate native-slice --report biomes-parity.json
```

The two preset lists (5 Nether and 7,595 Overworld entries) must agree
between both original adapters before generating their compact table.
No Mojang JAR or game client is shipped.
