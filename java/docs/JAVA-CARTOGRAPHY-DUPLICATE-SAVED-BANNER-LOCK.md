# Native duplicate saved banner replacement in cartography LOCK

Native `MapData.read` builds a banner index keyed by saved block
position. Repeated valid positions replace the old index value
and update the existing live ordered decoration key. Native
`MapData.locked_copy` retains that live order and copies the index;
`MapData.pack` stores one last raw banner value per position in
the native hash-table iteration order, which is the next cold
map's decoration hydration order.

The actual scoped cartography LOCK path now accepts repeated
canonical saved banner positions within the previously supported
display-row count (plain 256 and rich seven raw rows). The raw
source remains untouched. The existing canonical tag/dye and
legacy passive literal/style admission still applies to all
source rows, the copy has no guest marks or unproved physical
frame/raster, and the existing live decoration snapshot and
durable hash-table order mechanism handles the replacement.
Repeated keys remain out of the generic postprocess route and
the actual saved-frame-copy combination; any map source with
changed runtime marks is still refused. No new recipient,
permission, map source or general mutation is enabled.

`StockCartographyTrackingLockOwnerTest` adds three real FULL Anvil
cartography cases: rich repeated/colliding rows (six source rows
become four), plain repeated positions across a resize boundary
(eighteen source rows become thirteen), and a nontracking rich
map. The plain case first makes and retains one actual map ID
with a full inventory, then takes it after space opens. The
native expected last raw tags and packed row order, ordinary
sound, target receipt, real live holder packet and cold
reopened physical player/map packets agree. Repeated source
positions with reactive names, saved-frame rows, or changed
runtime projection are still refused. Original source map
files remain byte-identical.

The native `stock_cartography_duplicate_saved_banner_lock_fixture.calx`
uses actual `Menu.click`, `MapData.read/locked_copy/pack`,
and ordinary live and cold native packets. It checks one last
raw tag per distinct saved position. Native stdout exactly
matches Java `--native-duplicate-banner-lock`: 24 observations,
199,967 bytes, SHA-256
`5e1198995bf49636f828f847d7d65d8e0caac302203db28c658bf5c5e3e5dfde`.
Ten focused owner/map/cartography/recovery regressions passed;
all prior positive source witnesses retain their hashes.
