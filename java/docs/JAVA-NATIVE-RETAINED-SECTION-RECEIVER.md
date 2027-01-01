# Retained stock source: actual level section receiver

The ordinary unkeyed, structure-free stock Overworld now has the reusable ticket level receiver for the typed detached retained worker's ordered section effects. The entry is `TicketedStockChunks.acceptRetainedSectionSets`, **not** a general block update, world-edit primitive or permission to generate. A receipt must belong to this exact generator instance, must not have been delivered previously, and its complete physical before-image must match the read-only exclusive `SavedWorldStart` storage check. Replay, keyed or modified worlds, managed/declared storage, rescue journals, PREGEN, in-flight ordinary saves and unsupported light/body/POI sources stay outside this cut.

A held actual stock body is changed through `WorldChunk.setBlock`, the native level's `Chunk.set_block` analogue. The source-only dry opaque material family is proved before applying any edit and repeats are kept in order; light layers, source columns, block entities, POI and gameplay publication are not changed. The actual mutable body, section/height palette, terrain readers and packet projection see the section changes. Native `Level.set_section_block` also invalidates its auxiliary caches even on a no-op; this cut does not claim its native cache counters or Xray machinery. There is no neighbour notification, light check, dirty save request or new ticket. The original physical document remains the expected CAS before-image if an ordinary existing owner later makes the chunk saveable. If nothing else changes, even normal close leaves the physical slot untouched.

If the body has not arrived, a bounded position-keyed waiting receipt preserves its ordered edits without acquiring a ticket or loading the chunk. Receipt acceptance and actual body arrival both compare the physical input; just before promotion the installed body's exact current source is also proved. A stale arrival refuses the old effects, not the successor's blocks. Only the existing body and its initially captured light sources participate. Source/order authority is single-use; no detached data can stand in for an unrelated level's holder.

The default scheduler is not yet routed here. The earlier retained worker currently delivers all nonempty decoration effects with its FINISH result rather than each actual asynchronous `Done.Decorated` owner barrier. Binding its interim completion/order and the corresponding generator read snapshot against a concurrently live holder are still required before admitting that source to ordinary ticketed generation or replay. This patch does not claim full live generation/playability or broaden other source gates.

## Actual native and physical comparison

Native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler `ff3db0faa92327a95489169732761d34c24ce9a7`, official 26.4.1. The original retained seed-0 (3,1) fixture's 900 attempted writes were all no-ops. The test creates a positive physical control (32 distinct granite cells replaced with stone in three sections, no other logical state/metadata changed). SHA-256 of this actual input NBT: `abf7bb065ee697ae8ffcb1f76a56af8e6514b81af2f5583b81048322dfe2fb60`.

The native generator witness was rerun on that exact source. Its 6 actual `Made.Decorated.sets` batches still contain 900 tuples, 881 distinct positions, exactly the original transcript SHA-256 `f8d7631aed25c969c206a348aec51d241527d87f8a2a6691369120a6ad47a1a8`. The requested (6,1) unlit, lit and packet results remain byte-identical to the earlier reference. The independent `native_stock_retained_receiver.calx` invokes the **actual** native `Level.generated_sets` and `Level.read_chunk` on the same input both before and after the arrival barrier, preserving the receiver's native held/pending order; unsaved count remains zero, and both later save-body projections agree. Native witness executable SHA-256 `83330d718d44537823d1beac199ae59434eea4aa2c1c67f5809ecaef922c7abb`.

The Java test uses the actual exclusive `SavedWorldStart` storage, `TicketedStockChunks`, and physical MCA, not an in-memory fake:

| exact evidence | result |
| --- | ---: |
| native ordered source writes applied in each receiver branch | 900 |
| distinct positions, real changes in each branch | 881, 32 |
| actual native later saved FULL vs Java ordinary inhabited CAS/cold reread | 62,144 bytes, SHA `bb4ec6fa71e269b7660cc5011fc057dcc31c8d27c51b76034cd2357fc9789d54` |
| native complete positive live packet, Java held and pending | 52,767 bytes, SHA `491dbf5616785e3693d600f2ffa62d589a6ad749838316a23093d179f5f49a6e` |
| original native saved reread/no-op complete packet vs Java cold packet | 52,767 bytes, SHA `502faeae3d76b01bc48e22013b8ea16b8af30859d239257cc21414191792a2bc` |

The native witness's complete packet projection now matches, including its independently ordered dungeon block entities. Actual native later raw FULL including the physical BE data remains exactly unchanged. Both Java receiver paths leave the old MCA bytes and modification time unchanged until an independent ordinary inhabited save; clean close with no further saveable mutation leaves it untouched. The test asserts the cold decoded 881 states, original block entity projection, ordinary clock and inhabited increment, duplicate refusal, and independent source light/heightmap/queue/BE/structure invariance.

Run `calcite.runtime.StockRetainedSectionReceiverTest` with assertions and the verified `CALCITE_TEST_PLAY_ASSETS`; the source control is constructed from the checked-in native fixture and trace, not from a hand-authored expected state table. The native receiver witness takes official JAR, positive input NBT, uncompressed original E-row TSV, result FULL path and packet path. The existing generator witness can independently derive and compare the raw E rows again as documented in [the retained worker report](JAVA-NATIVE-RETAINED-WORKER.md). No full-protocol or real-client acceptance is implied.

## Cold real-dungeon packet owner

The current ordinary saved lit FULL reader reconstructs the native
`block_entity_map` position order for complete canonical existing
real dungeon chest/spawner rows. Unlike a fresh generated chunk, the saved
source has no generator `map_order`: it fills a default JavaHashMap of
positions in the physical save list's order, then walks that table into a
fresh OpenHashMap. The existing `GeneratedBlockEntityOrder` types own both
orders, including resize and collision behavior. Spawner `own_of` reads
the physical tag into a default JavaHashMap and builds a *new* filtered
JavaHashMap, retaining the existing data exactly but restoring native
network field order. Never reorder the saved NBT or use a fixture's
coordinates, row count or expected permutation.

This is solely the ordinary stock client projection: all rows must be
canonical current real dungeon source data, have distinct in-range
positions and the matching actual stock block type; every row's prior
client projection must have the same position, kind and exact tag values.
Unknown, duplicate, packed/pending, mixed, omitted or caller-filtered rows
keep their original route unchanged. No new block entity data or storage
authority, no unowned structure/generator provenance, and no scheduler
change. Fresh generator projection and other block entity families retain
their preceding behavior.

`SavedDungeonBlockEntityPacketTest` exercises the original retained
physical MCA (complete 52,767-byte native packet) and two additional
physical saved FULL fixtures, each with 60 canonical stock dungeon rows
and a different actual source insertion order. A collation of twelve
y/z pairs with the same native position hash across five x columns
exercises pending hash-bin growth/tree ordering and OpenHashMap rehash.
The pinned native `stock_saved_dungeon_be_packet.calx` uses the actual
`block_entity_map`, `block_entity_infos` and `BlockEntityInfo.write` on
each exact input and compares both 5,371-byte projected outputs, 120
rows / 10,742 bytes total. SHA-256 `f3cbdc3f9c8509d518487b635315197203aae27c6e5422eb7a0fa4e4b222a0dd`
and `f891a372dbfbd1510e2ab0a1c656bef651a3f6024f824290639a6ad80099807f`.
Four physical negative projection controls (foreign row, duplicate row,
omitted row and caller-supplied filtered value) retain the old projection;
read-only MCA bytes are unchanged in every fixture. The actual retained
section owner test now checks both complete native packet SHA values, as
well as the existing independent section/light and physical CAS proof.
