# Cartography: native stock map variants

The real held cartography station accepts each of the 17 exact stock
MapItem registry names (the same names as native `FILLED_MAP_IDS`) as
a map input. An ordinary empty map produces two copies of that exact
item and persistent patch, and the ordinary committed-transfer rules
consume one of each input. Repeated complete transfers preserve the
same map ID and existing target provenance; neither the map file nor
its ID index is rewritten. No item merely carrying an arbitrary map ID
is newly admitted by this route.

This extends the ordinary clone path only. The classic `filled_map`
retains its separately proved SCALE/LOCK paths. A variant glass-pane
result has different native transient semantics: `map_post_processed`
returns a non-`filled_map` unchanged. Variant paper or glass results
are therefore still refused, rather than encoding a transient outside
the existing approved result codec. No creative admission, arbitrary
target, fresh ID, frame or mutable raster support is added.

`StockCartographyCloneOwnerTest` exercises the original filled map plus
all 16 variants. For every variant the real stock player save brings
the map and existing named exploration target into an actual FULL
Anvil cartography table; shift-click transfers the variant into its
first slot, and a complete quick move yields four copies over two
takes, whereas a truly full destination is refused. The follow-up
partial clone fixture proves the one-copy merge behavior for classic
and woodland mansion maps.
The same opening produces only one native sound in that game tick.
A separate real cursor take and close returns the cursor and remaining
input; the saved map and ID index remain byte-identical. The ordinary
carrier's full locked map packet is emitted for the exact held item.

`stock_cartography_variant_clone_fixture.calx` uses the native
`Menu.click`, registry stack and screen writers, native Charted sound
seed and `MapData.tick_carried_by` for each exact variant. With the
matching Calx source and the pinned server and registry in Java, compare
the fixture stdout against the Java test's `--native-variants` output.
All 96 lines (533,037 bytes) are byte-identical, SHA-256
`ed42cf5f4e5bf1bb10f60ea56ffb9791bbea309d6e0dcee10247938dfbf5fd11`.
The original classic-only `--native-table` fixture is unchanged.
