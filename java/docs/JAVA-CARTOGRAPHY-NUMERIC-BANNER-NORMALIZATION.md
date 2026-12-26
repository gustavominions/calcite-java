# Scoped cartography LOCK: native saved banner position/dye normalization

Native `MapData.read` reads a saved banner's position through the
bounded numeric `BlockPos.CODEC` projection and its optional dye
leniently, with white as the default. Native `MapData.locked_copy`
retains the actual live decoration order. `MapData.pack` writes
the canonical IntArray position, omits default-white dye, keeps
the actual name tag, and iterates its banner index in JavaHashMap
order. Equal decoded positions use the last banner at that key.

The scoped ordinary stock cartography LOCK now uses the same
already source-proved position/dye projection for its saved-only
banner source, within the existing position/row limits and the
older passive label admission (plain 256 rows, rich seven).
Canonical fields are unchanged; other valid numeric position
forms and native default-white dyes normalize in the new durable
map. Bounded overlength numeric lists keep their first three
after validating all elements, and aliases decoded to the same
position replace the prior value. The existing immutable
live-order projection preserves the source map's actual display
until cold reopen. The generic postprocess and saved-frame copy
gates are not widened. Unknown extra row fields, unreadable or
over-bound positions, reactive/guest content, actual observed
frame sources and changed/unproved runtime drawing remain out.
No permission, map source, recipient or source file mutation
is introduced.

`StockCartographyTrackingLockOwnerTest` opens three real FULL
Anvil cartography menus: plain mixed byte/long/fractional/partial
positions with default-white dye and decoded duplicate key,
rich numeric positions on a passive source with a retained made
result in a full inventory, and a single nontracking banner.
Canonical raw name tags and all normalized durable rows, the
real live map holder packet and cold reopened physical
map/player packet, sound, and actual map ID/target provenance
are checked. Short, extra-field, reactive, over-bound, combined
frame and changed runtime sources remain refused. Original
map files stay byte-identical. The native
`stock_cartography_numeric_banner_normalization_fixture.calx`
round-trips file-form NBT, verifies native position partial
diagnostics where applicable, uses actual `Menu.click`,
`MapData.read/locked_copy/pack` and compares the canonical output
rows and live/cold native packets. Java does not claim the exact
native detailed parse log text.

Native stdout equals Java `--native-numeric-banner-lock`:
24 observations, 199,375 bytes, SHA-256
`2a229ad4d325c8082453e9fde97e970e551ae9abf661ba336cb422bced1c12e5`.
Eleven focused owner/cartography/recovery/decorations suites
passed, retaining the previous positive packet witness hashes.
