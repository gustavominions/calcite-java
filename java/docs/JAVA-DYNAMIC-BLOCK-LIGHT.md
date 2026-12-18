# Dynamic block light

`PersistentBlockLight` connects the original block-light checks and decrease/increase
queues to the dynamic section topology and saved layer backend. The light engine
runs both queues before reconciling removed or queued layers and publishing their
new values. A block edit reports the real section-empty transition and enqueues
a check only for the original emission, dampening, or shape-use distinction.
The owning runtime supplies the mutable chunk/state accessor and decides when to
process updates; this module does not open a server, change scheduler ownership,
create terrain, or implement propagation of skylight.

The dynamic bridge preserves `FixedBlockLight`'s original fixed-geometry backend
for its prior fixture. It uses the same queue code over an internal backend and
read-only owner API for saved data. Data-layer contents, visible views and
notification membership are managed by `BlockLightLayerStore`. An untracked
section receives no propagation, and a propagation call for an absent chunk still
enables its column as original vanilla does.

## Independent pinned reference

All **three** original sky-disabled `light` cases (_nether_, _chaos-nether_,
_churn-no-sky_) match their already published strict-math 26.4.1 SHA-256 output
hashes at upstream `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The test replays
all **9,879** original operations, including current states, dynamic empty and
filled sections, retaining and replacing layers, exact queued entry counts,
light values, and the corresponding chunk light payload. It uses only the
fixture data in the checkout and needs no server, network or Mojang binary.
Sky-enabled cases of the larger original light probe are still not covered by
this bridge.

To regenerate the test trace and the state-shape invalidation selector from
the pinned upstream checkout, from `java/`:

```bash
python3 tools/reference/extract-block-only-light-fixtures.py UPSTREAM src/test/resources/calcite/world/block-only-light-26.4.1.tsv
python3 tools/extract-light-check-flags.py UPSTREAM src/main/resources/calcite/world/light-check-flags-26.4.1.bin
```
