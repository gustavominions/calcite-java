# Incremental direct skylight source heights

`SkyLightSources` ports the pinned Calcite `world.light.SkySources`
(`fill_from`, `update`, and the lowest/highest source queries). It works
against an owner-confined `WorldChunk` using the original state dampening and
paired-face occlusion data. Call `fillFrom` after loading the chunk and
`update(x,y,z)` after each relevant block change. The update method returns
whether the lowest level-15 source changed; that is an input to propagation,
not a claim that already-stored light layers have been updated. Vanilla's
section storage, cross-chunk propagation queues and generated light lifetime
are not part of this class.

## Reproducing the independent oracle

At the project root's `java/` directory, use a full JDK 21 for the Java build
and a Java 25 executable for the original vanilla server classes:

```bash
JAVA_HOME=/path/to/jdk21 tools/reference/verify-vanilla-sky-sources.sh \
  /path/to/mojang-26.4.1-server.jar /path/to/java25/bin/java
```

The wrapper verifies the untouched outer Mojang server bundle against pinned
upstream `oracle/versions.json` (SHA-1
`20079a472e74225dc17f924ae69eb7710b372f58`), unpacks it and its
dependencies temporarily, then calls the actual Mojang
`ChunkSkyLightSources.fillFrom`, `update`, `getLowestSourceY` and
`getHighestLowestSourceY` on real `ProtoChunk` sections. It compares every
result and edit return flag with the Java port; it does not start a server
or use sockets. Minecraft binaries are not included here.

The base scenario is the `chunk`, `fill`, `set` and `sources` subset
of pinned Calcite `cases/light/edits.json` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Other operations of the full
light probe are deliberately not replayed. The comparator additionally
executes identical randomized block edits over three bounded heights.
The independent run matched **24,043 edits**, **315 full refreshes** and
**129,041 threshold queries**, whose concatenated big-endian binary
integer values hash to:

```text
c21ef2dbd4364b4063ce25939f6b99382d5b8f40a1e87fa66721bf2875f82af7
```

`SkyLightSourcesTest` checks this golden without using Mojang binaries.
