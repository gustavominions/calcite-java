# stock structure spawn registry

Native `0a957126` loads an additional non-synchronized reloadable registry,
`calcite:structure_spawns`, in `registry/load.calx::read_structure_spawns`.
Each selected structure row retains the terrain-adaptation flag, cat-spawn
tag membership and ordered category overrides, including empty override maps
and categories whose spawn list is deliberately empty. Native's D1766 boot
writer serializes this as one registry within the RELOADABLE part.

The actual Java `StockSpawnSettings` reader previously kept only the six
stock structures with nonempty override maps. The same verified stock JAR
reader now captures all 52 typed rows and the original
`tags/worldgen/structure/cats_spawn_in.json` holder before freezing an
immutable owner. Its typed override projection still feeds exactly the same
six existing runtime maps, preserving piece/full bounds, 12-block adaptation
padding only on full bounds, weights, count providers and empty-list
suppression. The 46 empty maps do not enter runtime override lookup; cat
membership is passive and does not enable cat spawning or any other new
kind or admission. There is no selected foreign pack, mutable path, new
registry ID, guest/client or provider authority.

The independent native fixture in `docs/evidence` loads the actual pinned
server JAR through native `load_registries`, then emits the SHA-256 of every
registry entry's unnamed NBT and the exact private boot-writer registry
record. Java produces the same record from the actual immutable typed
source: 52 rows, 29 terrain-adapted, one cat holder, 23 override categories,
nine spawn entries; 4,876 bytes, CRC32 1255223686, SHA-256
`6f096b63f713adfd8fb4431ed8adbadd76dad53467f2e1c0951927db74a759d8`.
The witness contains only names, lengths and hashes, not copied JAR files.

The test compares detached, cold, warm, held-after-cache-corruption, repaired
and blocked-cache verified stock reads; every row matches the independent
native digest. The existing runtime structure-bound and physical
nonresident-MCA witnesses check that no admission or geometry semantics
changed. This closes one actual typed reloadable registry source, not the
whole native boot.bin or all RELOADABLE registries.
