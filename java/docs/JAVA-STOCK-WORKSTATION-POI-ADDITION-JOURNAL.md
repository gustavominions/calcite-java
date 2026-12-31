# healthy ordinary stock workstation checkpoint

Native `Level.flush_pois` takes the dirty POI row as `ChunkMap.save`
begins (CAL-960). Its POI jobs route saves to the existing independent
storage owner; `Save.Poi` is a spatial Deflate NBT journal record.
The Java direct save previously wrote the terrain intent, then the
physical terrain and its POI edit, without the matching POI intent.
This is a bounded ordinary checkpoint addition to the existing
journaled, sync-chunk-writes=false owner (#1748/#1779).

A previously admitted ordinary FULL edit may use this path only for
one positive dry non-block-entity workstation insertion: cartography
table, fletching table, stonecutter, loom, smithing table or grindstone.
It requires both existing inline healthy rows, a current canonical
POI map with the target section already listed, no staged repair, and
an unchanged exact section/record set except for the native new
position, type and free ticket. All prior POIs must also match the
actual held stock terrain. Existing root/body/palette and world
eligibility checks are retained.

Both regular single-link region descriptors and directory identities
are held and their exact before-images preflighted before append.
The existing typed spatial journal prepares the terrain and POI
intents together before either body is written. The old Java direct
physical terrain-before-POI order is retained, with one explicit
force on each still-held descriptor. Only after both definitive
receipts and closes can the owner retire its source or accept the
live edit. No new save entry point, replay reader, recovery authority,
POI removal, creation of a new region/section, migrated/damaged
source, sidecar extension, provider, external record or policy change
is introduced. The old direct path remains for unproved sources.
Native terrain and POI workers are independent; this is not a claim
that native scheduling globally uses Java's two-record frame order.

## actual held source evidence

`tools/reference/stock_workstation_poi_journal_fixture.calx` uses
actual native `Pois.load/add/take_dirty_at`, `PoiChunk.write`,
`Journal.add/read_journal` and `RegionStorage.write/sync_late`.
It reconsumes the actual Java exported before/after terrain and POI
NBT, reads its own physical stores before and after every receipt,
and reopens both after closing the journal and stores. Native POI
before/after is byte-exact (4,145 raw bytes; 2,282 target bytes).
The physical terrain witness compares decoded native tags, not
native Deflate encoder bytes or native compound ordering (1,359,560
Java raw terrain bytes across the before/after pairs).

`StockWorkstationPoiJournalTest` performs each of the six real
ordinary held block edits, first through the original default policy,
then through the selected journaled false-sync policy. It checks each
pair's complete typed intent, raw physical payload equality, both
before-images, distinct same-held descriptors, late state and exact
journal/terrain force/POI force order, no early live or packet
publication, retained prior POIs and an unrelated terrain slot.
Both healthy cold FULL reopenings and every default-vs-selected raw
terrain/POI before/after pair match exactly.

Actual JDK 21 JFR metadata force counts (one CPU, six admitted edits):

| file family | default | selected |
|---|---:|---:|
| terrain MCA | 18 | 6 |
| POI MCA | 18 | 6 |
| total | 36 | 12 |

The 66.67% reduction measures file metadata forces in this local
healthy checkpoint only, not throughput, broader recovery or TPS.
The prior `StockPoiUpdatesTest` and `EntityPoiOracleFixtureTest` pass.

The frozen native TSV and the native run reconsuming the Java exports
are identical, SHA-256
`00b5b41d8b3ba3d4af54e89339632cc6dc39b951000183383c843e8b554e4e4e`.
Native compiler artifact SHA-256:
`644faefd21d0e62ad6f3457ae21c0319bfe0119723aaee58234d850f9b91bb57`.
