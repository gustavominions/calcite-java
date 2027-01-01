# Ordinary structure-free stock lit FULL and packet bytes

The previous 62,144-byte structure-free lit FULL and 52,770-byte
packet record was a historical Java parity/control pair, not an
actual native lit receipt. The old native unlit FULL was actual.
The new native witness extends that exact canonical cold cut
(seed 0, normal Overworld, center (3,1), structures false, native
save time 42) through the real retained 3x3 LightService and
`encode_chunk_packet`. No native server socket, saved neighbor,
provider or external request.

Native metadata writer order is proved by
`storage/chunk.calx::write_metadata_before_sections` and
`write_metadata_after_sections`: four Heightmaps in order
OCEAN_FLOOR, MOTION_BLOCKING_NO_LEAVES, MOTION_BLOCKING,
WORLD_SURFACE; isLightOn immediately after sections. The two
structures compounds remain References then starts.

The actual center has two real dungeon block entities: a chest
at packed xz 226/y -12 and a spawner at packed xz 228/y -12.
The historical Java save set's order and every tag value are
already correct, but keepPacked was appended in each compound.
Native `worldgen/region.calx::saved_block_entities` copies its
real default JavaHashMap then inserts keepPacked. Native
`map_order`, `block_entity_updates.calx::ordered_block_entity_map`
and `block_entity_infos` provide a distinct wire map order:
insert the retained actual real positions into a fresh
OpenHashMap, iterate that map, not the save-position HashSet.
The native packet sends the spawner before the chest. Native
`own_of` constructs the filtered spawner update tag in a fresh
JavaHashMap, which also orders SpawnRange before Delay here.

Only the actual existing canonical fresh structure-free stock
ordinary/reference factory issues this private receipt, bound to
the exact terrain, structure and saved entity list. The supported
receipt is an empty BE list or the actual tracked real original
ordinary dungeon chest/spawner HashMap shape, without pending,
foreign, template or unknown rows. Original save-list order,
existing fields and tag values stay unchanged. An independent
native-ordered actual save/packet view uses the existing native
real-position owner and map iteration, with no nested tag content
rewrite. The previous provenance-bound structured writer remains
unchanged. Other BE profiles keep their historical route, not a
claim of general block-entity raw order parity. Ordinary lit
stock finish alone uses the receipt. The list/saved-neighbor
entry point used by recording/replay explicitly retains its
previous representation; caller reconstructions, managed
partial/unlit, retained, provider/keepNoiseBiomes and foreign
routes keep the old serializers and public packet update codec.
No new admission, entity, mutable chunk demand or storage authority.

## Actual native and physical proof

Production parent 233e450. Native source
0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0, official Calx
ff3db0faa92327a95489169732761d34c24ce9a7 and pinned official
26.4.1 assets. One reused witness binary SHA-256
`49af89056d6441b5fd57cfcef212e370e5b02b646a6f665d1d9a7dd54d815b65`.

Actual native unlit FULL 47,684 bytes, SHA-256
`63e86c81d69ec45a9f56f20196203e5ccf939e4d932ae839ae2deff556322fa6`,
byte-identical to the existing native-managed-generated-full
fixture. Actual native lighted FULL 62,144 bytes SHA-256
`fd7ae083a488a4b317bcb82c1370453d0ecfc84f729875fd48fbcba168d3fd94`.
Actual native lit packet 52,770 bytes SHA-256
`a629a934ece0c706e27f94955efaee759586506f44d1e7b36a65c440955c812f`.
The raw packet contains the two actual BE projections.
Before corrections all NBT tag values, section bytes and BE
kind/data values were identical, but four NBT compound orders
and packet BE list/update tag orders differed.

Both independent actual Java generic (319 stages) and scheduled
(344 stages) runs now match the original native unlit FULL,
native raw lit FULL and native packet exactly, with two physical
cold Anvil reopens and cross-process raw FULL/packet equality.
No hash is newly generated as the reference. The earlier
historical Java lit
`8f7c813486204ce407d7065ac4b5a6caf7dba818a5cd86c25df894932ef222e0`
and packet
`48233205dd9ce4bb17dfd3c50cc25b9995e17618b121ed051c7dbaaf709c9013`
are still exactly reproducible from an externally reconstructed
column and actual replay/saved-neighbor generic route. Separate
keepNoiseBiomes/managed-unlit writers remain identical with and
without provenance. Both prior structured native raw FULL and
packets (positive mineshaft 94,442B/57,886B and positive
stronghold 59,197B/46,438B) continue to pass with no changes to
their earlier historical reconstruction controls or cold rows.

## Reproduce

Place `java/tools/native_stock_unstructured_lit.calx` in the pinned
native source at `src/native_stock_unstructured_lit.calx`. Build
with the same verified compiler/toolchain, then execute with
official jar, output unlit FULL, lit FULL, packet. It captures
actual Worker/Scheduler, empty STARTS receipts, retained light
and actual native save time 42. Bundled compressed lit NBT and
packet are original native outputs. Existing unlit receipt is
reused. With CALCITE_TEST_PLAY_ASSETS set, assertions enabled,
run StockEmptyStructuresOrderTest A and B with independent
output directories; compare both files. Run
NativeStockStructuredCohortTest and NativeStockRingOverlapTest
for existing structured regressions. Evidence:
`evidence/native-unstructured-lit-full-proof.txt`.
No timing/default performance claim, broader dungeon/gameplay
behavior, generalized foreign/cold map ordering or whole-world
parity claim.
