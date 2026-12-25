# Detached stock generator pictures (CAL-2493)

Ported the stock picture subset of native `9f978a46c1a0265a9d8107aa779117cdb417acb3`
(`#1742`), together with the slice interface in CAL-2497. This patch follows the
saved-world slice port, on Java port base `05356a51`.

```sh
java -jar calcite-java.jar --render-generator vanilla --assets DIR --seed 5 \
    --area 0,0,31,15 --view heights --out heights.png
java -jar calcite-java.jar --render-generator vanilla --assets DIR --seed 42 \
    --slice -528,496,-513,496 --view biomes --out terrain.png
java -jar calcite-java.jar --render-generator vanilla --seed 5 --view density \
    --function minecraft:overworld/ridges --area -900,-900,899,899 --scale 60 --out density.png
```

The local asset directory has the same verified exports used by the Java
stock server: `surface.json.gz`, `carvers.json.gz`, `features.gz`,
`structures.json.gz`, and `server-26.4.1.jar`. No downloads or login.
Normal stock world settings are shared with `StockWorldInitializer` rather than
reconstructed differently: non-flat and structures enabled, the selected stock
dimension, and a signed long seed or Java string hash for nonnumeric seed text.
The default seed is 0; the default area is -256,-256 through 255,255. Scale is
1..1024, picture size is capped at 67,108,864 pixels, and requested generation is
capped at 262,144 chunks.

Generate exactly the sampled output chunks and, for shaded block maps, the
necessary north-row chunks. For a slice only the sampled line's chunks are
requested. The existing ordinary `StockWorldGeneration` fresh dependency
cohort is used for each center independently, then
`FreshStockLighting.finishStorage` produces its actual terrain document in a
private temporary Anvil region. Reuse the saved renderer for pixels. Remove the
temporary directory on ordinary success/failure; no world lease, active save,
plugin, socket, player session, or entity/POI sidecar is needed for pictures.
Only publish the output PNG after successful generation.

The density path needs no asset directory because it uses the embedded pinned
point-mode Overworld graph. It admits the six literal 26.4.1 noise-router names
`minecraft:overworld/{temperature,vegetation,continents,erosion,depth,ridges}`.
The per-picture finite range and integer color interpolation follow native
`render/density.calx`: negative blue, positive brown, zero neutral, NaN
transparent. Density planes default to Y=64; a density slice defaults to the
whole Overworld height, and explicit heights use the slice rules.
No arbitrary custom density function or non-Overworld point graph is claimed.

Validation on JDK 21:
- Native seed 5 `render_generator` fixture: 2 real generated, lit, and saved
  normal Overworld centers; 32×16 HEIGHTS picture with every pixel opaque.
- A separate independently generated Calx raw-block/biome witness for the normal
  structure-enabled center (-33,31), seed 42, upstream `0a95712650`, compiler
  `ff3db0faa`, data SHA-256
  `774f63cc2041445f928450e9ebd851346391830db41a5064e1ee077df1ca788c`:
  6,144/6,144 full-height slice pixels matched the Java generated and Anvil-read
  image. This is a pixel comparison for that center, not a positive structure
  placement, lighting or scheduler equivalence proof. Optional test input:
  `CALCITE_TEST_NATIVE_FULL_GENERATION_WITNESS` supplies the sealed CGF1
  dense frame (magic, center x/z/minY/height, raw Y/Z/X states then biomes).
- Native ridges 30×30 picture fixture: 900 pixel colors and range checked using
  independent existing Overworld raw point calls. Signed string seed, reversed
  density slice and heights, PNG bytes, view/area combination refusals, exact
  requested chunk planning, and oversized-picture/chunk limits checked.
- Stock export inputs are optional in the test; the actual generation validation
  uses `CALCITE_TEST_SURFACE_ASSETS`, `CALCITE_TEST_CARVER_ASSETS`,
  `CALCITE_TEST_FEATURE_FACTS`, `CALCITE_TEST_STRUCTURE_ASSETS`,
  `CALCITE_TEST_VANILLA_BUNDLE`. The sealed native raw frame is optional and is
  tested only when explicitly provided.

This is not the native shared pregeneration worker scheduler, a plugin source
loader, arbitrary plugin worldgen, `--check-generator` cross-worker comparison,
3D scene/camera, map tag filters, GPU generation or official client proof. The
source port keeps those distinct features pending. No performance comparison.
