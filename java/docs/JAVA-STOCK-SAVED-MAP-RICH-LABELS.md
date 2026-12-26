# Saved stock banners: passive rich display labels

The existing saved-decoration owner now reads static styled literal
banner display names, including sibling components and ordinary
component lists, using the already source-proved passive
`StockTeamText` visual projection. Native `MapData.read` retains the
saved name tag, but `decoration_name` sends the parsed component's
`to_nbt` form, not the raw compound. This cut follows that distinction:
plain text compounds simplify to strings, RGB colors canonicalize, the
native style-field order is used, explicit byte boolean style flags
are retained, and sibling lists are encoded in native NBT form.

Names are confined to the pre-existing static literal/style grammar,
with bounded depth, nodes, individual and aggregate UTF-16 units, and
aggregate wire size. Existing literal names do not need an encoded
scratch buffer. Interactive, dynamic, guest-owned, malformed, or
oversized text remains refused instead of publishing a guessed label.
No coordinates, map identity or recipients are supplied by the label.
No new lock-copy admission, mutable raster, saved marker writes or
live banner/guest interaction is introduced.

`StockSavedMapRichLabelOwnerTest` reads actual physical map and player
files through the ordinary saved map carrier. It covers 12 saved
banner rows per map, duplicate positional replacement, map clipping
and unlimited tracking, explicit true/false style flags, plain
compound canonicalization, Unicode/RGB, mixed nested extras and
component lists, an unnamed banner, and authoritative Nether player
marker updates. Only actual held map owners receive packets. The
dynamic and over-budget label maps produce none. Original map files
remain byte-identical after the carrier closes.

The actual native `stock_saved_map_rich_label_fixture.calx` uses
`MapData.read`, `decoration_name`, `tick_carried_by`, `update_for` and
the native map packet writer. Compare its stdout with the Java test's
`--native-table` output: 15 lines, 69,286 bytes, SHA-256
`cae737d4d02ec4aa68c935534f6c1b84ffcd05bf9f7facf51da699b1c940a068`.
This is a read-only saved banner display subset, not a general
component parser, dynamic map tracker or full server parity.
