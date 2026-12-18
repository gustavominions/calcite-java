# Java world and storage: 26.4.1 scope

The ports and original oracle inputs are pinned to upstream Calcite's
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`.

- `WorldChunk`: mutable block/biome sections, state/count tracking, six vanilla heightmaps,
  incremental height-map maintenance, priming, and section wire serialization. The owner region
  must serialize concurrent access.
- `RuntimePalette` and `BitStorage`: uniform/local/global palette modes, disk packing and network
  bytes for blocks, per-block biomes and quart noise-biomes. Padded long-array behavior is covered.
- `WorldgenRandom`: exact Legacy and Xoroshiro128++ streams and seed derivations.
- `TerrainNoise`: Perlin, smeared Perlin, simplex, blended FBM and normal octave stacks,
  including legacy Nether initialization. Point/grid arithmetic preserves the upstream rounding
  order. `FlatTerrain` provides vertical pre-decoration flat terrain; noise primitives alone do
  not generate Minecraft's dimensions.
- `BiomeZoom`: obfuscated seed and vanilla biome-corner selection, tested against 60,000
  direct official 26.4.1 `BiomeManager` calls. Upscales supplied quart biomes; it does not
  decide those quart biomes from the climate router.
- `LightVolume`: deterministic bounded block/skylight recomputation, with the top face exposed
  when requested, other outside faces unopened, and 26.4.1 face occlusion and attenuation tables.
  This does not port the live incremental vanilla section lifecycle, queues, or neighboring
  chunk load/unload behavior.
- `AnvilRegionFile`: sector headers/first-fit allocation, region coordinates, GZIP/DEFLATE/STORED
  and LZ4 streams, and oversized external sidecars. LZ4 output uses valid raw blocks rather than
  choosing a compression level. One writer owns a region file; no crash-atomic guarantee is
  made across multiple region/sidecar operations.
- `ChunkNbtDocument` and `ChunkSectionNbt`: named-root binary NBT plus section block/biome
  palettes, light snapshots and Anvil integration. Palette names come from caller-supplied world
  registries. Raw document fields are preserved; there is no vanilla DataFixerUpper, full
  SerializableChunkData salvage/normalization, or automatic structure/entity reconstruction.

Original strict-math 26.4.1 oracle verification for these modules: `rng` **182/182**,
`noise` **1001/1001**, `palette` **129/129**, `chunk` **13/13**.
This is a defined subset of the upstream suite, not vanilla world parity. The pinned
`chunk_nbt` hashes are all identical no-output cases (their input uses old uppercase
`Status` rather than `status`); they are not counted as Java coverage. The standalone chunk NBT
test instead verifies an independently constructed populated binary golden and reopens its region.

## Regenerating lookups

With the pinned upstream source available in a checkout and the exact original server-bundle
JAR listed for 26.4.1 in its `oracle/versions.json`:

```bash
python3 tools/extract-light-table.py UPSTREAM src/main/resources/calcite/world/light-26.4.1.bin
python3 tools/extract-chunk-properties.py UPSTREAM SERVER_BUNDLE src/main/resources/calcite/world/chunk-26.4.1.bin
```

Only compact numeric state properties are stored here; the Minecraft bundle is not distributed.

## Chunk data for authenticated Play sessions

- `ChunkPacket.fromWorld` writes Calcite's `level_chunk_with_light` packet body, including the
  three client heightmaps in pinned order, Calcite's D271 5–7 to 8 bit block-palette alignment,
  block entity public update data, and little-endian light masks. `ChunkPacket.LightUpdate`
  exposes the standalone update body. These do not write TCP framing.
- `SavedChunkFeed.vanilla` opens existing terrain regions read-only and returns an optional
  chunk packet for a supplied position. It requires a FULL, already-lit chunk with matching
  26.4.1 data version and dimension minimum section. Its vanilla registry resource handles
  default block names, mixed `{id,properties}` states, the NBT list wrapper for mixed palettes,
  and biome names. Custom registries must be supplied by the caller and match the connection.
- The runtime supplies the requested chunk coordinates, dimension and authenticated client
  registry context; it schedules I/O and queues the encoded packet on the Play session.
  This source neither loads entities nor sends their data directly: the runtime must supply a
  public block-entity update projection, never the stored tile entity compound. There is no
  automatic generation, relighting, data fixing, anti-xray, or view-distance scheduler in this
  packet/source layer.

`ChunkPacketTest` independently reconstructs and checks the byte fixture in upstream
`src/test/virtual_objects.calx::chunk_packet`. A separate direct test against the original
`ClientboundLevelChunkWithLightPacket.STREAM_CODEC` and
`ClientboundLightUpdatePacket.STREAM_CODEC` from the 26.4.1 Mojang server JAR matched 6,263
and 6,172 payload bytes respectively. The bundle SHA-1 was
`20079a472e74225dc17f924ae69eb7710b372f58`; it is not included in this repository.

`SavedChunkFeedTest` checks all **37,840** block-state NBT round trips, **42** published
`block_state/by_id` golden hashes, real read-only Anvil-to-Play conversion, unlit chunk
rejection and the block entity privacy boundary. The `by_id` fixture subset is not a claim
about the original command parser or every `block_state` probe. The registry resource is
generated by:

```bash
python3 tools/extract-world-registries.py UPSTREAM SERVER_BUNDLE src/main/resources/calcite/world/registries-26.4.1.bin
```

## Static terrain for player spawn

`SpawnTerrain` computes no-ceiling vanilla respawn columns, checks whether the
standing player fits, and performs the fallback height adjustment. It takes
already-full chunks from an owner-thread caller and uses their live motion,
surface and ocean-floor heightmaps. It checks fluid-aware block shapes and
optional collidable entities in the player's footprint. The replay runs the
same `PlayerPlacement.Walk` used by the configuration-to-Play state machine
and checks all 21 recorded spawn cases, including ordered search tickets.
It does not install itself into the default listener or claim ceiling-world
spawn, dynamic piston/shulker collision, or full live admission parity.

The collision selector table stores only the shape IDs and flags needed for
this calculation; the generator verifies existing movement-box coordinates
are byte-for-byte the same source geometry. Regenerate with:

```sh
python3 tools/extract-spawn-collision.py /path/to/pinned/calcite \
  src/main/resources/calcite/world/spawn-collision-26.4.1.b64
