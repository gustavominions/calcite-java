# retained packed stock containers in the terminal positive owner

Native `prepare` and `lit_as_saved` retain the saved LIGHT
body's packed rest as read. An already decorated unlit save
instead passes through `RegionChunk.saved` and the native
`saved_block_entities` pending-marker map, reserved putAll map
and save-position set. Previously Java refused any block-entity
row in the positive retained LIGHT/INITIALIZE_LIGHT owner,
even when its complete physical structure metadata was exact
and every row was already packed ordinary stock data.

The demanded FULL owner now accepts an all-or-none bounded set
of canonical, already `keepPacked=1` rows for the five existing
ordinary stock container codecs (chest, trapped chest, barrel,
dispenser and dropper), including DUMMY markers on their real
saved block states. Every row remains at its distinct actual
physical in-column position, matches the stock type and codec,
and typed own fields must already round-trip exactly. Named
loot is limited to known stock structure/decoration tables
from the existing placement owners; foreign/unknown loot,
inline components, unsupported fields/types, duplicates,
unpacked rows, any post-processing marks and entity bodies
remain outside this receipt.

LIGHT retains the exact source row list. INITIALIZE_LIGHT
rebuilds the native pending/putAll/save-position order using
the existing native position maps. Its private light projection
ignores the already validated BEs, because the saved source
itself owns them through the existing complete 17x17 physical
proof and compare-before-write; the resulting FULL restores
all rows with the source payloads and keepPacked flags intact.
The outer FULL's packet goes through the already-existing
stock packed-row read-only projection; the owner does not add
an active block entity, execute a loot table or introduce a
new live codec.

Marked and marker-free LIGHT and INITIALIZE_LIGHT are the
only new source stages, under the existing positive stock
structure owner and original empty-spawn proof. Level-34
border admission, FEATURES, active preterrain/TERRAIN, zero
structure owner, neighbors' writable/packed BEs, custom
packs/providers, live activation and spawning remain unchanged.
A stale/cancelled receipt cannot publish.

## native packed boundary and physical saves

`native_retained_packed_stock_rows.calx` executes the actual
Calx `0a957126` stock registries and block states from the
verified 26.4.1 jar. For each of 1, 7 and 33 rows (reverse
insertion order, signed chunk positions,
ordinary DUMMYs and typed items/known loot), it constructs
the matching stock blocks and real saved chunk. It runs
`ChunkData.write_bytes` → `prepare` → `lit_as_saved`,
and separately `RegionChunk.saved` → `saved_block_entities`.
All three input/output lists are compared directly with Java,
including the native reordered unlit rows at 7 and 33 entries,
typed payloads, positions and exact keepPacked byte.

There are 41 source rows, 123 input/output row states, and
15,621 canonical transcript bytes. Raw native SHA-256:
`c01b0851854bb9b13fa606c1dd57cdcbdf05cbf7f56cd1fd563132653e15976d`.
Canonical SHA-256:
`4c6f060953c8e656ec06a5a521b383ebd1954f7a460c443d0216779f3fb03b00`.

The real Java physical saved-world owner independently supplies
ordinary authenticated retained old stock pyramid, jungle and
treasure start geometry, matching container blocks and these
native packed rows. A different current seed does not replace
the old reference maps. All four marked/marker-free stage
combinations per source produce and cold-reopen the exact
FULL body and packet:

| old retained source | packed rows | FULL bytes |
| --- | ---: | ---: |
| desert pyramid -19,-11 | 1 | 25,073 |
| jungle pyramid 15,8 | 7 | 28,079 |
| buried treasure 11,-5 | 33 | 27,256 |

The 12 actual physical FULL and cold packet pairs preserve all
288 neighboring slots per source (864 distinct slots across
three worlds). Refusals include unpacked/noncanonical flags,
unknown type, foreign position, unknown loot, unsupported
fields, duplicate position, active FEATURES, level-34 border,
cancelled lease and a changed physical source before finish.
This is the native packed **handoff** boundary and actual Java
physical terminal owner, not independent native file-layout or
later live activation/ticker/save-order parity.

Run `RetainedPackedStockRowsTest` with the existing verified
bundle, surface/carver/features/structure asset variables.
Optional raw native bytes are compared directly; the golden
canonical digest is pinned. The native witness uses the
checkout's `oracle/jars/server-26.4.1.jar`.
