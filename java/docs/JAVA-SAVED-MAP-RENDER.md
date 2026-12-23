# Saved-map rendering

The read-only map rendering path of native #1705 (CAL-2496) is available from the Java launcher:

```
java -jar calcite-java.jar --render world --view blocks --area -512,-512,511,511 --scale 2 --out map.png
```

Views: `blocks`, `biomes` and `heights`. The dimension defaults to `minecraft:overworld`; the modern dimension directory and the legacy stock directory fallback are supported. No server is started, world lock acquired or region rewritten. Each sampled pixel uses the native integer block/biome/height colors, north slope, water depth and bedrock-roof rule. Downsampling selects the first block, not an average. Missing chunks are transparent. The renderer only decodes tiles it needs and retains north-edge heights rather than a decoded world.

The 26.4.1 block color table is taken from `world/block_facts.calx:state_map_colors` at c469ddf9 and stored as zlib/base64 in `SavedMapColors`. All maps use the fixed native 62 block colors and 68 biome colors; unknown names use the same unsigned FNV-1a mapping.

Historical saves use the native map-only field selection and the shared Java chunk datafix pipeline. The datafix operates on a detached view, with no generator or writes to the save. Fixtures exercise 1.12 numbered sections, block-entity-derived bed colors, partial population, pre-DataVersion saves, 1.18 renamed states and quart biome palettes, and below-zero retrogen. Oversized historical sections are rejected before migration. Journal discovery follows the native ancestor and rescue-paths naming rules; it reads only record framing and key prefixes, not payloads, and only warns.

Concurrent writes can be missed. The renderer's separate positional reader follows the native cut-stream rule: a complete bounded NBT root can be drawn before a truncated zlib/gzip stream or a gzip trailer checksum error. Wrong zlib checksums, malformed LZ4, incomplete NBT, and truncated declared lengths are not drawn. External streams are bounded to 32 MiB, as is inflated data; named-root reads also enforce the 256 MiB NBT allocation quota plus Java wire/depth/tag bounds. No reader used by live chunk storage or replay has relaxed checks. Tests compare exact pixels and PNG round-tripping on physical region files, not native PNG compressor bytes. This does not certify every malformed region layout, historical chunk type or native error message.
