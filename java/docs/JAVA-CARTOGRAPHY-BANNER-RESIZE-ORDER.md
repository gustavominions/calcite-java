# Plain saved banner order through HashMap resize and tree bins

The native compiler runtime's `calx_jtable.c` implements Java
HashMap's default capacity, load factor, stable resize splits,
collision-chain insertion, comparable-key tree bins, root order
and tree splitting. `cx_jt_copy` copies the complete structure.
The banner keys are canonical ASCII strings derived from saved
block positions, so their Java hash and comparable order match
the native source.

The existing cartography live/durable order cut now reconstructs
the native packed banner index for plain canonical saved lists
within the established 256-row display limit, not just seven.
The earlier rich label limit of seven, canonical content checks,
existing logical map/physical owner, source raster/marker/recipient
gates and generic postprocess path are unchanged. Actual locked
copy still retains its live decoration snapshot, and actual
physical cold reopen hydrates the packed banner order. This did not enable any new field, source of map IDs, permissions,
marker mutations or frame authority. The later
[JAVA-CARTOGRAPHY-DUPLICATE-SAVED-BANNER-LOCK.md](JAVA-CARTOGRAPHY-DUPLICATE-SAVED-BANNER-LOCK.md)
cut proves bounded native replacement for duplicate position keys.

`StockCartographyTrackingLockOwnerTest` adds four real FULL
Anvil cartography cases: 13 and 49 distinct keys across load-factor
resizes, 25 unique keys in the same default 64-bin bucket to form a
tree, and 256 keys with that cluster split over later resizes.
The passive case first retains the actual made map in a full
inventory and later takes it once. The source renderer emits live
and cold holder packets and the actual packed raw banner row
order is verified against native output, preserving every tag.
A 257-row tracking source remains refused. Source files remain
unchanged. The existing legacy behavior outside this bounded
plain display scope is not claimed.

The native `stock_cartography_banner_resize_order_fixture.calx`
uses actual `Menu.click`, `MapData.read/locked_copy/pack`,
and native live and cold map packets, verifies all raw banner
rows and prints their packed coordinate sequence. Native stdout
matches Java `--native-large-banner-order`: 32 observations,
291,650 bytes, SHA-256
`abc6adf96e6cace7e3941fe217e0fee3c18f83adc085e0b24514ae48a0490b29`.
Ten focused owner/cartography/recovery suites passed, preserving
all earlier smaller-list, retained, frame, hotbar/offhand and
variant witness hashes. No whole-server or full map parity claim.
