# generator named density pictures (CAL-2493 / #1742)

Actual native source on `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`render/generate.calx` density picture dispatch,
`render/generator.calx` `Fresh.density`, `worldgen/generator.calx`
`Terrain.new`, `worldgen/terrain.calx` `read_shape` and
`render/density.calx` point sampling.

Previously the standalone Java picture admitted six asset-free Overworld
roots only. With `--assets DIR` containing the verified official
`server-26.4.1.jar`, it now admits **all 55 named density functions
actually present in that stock bundle**, including surface/final density,
cave, vein, blended noise, End islands, amplified/large-biome named graphs,
shifts and gradients. Names are read from that authenticated bundle, not
a hardcoded whitelist or the unrelated climate-router field names.

    --render-generator vanilla --assets DIR --view density \
        --function overworld/final_density --seed 42 --area -11,-9,5,3 --y 64 --scale 2
    --render-generator vanilla --assets DIR --dimension the_nether --view density \
        --function nether/base_3d_noise --slice -9,7,5,-6 --y -8,17 --scale 3
    --render-generator vanilla --assets DIR --dimension the_end --view density \
        --function end/islands --area -1028,993,-1004,1017 --scale 3

The same existing seeded stock density graph compiler is used, rather
than rewriting graph math. The selected dimension sets its actual
`overworld`, `nether` or `end` noise settings, legacy random flag,
noise minimum/height and sea-level anchors. Picture sampling is point
mode with cached=false, just as the native renderer uses
`Context.new(false)`; no terrain volume interpolation or server/world
state enters the picture. The density slice's default range remains
the complete dimension's block height (Overworld -64..319, Nether and End
0..255), not the selected noise shape's potentially smaller height.
Explicit density heights are still allowed outside the world's block
bounds, as native permits them. Existing asset-free six Overworld
roots continue to work through the earlier exact graph projection.

Unknown names, unsupported dimensions, invalid options and an unverified
bundle fail without replacing the output PNG. Other generator plugins and
arbitrary custom/plugin-supplied density definitions are still explicitly
unsupported. No plugin, custom registry, keyed seed-protection, live
blend/structure context, GPU or performance claim is made here.

## Verification

`StockNamedDensityPictureTest` drives the actual named compiler in the
verified stock asset view. All 55 functions, independently selected in
all three normal stock dimensions, with seeds 42 and -760192837465,
33 real point coordinates each (including negative and extreme x/z,
negative y, sea, chunk/height boundaries), produce **330/330 exact rows,
10,890/10,890 native raw float bits**.

The independent source fixture was produced twice: the native
`density` adapter with the selected noise settings and cached=false,
and the actual native `Terrain.new` from the same official bundle,
copying its functions and sampling the named roots through
`Context.new(false)`, exactly as the standalone density picture.
The native raw rows from actual `Terrain.new` and the adapter agree
10,890/10,890; Java's actual point compiler agrees on all six sealed
aggregate digests. The independent source witness
`java/tools/native-witnesses/generator_density_witness.calx` runs
against the pinned native revision/compiler `ff3db0faa`; its stdout
SHA-256 is
`5f0a070d6f3206583aff4ed25e6c13018d8a809b4a68f2c7121f27b68783c0a5`.
For a reproducibility run, place it under
`src/rig/generator_density_witness.calx` in a scratch native checkout
with the verified local `oracle/jars/server-26.4.1.jar` and build
with the pinned compiler.

The test additionally checks 223/223 pixels and exact raw finite
min/max ranges in actual Java map/slice pictures, using the actual native
`render.density.draw` implementation and its seeded point-mode graph, across
new Overworld final_density, Nether base_3d_noise, End islands and
End's full-height y slice. A real CLI invocation writes the expected
PNG; an absent named function and a non-authenticated bundle preserve
it. The old native 900-pixel ridges fixture, asset-free six-root picture
compatibility and old slice/option regressions also passed. The checked-in native direct picture witness
`java/tools/native-witnesses/generator_density_picture_witness.calx`
uses those same stock presets/anchors and the source renderer directly;
its stdout SHA-256 is
`26b8dfdd7da92b71b5459e5bbe12150da28c64c411dd3551a761c325deb049ae`.
All four native direct ranges and all 223 ARGB values agree, including
the two-dimensional Nether cut. These are point/density picture receipts, not proof of terrain, arbitrary
plugin graph or playable server parity.
