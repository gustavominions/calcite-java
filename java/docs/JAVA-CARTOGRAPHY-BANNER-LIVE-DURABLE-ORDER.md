# Bounded saved-only cartography LOCK: live vs durable banner order

A native locked map copies its current ordered decorations from
the source, but the durable `MapData.pack` writes the banners in
the banner index's JavaHashMap iteration order. A cold reopened
map hydrates decorations in that packed order. These can differ,
even without any drawing, entity activity or player marker changes.

Only the existing actual cartography result owner now preserves
both orders for canonical lists of at most seven banners. This is
the original rich-copy size/content bound: unique canonical
positions/dyes, existing passive literal/style name codec, no
guest/dynamic or unproved physical/drawing source. Seven keys in a
default 16-bucket JavaHashMap cannot cause load-factor resizing or
treeification; ordinary hash bucket ordering and collision-chain
insertion order reproduce the native durable row list. A new
locked map is durably saved with these ordered raw banner tags,
while the actual map owner retains the source's exact live
decoration snapshot until a real cold reopen. The established
saved-frame copy uses the same immutable lifetime; old captured
frame icons still deny fixed-frame admission. Banner-only order
retention does not change the existing locked/nontracking,
unchanged-marker fixed-frame gate or any recipient rules. Map
identity is still checked. Generic map postprocess keeps its
previous admission. This initial seven-row cut did not claim larger plain list
ordering. See the later
[JAVA-CARTOGRAPHY-BANNER-RESIZE-ORDER.md](JAVA-CARTOGRAPHY-BANNER-RESIZE-ORDER.md)
for bounded plain lists through native resize and tree-bin ordering.

`StockCartographyTrackingLockOwnerTest` uses real FULL Anvil
cartography menus, physical players/maps/index and actual take
packets for four cases: reversed rich rows, colliding rich rows
with full-inventory retained made map and later successful take,
reversed plain rows on a nontracking map, and seven rich rows with
six keys in one bucket. It checks native packed row order, the
live holder packet, the cold reopened physical map and player
packet, sound, exact inserted target provenance and no duplicate
ID. Eight rich rows and sources with changed runtime marks remain
refused. Source map bytes stay unchanged. The native fixture
`stock_cartography_banner_live_durable_order_fixture.calx` uses
actual `Menu.click`, `MapData.read/locked_copy/pack`, and live and
cold native map writers. It verifies raw row-tag equality in the
ordered packed list, not just marker counts.

Native stdout matches Java `--native-banner-order` byte for byte:
32 observations, 267,189 bytes, SHA-256
`2cc3508b0be6ce1150f98ecd2426af24a2537aea611c816ef803ae7d08a90c33`.
Ten focused owner/map/cartography/recovery suites passed, including
the previous positive rich, saved frame, retained, hotbar/offhand
and variant witnesses. This is bounded actual map copy/persistence,
not live marker mutation, generic permissions or complete map parity.
