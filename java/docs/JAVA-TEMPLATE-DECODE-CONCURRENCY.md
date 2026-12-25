# Verified template cache: worker-safe publication

Ordinary structure-enabled `StockWorldGeneration.begin` creates
independent per-cohort terrain and structure owners but passes the
same verified `StockStructureTemplates` asset instance into them.
Its old on-demand `HashMap.computeIfAbsent` decoder cache was not
thread-safe when two generation workers accessed cold template IDs.

The targeted fix changes only the decoded cache to
`ConcurrentHashMap`. Decode logic and its failure behavior are
unchanged. The verified raw-resource map is private and read-only.
Decoded palette lists, their individual ordered block lists and the
entity-anchor list are frozen with List.copyOf. Block/entity
records contain immutable NBT tags (array tags clone their storage).
The placement-dependent palette sort runs on its own ArrayList.
Thus each worker can safely receive the same fully decoded template
instance without sharing mutable starts, region or placement state.

At 3c6893d, running the old exact classpath on the new distinct-key
cold decode test reproduced `ConcurrentModificationException` at
`HashMap.computeIfAbsent` from `StockStructureTemplates.template`.
With the fix:

- 78 concurrent verified decode requests across 13 official templates
  match the serial decoded values, including same-key cold decoding,
  one published immutable instance per key and placement-local sorting;
- the existing positive sealed structured oracle igloo and shipwreck
  fixture inputs (fixed biomes, full height) run actual template
  placement using a shared cold cache on separate worker owners. All
  four concurrent outputs match the new serial outputs byte-for-byte.
  The old and new independent serial receipts also match:
  - igloo, 209,763 bytes:
    `88a5cc7881f903af33ebd5be7cc9e73aac353b1e813cb5b1d636485a5c9cce5b`
  - shipwreck, 242,752 bytes:
    `bde1dccc3ec17b4deb21e5ffd10df48fe1636fc4c858930aa11004a1ca4ed9a8`
- Existing StructureBeardifierTest, StructureWorldSliceTest and
  JigsawStockTest also pass with the new cache.

The test runs on JDK 21.0.13.1 with official verified bundle, structures,
surface, carver and feature exports. It reproduces worker concurrency
even when pinned to one logical CPU. It verifies actual detached
structured oracle placements, not full ordinary server concurrency
or structure-enabled batching. No cache of mutable start/decoration
state or relaxation of the batch structure guard is introduced.

Run `StockTemplateConcurrentDecodeTest` with the compiled tests/main
classes and CALCITE_TEST_VANILLA_BUNDLE, CALCITE_TEST_STRUCTURE_ASSETS,
CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS and
CALCITE_TEST_FEATURE_FACTS set to the verified exports. The
`serial-oracle` argument writes just the deterministic serial fixture
receipts for old/new classpath comparison.
