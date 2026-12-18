# Built-in terrain density and preliminary surface

`TerrainDensity` ports two fields of the vanilla 26.4.1 built-in noise
routers: `final_density` and `chunk_surface_level`. It supports Overworld,
Amplified, Large Biomes, Nether, End, Caves and Floating Islands settings
and a caller-owned sampling context. The public point path uses scalar
sampling; the bounded bulk path returns X/Z/Y order with Y contiguous.
Matching point and bulk positions don't necessarily have identical bits:
the original bulk interpolator advances by steps on its innermost
linear axis, whereas scalar interpolation uses weighted sums. The
preliminary surface is a two-dimensional, pre-material field, not the
height of the finished terrain.

The compiled DAG derives from the SHA-verified Mojang 26.4.1 base pack.
It uses the fresh-world blend (no older chunks and no structure density
modifier). It does **not** place blocks, run aquifers, choose surface
materials, generate structures or features, or schedule chunks. It
does not implement arbitrary data-pack functions, the entire `density`
probe, or alter the default listener. It adds no completed sealed
oracle cases.

## Verify

The dedicated verifier compares raw IEEE-754 bytes produced independently
by the receipt-verified pinned native rig (source
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`), the pinned vanilla adapter
using the original Mojang server classes, and the Java implementation.
The 21 combinations of seven settings and three seeds cover 257 scalar
points and 16 dense, aligned, fallback or mixed-stride volumes per
field, including negative and near-world-border coordinates. The
standalone Java test uses a compact subset of this independent fixture.

From `java/`:

```sh
python3 tools/extract-climate-router.py --terrain VANILLA_SERVER_BUNDLE \
  src/main/resources/calcite/world/terrain-density-26.4.1.json.gz
./build.sh test
python3 tools/reference/verify-terrain-density.py \
  --upstream PINNED_UPSTREAM --native CALX_RIG --receipt CALX_RIG_RECEIPT \
  --vanilla VANILLA_RIG_WRAPPER --classes target/jdk-build/classes \
  --scratch SCRATCH_DIR --report TERRAIN_REPORT.json
```

Use an absolute command wrapper for the vanilla adapter, starting its
original `calcite.rig.vanilla.Main` as documented in
`oracle/vanilla-adapter/README.md` in the pinned upstream. The bundle
SHA-1 is `20079a472e74225dc17f924ae69eb7710b372f58`; the raw Minecraft
JAR or reference output is not included.

The verified run had 5,397 point samples and 65,898 bulk samples
per field, 142,590 total. The concatenated reference digest is
`71a1631d987a7512372a1d61520993e9f46adede1e8cb32d61dd3d0ed02ef22b`.

## Direct gradient slice

`DensityGradientSlice` also accepts direct stock `gradient` roots, with
the default Overworld anchor context. It supports clamp, repeat and mirrored
repeat on any block axis, and stock vertical anchors for the Y axis. Range,
axis flags, point reads, and X/Z/Y volume output use the density v1 shapes.
The built-in routers and this reader use the same sampler.

The detached test checks all 48 sealed gradient cases (117,189 binary32
samples), including descending intervals. A fresh run of the pinned native
adapter also matches the published strict-math Vanilla hashes for those
cases. Four additional pinned-native cases exercise vertical anchors,
distinct anchors resolving to the same Y, a full signed-int span, and
signed zero. No generated files or new assets are needed to run the Java
test. The adapter does not advertise the complete `density` probe:
router roots, custom settings, other subtypes and nested expressions are
not part of this slice.
