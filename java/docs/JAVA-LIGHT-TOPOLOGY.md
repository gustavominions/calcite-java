# Light section topology

`LightSectionTopology` ports the data bit and 26-neighbor count from
Calcite's `world.light.Storage` (`update_section_status`,
`update_column_status`, and the section lifetime subset of its publication
step). Vanilla creates a light layer eagerly for a section with blocks and
its surrounding sections, but it indexes the new layer in its visible map
only after the update is published. It defers removing a section with no
blocks or neighboring sources until that boundary, and reactivation before
publication cancels the removal. Initialization notifies the sections
in a 3×3×3 cube around each new layer; removal doesn't emit that callback.

Inputs use vanilla's signed packed section coordinates. Observable state
includes section data and neighbor bits, updating and visible membership,
pending removals, changed sections, notification membership, and whether
the topology has work. Notification membership is exact; this API does not
commit to hash-table callback ordering. It models membership only: there is
no storage of voxel nibbles, queued saved light, retention or replacement of
light payloads, sky column tops, or integration with the server.

## Verification

The test's original fixture is the `status` and `run` subset of the
`emptied`, `chaos-one-section` and `churn-no-sky` scenarios in the pinned
Calcite `cases/light/generated.json` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It is not the full
original light probe: implicit topology updates via block mutations and
non-topology actions are omitted. Additional tests cover overlapping
source neighborhoods, repeated/cancelled removal, all 26 adjacent sections,
signed packed coordinate seams and randomized column batches.

The original official 26.4.1 `LayerLightSectionStorage` confirms all
**1,180** calls, **704** publication cycles and **1,836** complete
checkpoints, including its actual `onLightUpdate` callback membership.
The canonical big-endian transcript hashes to:

```text
4eb43e36edfb954b2e13d09792ff9bac10045bb1450423a67a3d5a8471427641
```

The normal JDK 21 suite replays the golden without Mojang code. To repeat
the independent comparison from `java/` with the original outer Mojang
server bundle and a Java 25 executable:

```bash
JAVA_HOME=/path/to/jdk21 tools/reference/verify-vanilla-light-topology.sh \
  /path/to/vanilla-26.4.1-server.jar /path/to/java25/bin/java
```

The wrapper checks the pinned bundle SHA-1 and temporarily extracts
its original JAR and bundled libraries. It does not start a Minecraft server
and the project does not distribute Mojang binaries.
