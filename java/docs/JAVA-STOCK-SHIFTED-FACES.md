# Native stock shifted collision faces

The detached Java stock geometry mirrors `Facts.pieces_face_non_empty`,
`pieces_face_full`, `pieces_face_sturdy` and `pieces_wall_cover` from
Calx `0a957126`. It uses the existing stock movement shape catalog,
position-seed offsets (binary32 division before binary64 scaling), the
native face projection, epsilon cuts and exact rectangle union. FULL,
CENTER and RIGID support are separate tests on the projected plane.

`StockVerticalFaces.center` and `wallMask` now reuse this primitive for
actual stock offset collisions. Static flags, the pinned ordinary wall
coverage table and the honey outline override retain their original
paths. This is detached geometry, not a live shape collector, a custom
shape provider or a new chunk-access path.

`java/tools/native_stock_collision_faces.calx`, built in the pinned native
source tree as `src/test/native_stock_collision_faces.calx`, emits the
independent reference transcript. `StockCollisionFacesTest` recomputes
it (optionally comparing the original bytes from the command line):

- 37,840 stock shapes, 4,096 seeded compound unions, four authored unions;
- 52 offset collision states across 32 positions, including negative and
  world-edge coordinates (1,664 shifted shapes);
- 43,604 geometry rows and 1,308,120 face queries, with 42,966 FULL,
  111,336 CENTER and 43,088 RIGID witnesses;
- 34,944 existing detached caller checks when the pinned feature facts are
  supplied through `CALCITE_TEST_FEATURE_FACTS`;
- 413,172 exact native bytes, SHA-256
  `aedc9ed39247782e9328a324ed3a969f462a9bde898ff057e1d589cb894388c4`.

Dynamic block entities, custom shapes and live collision delivery remain
outside this witness; it does not claim wider worldgen or gameplay parity.
