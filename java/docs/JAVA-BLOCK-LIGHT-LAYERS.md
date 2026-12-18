# Saved block light layer lifecycle

`BlockLightLayerStore` represents the pinned Calcite block-light storage
around `world.light.Storage.queue`, `retain_data`, `create_layer`,
`mark_new_inconsistencies`, `set_level` and layer publication. It builds
on `LightSectionTopology` and the nibble section format:

- Queued layers are the packet view before publication, even when no light
  section is allocated there. Block-light values read the published layer.
- A newly tracked section takes its queued layer when available. An empty
  uniform layer and explicitly stored all-zero bytes stay distinct.
- Removal waits for publication. Retention is per chunk column; queued
  data wins over an existing layer on removal. Turning retention off
  does not purge data already queued.
- Voxel writes copy already published layers as needed and notify the
  sections around the touched block. The published view does not change
  until reconciliation.

The class does not propagate light, synchronize with region work, read
saved chunks, calculate skylight defaults, or modify the default public
listener. The owner supplies light inputs and decides when to publish.

## Verification

`BlockLightLayerStoreTest` replays the block-only `queue`, `layer`,
`retain`, `status` and `run` operations projected from the original
`emptied`, `chaos-one-section` and `churn-no-sky` scenarios in
`cases/light/generated.json` at pinned
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It omits skylight and
implicit changes/propagation from set/lighting operations. Additional
assertions cover save queue replacement, explicit-zero handling, cancellation,
copy-on-write, attenuation-independent corner notifications, and unloaded
retention.

Original Mojang 26.4.1 storage matched **1,617** mutations,
**601** publication cycles and **11,112** layer observations
(visible, updating, queued, and packet views with exact raw bytes/presence).
The run checks changed/removed sets and actual native callback membership.
The canonical transcript SHA-256 is:

```text
a4fd28877ceb945339ed956a2ded95b3a00a1699e6507e8a8060e9af0db400c4
```

The regular JDK 21 test requires no Mojang files. From `java/`, repeat the
native comparison using the untouched original outer Mojang 26.4.1 bundle
and Java 25:

```bash
JAVA_HOME=/path/to/jdk21 tools/reference/verify-vanilla-block-light-layers.sh \
  /path/to/vanilla-26.4.1-server.jar /path/to/java25/bin/java
```

The wrapper verifies the pinned bundle SHA-1, uses temporary extraction,
and does not start a server. This focused fixture does not add a complete
original oracle probe.
