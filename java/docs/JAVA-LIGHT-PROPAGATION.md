# Dynamic block and sky light

`WorldLighting` provides the world-owned light service and both engines.
The owner supplies the chunks, the light source maps for loaded sky
columns, and the publication boundary. It can initialize chunk section
occupancy, enable or retain a column, apply real light-affecting edits,
process the queues, and collect chunk/standalone light packet data.
It deliberately does not install the default listener, add a scheduler,
load save files, or run a gameplay loop.

`PersistentSkyLight` ports direct source initialization, source column
invalidation, and indirect light increase/decrease from the pinned
`world.light` behavior. It processes checked nodes before every decrease,
then every increase, before saved-layer reconciliation. Indirect light at
the border of a vertically untracked section can reach the neighboring
column below the gap. Block damping, shape occlusion, source height
thresholds, exact direction masks and chronological queue counts are
part of the comparison.

The `light` v1 adapter is checked against the original 26.4.1 strict-math
hashes, published at upstream
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It exercises both sky and
non-sky dimensions, generated/edited worlds, chunk boundaries, batch
checks, light data queues, retained layers, removals, and the packet body.
The regular JDK 21 test replays the original hand-edits case through the
framed Java adapter. The complete 35-case set can be replayed from
`java/` without a server:

```bash
./build.sh build
python3 tools/score_oracle.py --upstream /path/to/pinned-upstream --probe light
```

This proves parity for the original recorded light cases. It is not yet
evidence that live player world edits, terrain generation, persistence and
lighting are integrated end to end or that they meet performance goals.
