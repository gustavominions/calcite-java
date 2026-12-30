# stock end city ship marker parking

Native Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
worldgen.template_pieces.template_piece places the official end_city/ship
template (including its Sentry, Chest and Elytra data markers). The fresh
Elytra item frame raw entity uses a zero UUID, as native drawing.fresh_entity
specifies. At native chunk parking, generator.with_own_uuids assigns
place_uuid(chunk, entity ordinal) to fresh unseeded rows.

The old Java marker persisted the raw all-zero UUID at handoff. This can
give unrelated stock ships the same identity. The stock ship's specific
Elytra DATA marker now records its existing raw fresh frame in the region's
scoped parked-row set, so entityTags assigns the exact native chunk/ordinal
placeholder only at handoff. The raw zero UUID remains unchanged. The marker
requires the official ship, exact fresh frame fields, the expected anchor,
elytra stack, rotation, drop chance and flags. The general non-mob template
anchor allowlist and ordinary saved-row handling are unchanged; no arbitrary
item-frame anchor or live entity authority is enabled.

## reference

java/tools/native_stock_endcity_ship.calx binds the verified 26.4.1
end_city/ship (13 x 24 x 29), invokes the actual native template_piece at
two signed locations/seeds and all four rotations, and takes every
intersecting chunk. It compares the raw entity lists and the native
place_uuid result for the fresh stock frame at its actual row index. The
already-proven deterministic sentry UUID owner is unchanged, rather than
claiming other generator UUID profiles. The baseline first ship (seed 1,
turn 0, chunk 1,0) matches raw fields but stores [0,0,0,0] rather than
the native parked [-240669518,1734560254,-1719078397,836234122].

StockEndCityShipTest covers all 48 decorated columns of the eight ships
(1,179,648 central states), every scheduled tick and postprocessing row,
both RNG tails, 32 ordered block-entity rows (chests, brewing stands and
dragon heads), 24 sentries, and 8 raw/parked Elytra frames. Positive and
negative scope controls verify that an ordinary frame, wrong item, wrong
anchor, extra data, or nonzero UUID cannot enter this marker parking lane.
It writes all 48 complete stock lit terrain records and their 22 occupied
entity sidecars to real Anvil regions, closes/reopens them, compares full
bytes, all decoded block states and queues and the entity/BE rows.

Native raw reference SHA-256:
79e00954b0b8e1822975d5ed3c3ef6e6880170a0c31e10ef883e1801f5189ad3.
Canonical 4,757,816-byte transcript SHA-256:
dcaed96e4e41aa559253d54649424412e6647c70deba0b8b6f1a855d57cbb8f7.
NBT compound key order is canonicalized; list order and values are exact.
Without a reference argument the test asserts that digest using the
usual CALCITE_TEST_FEATURE_FACTS and CALCITE_TEST_JIGSAW_BUNDLE. The earlier
118-template/2,712-row stock non-mob parking golden passes unchanged.
