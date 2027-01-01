# Saved-world 3D pictures (CAL-2498)

Ported the unfiltered saved-world camera, shape and ray portions of native
`f1d87082ffd0b58d79f211140ca115226d289bf3` (`#1767`) after the saved slice
and stock-generator-picture ports on base `05356a51`.

```sh
java -jar calcite-java.jar --render WORLD --look 45,35 --size 800,600 --out scene.png
java -jar calcite-java.jar --render WORLD --look 20,35 --fov 50 --from 0,150,-20 \
    --area -32,-32,31,31 --y 40,100 --view biomes --out scene-biomes.png
```

Minecraft yaw and pitch, quarter-turn directions with exactly zero transverse
components, orthographic fit, perspective FOV, optional explicit camera
position and near-plane line clipping follow `render/camera.calx`. An
explicit camera position without FOV uses 70 degrees. The default image is
1,280×960; the maximum is 16,384 per axis and 67,108,864 pixels, and the
requested area is capped at 4,096 chunks, including missing ones. A slice or a
nonunit map scale cannot also be requested with `--look`.

The saved-world reader reuses the historical map decoder and its read-only
Anvil access. The 3D palette is separate: native outline boxes (not collision
shapes), thin-plant clamp, water/lava handling, translucent glass, ice,
waterlogged partial shapes, named unknown-block fallback, and native colors
of blocks normally clear in a 2D map. Block, biome and height views use the
same native scene shading (top 1.0, z 0.8, x 0.6, bottom 0.5).
The scene finds the exact visible-block bounds clipped by area and height;
traverses empty sections and blocks with native ray hit/axis ordering; and
mixes translucent consecutive equal colors once (60% coverage) as native
does. Four rays per pixel, premultiplied accumulation and native integer
rounding produce RGBA. No GPU, gameplay light, textures or shadows.
No world is started or modified; output PNG follows the existing atomic
render output path.

The bundled text resource `outline-scene-26.4.1.b64` now contains the shared
native **raw** outline geometry: exactly 37,840 state shape/fluid entries,
866 distinct shape IDs, 2,434 boxes (2,396 quantized + 38 exact), and the
native moved-state/offset profiles. The reader verifies the payload SHA-256
`11d96a110f1e8b4a8a50b81cd18fb20f88b3860abfb0337ba97ca042fd3dd697`.
The actual renderer still clamps its own projection without applying positional
offsets. This reproduces the former entire clamped payload SHA-256
`f54315c8a5d0a26cbfad087f0a7784e0b2951c9e64d97b921a5adb20e6eadaed`
byte-for-byte. See [stock selection geometry](JAVA-STOCK-SELECTION-GEOMETRY.md).
Regenerate deterministically from a local pinned native checkout:

```sh
python3 java/tools/export-scene-outline.py /path/to/calcite \
    java/src/main/resources/calcite/world/outline-scene-26.4.1.b64
```

The exporter verifies `0a95712650` native `outline_shapes.calx` and
`block_facts.calx`, `block_flags.calx` and `fluid_faces.calx` source digests; no game download is needed. The previous raw clamped resource can still be reproduced with `--legacy-render`.

Validation on JDK 21, actual read-only Anvil fixtures:
- 96 literal native camera fit combinations and 768 corner rays, plus eight
  exact axis directions.
- Every 1,311 default block type matches native 2D clear/visible conditions,
  including the native unseen outline set. The entire pinned 37,840 state
  table and 2,434 shape boxes load from their checked digest.
- 100,000 literal native face-shading and perspective-silhouette pixel
  comparisons, exact.
- Native transparent-water, multiple glass layers, wet top/bottom slabs,
  dry half-slab and camera-inside cases, including exact ray-depth checks.
- 3,000 seeded rays compared against independent brute-force nearest-shape
  search (678 hits, no divergence, native shape intersection kernel shared
  exactly as in native test). This is not a separate native binary pixel
  benchmark.
- Area, vertical and biome cuts; repeated identical perspective PNG bytes;
  invalid camera, dimensions, height and option combinations leave the PNG
  unchanged, and source-world bytes remain unchanged.
- Previous `SavedMapRendererTest` and `SavedTerrainSliceTest` pass, including
  20,348 slice pixel comparisons.

Still pending in CAL-2498: structure start/reference collection, `--structures`
box overlays and `--structure` selection, `--only`/`--without` registry/tag
filters across all views, and connecting the detached generator command to the
3D scene. No parity or performance claim is made for these pending surfaces.

## Native parallel picture bands

The actual saved and detached generator scene owner now runs the native
eight-row partition, admitting up to 64 bands before the next group. Each
worker reads the immutable loaded scene and writes disjoint rows of the
same private, unpublished image; structure depth/color/mark scratch is
primitive, band-local and bounded by the heap and processor count. The
original sample order, floating-point operations and integer rounding are
unchanged. All workers join before publication or a canceled render releases
its private terrain; no shared server executor or global cache is used.

`SceneBandRenderTest` creates four physical Anvil chunks with mixed
transparent/partial blocks and actual
saved whole/piece structure boxes. Its 103×521 images span 66 bands,
including the next group and a one-row final band. All 107,326 plain and
structure pixels equal the sealed pre-band serial output at worker widths
1, 2 and 4, as do PNG bytes for each width and the production default. The
actual band owner uses four simultaneous workers, admits each row once,
waits across the native group boundary, and joins both workers on owner
cancellation. Existing camera/ray and structure scene fixtures remain
green. This is exact Java output preservation of the native parallel
partition, not a native executable timing comparison or custom plugin
generator implementation.
