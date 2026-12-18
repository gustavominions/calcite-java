# Import the real pinned vanilla configuration registries

This is an explicit local-data path for Minecraft 26.4.1 / protocol 779. It
ships no Mojang assets and opens no network session. The default listener is
unchanged.

Upstream `ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80` loads the
vanilla data pack with its own loaders, including network NBT and tag ordering.
The offline exporter in `tools/reference/export_registry_wire.calx` uses those
same routines and writes ordered packet pairs plus KnownPacks and tags. It
takes the locally supplied Mojang server bundle at `server-26.4.1.jar`; the
Calx function verifies the outer pinned SHA-1 and the nested bundle SHA-256.

## Local export, import and comparison

Copy the exporter into `src/` of a disposable **pinned** Calx checkout. Build
it there with the pinned compiler (tested with build `34c6db6`):

    calx build --release src/export_registry_wire.calx -o /local/export-registry-wire

Run that executable in a separate local directory containing the verified
official `server-26.4.1.jar` bundle. Its only output file is
`registry-wire-779.bin`. Keep the generated binary local; do not commit it.

- Official server bundle SHA-256:
  `ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`.
- Repeatable exported binary: 288,748 bytes; SHA-256
  `23269e4e495411686293e79d9365b9b39c0846f425fd1a3cd8384aaf42232dd1`.

Java loads the bounded file with `PinnedVanillaRegistrySnapshot.load(path)`
and then builds a configuration with
`LoginConfigurationSession.Configuration.fromPinnedVanilla(snapshot, "calcite")`.
The loader rejects the wrong digest, version, known-pack offer, registry order,
duplicate names, incomplete NBT, and out-of-range synchronized tag references.
The packet bodies stay byte-identical to the export, without a Java NBT
read/reencode step. Use `networkId("minecraft:dimension_type", "minecraft:overworld")`
to resolve the network ID (0 in this snapshot); do not infer it from dimension names.

Run the ordinary Java tests from `java/` with the snapshot path to also exercise
both real data branches in encrypted/compressed loopback:

    CALCITE_TEST_REGISTRY_SNAPSHOT=/local/registry-wire-779.bin ./build.sh test

With JDK 25, the reproducible official check is:

    python3 tools/check-vanilla-play-prefix.py --upstream /local/pinned/calcite \
       --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25 \
       --registries /local/registry-wire-779.bin

The official packet checker accepted all 70 packet bodies, comparing tag maps
as values when order is not specified. The official **network registry loader**
then installed both compact and full branches, resolving entries from the
local vanilla pack only for the compact branch, and confirmed all 601 ordered
network IDs in 34 registries. Java loopback kept the original bytes in both
branches. These results do not establish live login, commands, world objects,
or the full client gameplay loop.
