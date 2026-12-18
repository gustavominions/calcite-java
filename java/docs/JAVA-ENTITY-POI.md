# Detached entity and point-of-interest sidecars

The Java codec reads and writes the NBT used in a world's separate entity and
point-of-interest Anvil regions. It preserves opaque entity compounds, handles
entity chunk coordinates and malformed list diagnostics, loads the built-in POI
types, and reproduces POI registration and hash-table save order. It does not
spawn, tick, or persist **live** entities through the main server, populate POI
records by inspecting live terrain, or implement villagers' POI searches and claims.

`ChunkSidecarFiles` uses two distinct, correctly typed owner-opened Anvil
handles. Its current-version (5141) disk API keeps the existing decompression/NBT
limits, refuses to overwrite previous versions or structurally damaged/unmodeled
data, and rejects a new POI record that does not belong to its declared
chunk and section. It uses the existing Anvil commit implementation; it does not
introduce migration-in-place or atomic transactions across both regions.
The owner must serialize these operations against other storage work.

The detached Oracle accepts the published 26.3 entity fixture layout and newer
entity payloads before any live loading. Its 26.3 entity codec-order adaptation is
not a historical entity DataFixer; old equipment, rich text, item components and
malformed passenger conversions are not implemented. POI's detached decoder
implements the old height-key regrouping, beehive name change, validity
invalidation, and removal of obsolete POIs. Its partial results are for inspection
and do not authorize modifying pre-5141 region files.

All 147 original sealed frames at Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` match original native bytes and published
26.4.1 Vanilla hashes: 53 entity reads, 7 entity saves, and 87 POI cases.
`./build.sh test` independently checks selected stored hashes, three additional
legacy POI examples captured from the native adapter, and real isolated Anvil
save/reopen/replace in separate temporary files. The supplemental examples are
not part of the sealed count and are not asserted to have independent Vanilla
recordings. To rerun the complete sealed slice, run
`tools/parity_inventory.py --probe entities_poi --gate native-slice` with the pinned
checkout, original native adapter and its verified receipt. This is not whole-world,
production-server, or migration parity.
