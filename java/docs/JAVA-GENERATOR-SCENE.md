# Detached stock generator 3D pictures (CAL-2498)

This portion of `f1d87082ffd0b58d79f211140ca115226d289bf3` (#1767)
connects the existing CAL-2493 stock generator picture path to the CAL-2498
read-only 3D renderer.

```sh
java -jar calcite-java.jar --render-generator vanilla --assets DIR --seed 42 \
    --look 45,30 --view biomes --size 96,80 --area -528,496,-513,511 \
    --y -16,95 --out generated.png
```

A 3D picture requests every chunk intersecting the area rather than a map's
sparse sampled rows or a slice's line. Check the native 4,096-chunk and
picture-size limits before opening/generating assets. Reuse the normal stock
settings, independent ordinary fresh cohorts and lit terrain Anvil documents
in the private temporary folder. The same `SavedSceneRenderer`, outline
tables, camera, height cut, palette and ray composition then draw the
generated region. Perspective is selected by FOV or explicit camera position;
density, slice and a nonunit scale are not combined with 3D.

Validation: literal native 9-center 48×48 plan, negative cross-region
positions, native 4,160-chunk refusal, invalid camera, height and picture
combinations before reading assets. Actual normal structures-enabled seed
42 center (-33,31) generated and rendered through the **CLI**, 96×80 pixels
of which 1,596 had visible coverage. The independently sealed native Calx raw
center (`0a95712650`, compiler `ff3db0faa`, dense frame SHA-256
`774f63cc2041445f928450e9ebd851346391830db41a5064e1ee077df1ca788c`)
was reconstructed into stock section block and upscaled biome palettes, then
drawn through the same separately tested saved scene renderer. All
7,680/7,680 pixels equaled the actual generated PNG. This establishes the
specific generated-body-to-render result, not an independent native ray
renderer byte comparison or general positive structure placement.
The prior generator density/planning command test still passes.

Use the same explicit stock asset environment variables as
`StockGeneratorRendererTest` for the actual `StockGeneratorSceneTest`.
`CALCITE_TEST_NATIVE_FULL_GENERATION_WITNESS` is an optional sealed input to
the comparison; no remote files, active world or authentication are involved.

Still pending: native block filters and structure overlays/selection,
plugin-defined generators, `--check-generator` worker determinism and GPU.
No performance or live server claim.
