# Native material density geometry

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, `worldgen/density.calx`, `worldgen/sampler*.calx`, `worldgen/material.calx`, `rig/surface.calx`.

The stock material density reader now delegates the remaining bounded pure geometric operators exercised here to the existing density implementations: distance-to-point, axis slice, domain warp, spline, find-top-surface, and nearest/cosine/cubic/B-spline upscales. The ordinary stock ore linear grid remains as before. Volume-dependent samplers are prepared privately for one material cursor/chunk; there is no cross-chunk result cache. The volume is the native initial terrain's narrowed body, with scalar samples outside it, including the additional eroded-badlands pillars. The existing numeric volume limit (65,536 values) remains enforced for these prepared graphs, along with the existing expression and verified stock named-resource bounds. Context-dependent markers/blending, unknown named functions, new providers and live execution or admission are not introduced.

Native fixture calls the actual `run_surface` owner on seven profiles: Euclidean distance and axis slice; dynamic warp/constant warp gap; cubic spline; mixed upscale modes; find-top-surface plus axis slice; the actual two eroded-badlands source chunks; and the existing default stock material control.

- Previous (the prior shared arithmetic material reader): six valid profiles refused, three default control chunks exact.
- Current: 15 chunks, 622,592 states, 198,365 iron/raw/filler states and all 1,877,828 native frame payload bytes exact. Two actual eroded-badlands chunks have 66 ore/filler cells above the original noise's maximum.
- All 15 columns pass the existing feature handoff, 3x3 lighting, Anvil write and cold read including every native block state. Unknown named graph, beardifier, and contextual blend remain refused.
- The earlier native shifted/gradient arithmetic witness also remains exact: 11 chunks, 360,448 states and 11 cold FULL. No performance claim.

Reproduce:

```sh
java/tools/reference/reproduce-native-stock-material-geometry.sh /path/to/native /path/to/calx /path/to/server-26.4.1.jar | gzip -n -9 > calx.frames.gz
```

Java suite: `calcite.world.NativeMaterialGeometryTest` with the pinned `CALCITE_TEST_SURFACE_ASSETS`.
