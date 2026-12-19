# Explicit incremental world save

The bounded `SavedLightingWorld` can freeze a detached
`SavedWorldWritePlan` after edits to the center chunk. The plan includes
changed section palettes and heightmaps in the center and any changed
block/sky light layers in its already loaded neighbors. It patches the
original NBT rather than regenerating sections and metadata unrelated to
the requested edit. Previously saved block entities, unknown section
and palette fields, and untouched chunks are kept. An ordinary edit
cannot create or replace a block entity. New block-bearing sections
include both block and biome palettes.

Preparing a save has no disk side effects. To apply it, the caller must
supply exclusive handles for all affected Anvil regions. The writer locks
those handles in region order, checks that every target is writable,
present and still matches the SHA-256 of its original uncompressed bytes,
and completes compression before any write. A previously applied plan
cannot overwrite the new file from its old baseline. Reopen and rebuild
the owner/plan before another write. Locks do not protect against other
applications or handles bypassing exclusive ownership.

An external-to-external replacement with a different compression format
is refused before any entry is written: the existing header refers to the
same sidecar name until the new header is published. Same-format external
writes and replacements that fit inline are still supported.

For the coupled editable close, the player snapshot is validated and
encoded before the first terrain write. The storage lane publishes those
same bytes after terrain; an unencodable player snapshot is refused before
any terrain publication.

An I/O failure after a successful preflight can leave a partial
multi-region commit. A same-format external replacement and player data
are not journaled with the region header. The plan does not claim crash
atomicity, autosave, entity or gameplay scheduling, or default listener
integration.

## Verification

The Java test builds a 3×3 synthetic save in four temporary regions,
applies an emitting block at a west/north chunk border and adds a stone
block in a new upper section. It compares the source and unchanged slots
byte-for-byte after applying the plan to a separate fixture copy. The test
also checks stale, missing and read-only target preflights, old-plan
replay, preservation of an unknown root/section/palette field and private
block-entity data, exact restored block and sky values, and rebuilt
heightmaps after reopening.

The saved center and west neighbor were re-read without diagnostics by
both receipt-verified original Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` and Mojang 26.4.1's
`SerializableChunkData`, using the original `chunk_nbt` probe. The
independent parsers kept all verified standard metadata, palette values,
heightmaps, light bytes and the private block-entity compound. They
normalize away unknown fields; those fields are verified against the Java
fixture's real persisted bytes instead. The two independent reference
serializations matched byte-for-byte:

| Chunk | Native and Mojang SHA-256 |
| --- | --- |
| Center | `8c0d6b6d3dfe3da8118c7c024b6e4154d41b30cbbd6cc6726ba86e19de2d4044` |
| West | `65260a1cd06370956e90db3074ebb638f43fb43f17d081a9d54537733c0f0cfa` |

Run the normal JDK 21 tests and then the optional reference comparison
from `java/`:

```bash
./build.sh test
python3 tools/reference/verify-saved-writeback.py \
  --classes target/jdk-build/classes --classes target/jdk-build/test-classes \
  --upstream PINNED_UPSTREAM --native-adapter CALX_RIG \
  --native-receipt CALX_RIG_RECEIPT --vanilla-adapter VANILLA_RIG_WRAPPER
```

This is a focused integration fixture, not the complete published
`chunk_nbt` probe. No reference binaries, raw outputs or real save files
are included.

### Offline stock rescue replay

`StockRescueReplay` is a package-private Linux test boundary, not a server
startup path or CLI. It requires an exclusive existing `session.lock` on a
private copy. The plan is rebuilt from the copy's current level and those
same journal bytes on each open. Only existing private Anvil regions and
inline effects are covered. Edited slots with external sidecars are refused
before publication.

The replay writes exact journal file payloads before region edits, checks
the result by reopening the affected records, and leaves the journal and
`.dat_old` untouched. Tests interrupt after an actual player-file replacement
and after an actual terrain write. In a separate test, a parent forcibly
terminates the writer JVM while it still holds the lock, after either file
replacement (player or level) or the first terrain write. A new JVM opens
the copy, reads the unchanged journals from disk, and completes the pending
edits. Another reopen with a different timestamp writes nothing. These
controlled cutoffs do not verify interruption within an individual write,
power-loss durability, whole-region binary identity, rollback, journal
retirement, or recovery at server startup.
