# Native MapItem variants and item-specific map holders

The pinned native world.maps.FILLED_MAP_IDS contains 17 specific
MapItem types, not just filled_map. The stock normal map codec and
saved-item decoder now admit the same exact stock item names for the
existing ordinary single-key "+" exploration map component. The
pinned official item IDs are 1262–1278; actual item identity is
verified by name, not by accepting arbitrary suffixes or arbitrary
MAP_ID-bearing items. Basic/creative ingress remains unchanged.

The actual ordinary inventory and equipment map owner uses these
stock variants against their existing saved map ID. MapData remains
shared by map ID, but the native Carrier.seen(item,map,dimension)
tests the exact item kind as well as its ID, so changing types while
retaining the same underlying map can remove an old holder.
Each actual inventory stack still ticks in native order and recipient
updates use the same existing carrier state, including duplicate IDs.

The ordinary saved exploration target receipt is now the exact
item ID + map ID + mark value. Existing saved-slot, physical loose
item, toss and crafting/cartography receipts must match that tuple;
changing a stack's type cannot borrow its former type's authorization.
The stock map codecs alone do not grant any marker authority. The
ordinary fixed-frame owner's current filled_map-only presentation
remains unchanged; its existing map holder match is now item-specific
too. No mutable raster, new frame marker or arbitrary recipient is
added, and the strict prior drawing refusal still applies.

StockMapVariantCarrierTest exercises all 17 actual pinned item IDs
with physical player inventory saves and ordinary named maps in real
world saved map data. It verifies exact normal wire output and
actual carrier map packets, rejects creative ingress on every type
and non-MapItem named components, and proves an unproven changed
type cannot borrow a saved target. A separate physical loose
woodland_mansion_map comes through the actual Anvil item pickup and
authorizes only the exact item/map/mark tuple; its carrier emits the
same already native-checked payload with the legitimate new map ID.
The physical item sidecar is drained and all original map data
files remain unchanged.

The native stock_map_variant_carrier_fixture.calx uses exact stock
registry network IDs, actual native is_filled_map, Streams and
MapData.tick_carried_by/update_for. In addition to the 17 types it
runs three actual holder identities sharing a map ID through 8
rounds of item-type changes, removal/rejoin, both variants in one
inventory and offhand selection. Native and Java 58 ordered
wire/emitted/silent rows are byte identical (1,020,551 bytes);
SHA-256 72d6bc593b9d3480cb38e837a159028d81a15d7c27e7875e3f737cc9922460a0.
This supersedes the earlier filled_map-only ordinary carrier scope,
not the separate unsupported variant frame/variant generation
or live map drawing paths.
