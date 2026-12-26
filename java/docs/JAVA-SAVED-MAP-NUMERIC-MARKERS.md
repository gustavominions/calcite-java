# Saved map marker numeric codec compatibility

The read-only stock banner/frame display path now accepts the numeric
position shapes decoded by native `BlockPos.CODEC`/ `Tag.fixed_ints`:
signed byte arrays, int arrays, low-32-bit long arrays and number
lists (signed scalar integers, truncated/saturated floating numbers).
For a bounded position of three through 64 numeric elements it uses
the first three, validating **all** elements in a number list, as the
native partial codec does. The native diagnostics on overlength
positions are not newly exposed by this bounded packet projection.
Short, nonnumeric or oversized positions remain refused.

Frame rotations and entity keys use the same native
`Number.intValue` rules. Those saved IDs are decoration keys, not live
entity lookups. An unknown or nonstring saved banner dye uses the
native lenient white default. Existing static label, row, recipient,
guest-mark and raster gates remain in force. This only changes the
read-only marker packet projection: the original raw map rows are
not normalized or rewritten. This original marker display cut did not change cartography LOCK.
The later [JAVA-CARTOGRAPHY-NUMERIC-BANNER-NORMALIZATION.md](JAVA-CARTOGRAPHY-NUMERIC-BANNER-NORMALIZATION.md)
cut proves native canonical packing of bounded numeric banner
positions and default-white dyes at the actual cartography take.

`StockSavedMapNumericDecorationOwnerTest` reads actual saved maps and
player inventories through the ordinary live carrier. It covers ten
banner and six frame rows per map, signed byte and short values,
64-to-32-bit wrapping, negative fractional and saturated positions,
typed arrays, bounded overlength partial positions, default white
dyes, duplicate marker keys, stored rotations and map clipping,
including an unlimited tracking Nether map and authoritative marker
updates. Only the existing map holder receives each packet. Short /
nonnumeric / oversized positions or malformed frame numbers are
refused, and the noncanonical saved source remains ineligible for
LOCK. The original physical map files and their raw position tags
remain unchanged.

`stock_saved_map_numeric_marker_fixture.calx` uses actual native
`MapData.read` (including its partial-position diagnostics),
`tick_carried_by`, `update_for` and map packet writers. Compare
its stdout with the Java fixture's `--native-table` output:
15 rows, 67,252 bytes, SHA-256
`846907134cddd584cb90edcaa359c1c45c40a59b48f6e3053371aa0452a0a3f3`.
This proves numeric saved-marker display compatibility, not a general
malformed save recovery path or live marker/raster mutation.