```

## Current-version level.dat metadata

`LevelData` decodes the 26.4.1 Data compound and writes the canonical named
NBT consumed by the original Calcite save path: bounded spawn fields,
difficulty, game mode, time and flags, ordered version/brand history, UUID
and pack/feature lists. The 128 published oracle outputs match both original
Calcite and vanilla, including byte-level field order and fallback defaults.

`LevelDatFile` reads and writes the gzip wrapper for a world whose exclusive
session lock is already held by the caller. It keeps the existing NBT byte
and depth budgets, keeps the prior file as `level.dat_old` on replacement,
and fails before writing if the current file is malformed, outdated, from
another version series, or a symbolic link. It does not implement world
migration or wire the metadata into the default listener. The oracle checks
the uncompressed named NBT; gzip bytes and backup rotation are tested
separately as file behavior, not claimed as complete world-storage parity.

### Detached legacy fire rule

`LegacyFireRule` ports only the 4658 fire-radius conversion. It removes the
two old fire strings, writes radius `0` for disabled spread or `-1` for
unlimited spread, and leaves the default radius implicit. Other rules and the
source compound stay untouched. Neither this transform nor its tests use
`LevelDatFile` to write a save. The test checks 11 synthetic rule cases and
four typed current metadata writes against the pinned Calx datafix and
level-data probes. This is not a full GameRuleRegistryFix or level upgrade.
