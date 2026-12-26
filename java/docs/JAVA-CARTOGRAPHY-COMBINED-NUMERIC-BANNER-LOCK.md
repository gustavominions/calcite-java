# Scoped LOCK: numeric literal banners together with saved frame icons

Native saved map loading decodes banner positions and dye through
the same codecs regardless of whether there are saved frame rows.
The banner index replaces duplicate positions, keeping the last
decoded value, while the live marker keeps its original insertion
place. Native `locked_copy` keeps its live decorations and banner
index, but packs no frame index. Thus a cold reopen retains the
canonical packed banner rows and loses the old frame icons.

The real scoped cartography LOCK extends its already proven
combined saved-frame/literal-banner copy to allow the ordinary
bounded numeric banner position and lenient/default dye projection
and duplicate-key replacement, with the same 256-raw-row total
bound. Rich/invalid optional names with saved frames remain
refused. The strict whole saved projection still rejects
unreadable/unknown/oversized row fields, observed physical/nested
map frames, changed runtime markers, guests or unproved drawing.
Generic result handling, physical frame admission and recipients
remain unchanged.

Actual FULL Anvil cartography table plus physical player/map/index
fixtures combine six mixed numeric/banner dye rows (five packed),
four duplicate and mixed position rows (two packed) and one
nontracking numeric banner with seven saved numeric frame rows
(six native live icons). Native packed integer coordinates, dye
omission, literal name and hash index order match. A retained
full-inventory result reuses one map ID and later consumes its
inputs exactly once. Live and ordinary rejoin packets retain the
six copied frame icons; true cold reopen has none. Original files
remain byte-identical. Previous combined negative tests now treat
this proven numeric/duplicate subset as supported; malformed,
rich/name, extra-field, oversized and actual dynamic/physical
sources remain negative.

Native `stock_cartography_combined_numeric_banner_lock_fixture.calx`
round-trips physical file-form NBT (including valid bounded
partial position diagnostics), actual native menu, map read,
locked copy/pack/cold read and packet writer.
Native stdout equals Java `--native-combined-numeric-banner-lock`:
27 observations, 297,652 bytes, SHA-256
`a7127d420396c9e79741b517e93b37431a6fda555013d335a97de45308edacac`.
