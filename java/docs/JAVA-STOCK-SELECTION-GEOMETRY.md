# stock detached outline and interaction geometry

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, actual
`world.outline.Outlines.state_boxes`, `Facts.offset` and
`MovementStates.interaction_boxes`. The picture catalog previously only
contained clamped outlines, and the actual raw positional selection
shapes had no Java owner. `StockSelectionGeometry` now owns the exact
immutable block-local boxes, with 110 authored outline-moved states and
39 source block offset profiles. Exact fractional boxes are preserved;
no clamping, shifting of non-moved shapes, or dynamic geometry guessed.
The selection offset follows native signed overflowing position seed,
f32 nibble division, f64 clamp, and vertical profile. Native ordered
secondary interaction boxes are distinct from outline and collision:
stock composter, scaffolding, four cauldron kinds and five hopper facings.
The native hopper spout precedes its inner box where present.

The single versioned resource is generated from the pinned native
outline, block/fluid facts, flags and offset data. `SceneOutline` now
reads that same raw source and derives the existing picture-only clamp;
scene outline IDs, fluids, box order, coordinates, thin classification,
ray behavior and output remain exact. The old clamped payload is still
reproducible using `--legacy-render`; its digest is asserted against the
new source. Selection geometry is detached: no live block picking,
player, collision context, mutable/custom states, block entities or new
world reads/authority are introduced.

`stock_selection_geometry_fixture.calx` compiles the actual pinned native
`MovementStates` and requests both actual shapes for all 37,840 stock
states across five signed positions. The ordered native ASCII stream
contains 227,040 rows, 448,710 unclamped outline boxes, 67 ordered
secondary boxes across 59 positive states, 110 position-dependent
states and 33 stock states with raw overhangs. Native compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. SHA-256:
`6170ee1eb909548669f428e8cc7f1648ea551c2722f60aefad6df8a1ec216e09`.
`StockSelectionGeometryTest` independently matches that complete stream,
refuses invalid stock indexes, verifies immutable secondary boxes and
recreates the complete former render payload with its exact SHA-256.

Reproduce in the local pinned Calx checkout:

```sh
/path/to/calx build --stdin src/test/stock_selection_geometry_fixture.calx \
  -o /tmp/native-selection < /path/to/java/tools/reference/stock_selection_geometry_fixture.calx
/tmp/native-selection | sha256sum
```

Actual saved-scene physical regression: all 1,311 default block
identities, 100,000 orthographic/silhouette pixels, 3,000 independent
ray walks (678 outline hits, no differences), repeated exact PNG bytes
and unchanged cold Anvil world. Parallel scene bands also pass 107,326
exact pixels with 1/2/4 workers, plus cancellation. This is an ordinary
detached source geometry owner, not full live clipping or a speed claim.
