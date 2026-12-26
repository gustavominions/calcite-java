# Direct saved map display retains native marker list partials

Native `Maps.read` uses `MapData.read`'s result-or-partial:
an unreadable banner/frame row is logged and omitted, while the
remaining valid map raster and rows are kept. A wrong optional
list type is likewise an empty partial, not a failed whole map.

The existing direct saved-map carrier now projects that bounded
subset of definitely unreadable rows. It does not interpret a
non-compound as a marker. Missing, nonnumeric or short positions,
missing/invalid numeric frame fields, and non-list optional fields
omit only the unreadable entry/field, retaining native order of
surviving decorations and the unchanged saved raster. Java keeps
the source NBT, logs a bounded omission summary once on loaded
display construction (not the full native detailed parse-error
text or timing), and preserves the existing empty fast path.

Oversized rows or positions, unsupported extra fields, compound
wrapper shapes outside the ordinary admitted rows, dynamic labels
and drawing hazards remain refused. The existing strict durable
cartography copy and actual physical fixed-frame admission remain
separate; a direct partial display cannot later grant fixed-frame
admission through its cached state. No new map source, recipient,
permission or physical save mutation is introduced.

`StockSavedMapPartialRowsOwnerTest` covers actual physical player
and map files, eight unreadable rows interleaved with valid duplicate
banner/frame keys, an invalid optional list, all rows unreadable,
a nonholder and stable second tick silence. It also verifies the
strict frame admission before and after direct hydration, durable
LOCK refusal, unsupported reactive text and position bounds.
All original map files are byte-identical. The native
`stock_saved_map_partial_rows_fixture.calx` writes and reloads
actual file-form NBT, checks the real `Maps.read` partial diagnostic
and cached data, and emits the ordinary map packet.

Native stdout exactly matches the Java `--native-table` output:
4 observations, 98,483 bytes, SHA-256
`737729dd44a0fd756cdfe7d8eadc1389235a1df5e60d717faf9cfc6e5af1e890`.
Ten focused Java owner/recovery/decorations tests passed; the
previous positive packet witnesses retain their hashes. The two
old deliberate malformed-row refusal expectations now validate
the source-backed partial instead, while over-bound checks remain.
