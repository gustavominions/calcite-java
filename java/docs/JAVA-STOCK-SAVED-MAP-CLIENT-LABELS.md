# Saved stock banner names: passive translations and key bindings

The existing saved map carrier now also projects passive translated
and key binding components. Calx's `MapData.read` retains the original
saved name tag; `decoration_name` uses `Component.from_nbt`, and the
native map packet writes that component's `to_nbt`. A translation key
and fallback text, its numeric or recursively passive arguments, a key
binding, ordinary siblings and existing literal styles can therefore
be sent without any server-side translation or text resolution.

The projection uses the existing saved component codec after checking
the admitted shapes, then rebuilds native contents/sibling/style field
insertion order and native mixed-list representation. All six finite
NBT numeric argument kinds retain their tag type and value; a separate
legacy literal/style gate still accepts only its original byte flags.
The existing node/depth/UTF and aggregate wire limits remain. Reactive
constraints do not expand: score, selector, NBT/object contents,
click/hover events, insertion, unsupported style properties,
ambiguous fields and non-finite values remain outside this subset.
The durable cartography LOCK copy retains its earlier label gate.
No new recipient, map ID source, permissions, saved marker write or
mutable drawing path is installed.

`StockSavedMapClientLabelOwnerTest` writes actual player and map files
and opens them through the ordinary saved owner. It checks translated
and key binding names, Unicode/fallback, empty arguments, all six
numeric NBT widths (including signed zero), nested passive components
and mixed lists, styles, duplicate banner replacement, clipping,
Nether tracking updates, a non-holder and ten unsupported label maps.
The original map files stay byte-identical.

The native `stock_saved_map_client_label_fixture.calx` uses actual
`MapData.read`, `decoration_name`, `tick_carried_by`, `update_for` and
the native packet writer. Its stdout equals the Java test's
`--native-table` output byte for byte: 15 observations, 73,968 bytes,
SHA-256 `060b8fcd6137baaab013761a58d721a2c999e6677d6d4a888be6746482f6d789`.
Eleven focused Java owner regressions passed. This is map visual
projection, not general component/command support or full map parity.
