# Native lenient optional saved banner names

Native `MapBanner.CODEC` uses `lenient_name`: if
`Component.from_nbt` fails, it drops only the optional name,
keeping the banner position and dye without a partial-row
diagnostic. Its later duplicate-position insertion replaces
the existing decoration with the new nameless marker while
preserving order.

Direct ordinary saved-map delivery now projects that exact
behavior for definitely invalid top-level component shapes:
the six finite numeric tag kinds, bounded byte/int/long arrays
and an empty list. The source NBT remains unchanged; no name is
invented and no other label is interpreted. Unknown compounds,
nonempty unsupported lists, reactive/interactive labels,
nonfinite numerics and oversized arrays remain refused rather
than being silently erased. A separate projection omission
count preserves strict frame/copy eligibility before and after
direct display. Row diagnostics still report only actual
unreadable banner/frame rows, not this lenient name omission.
Drawing, generic/actual cartography, physical frame admission,
recipients and permission routes are unchanged.

`StockSavedMapLenientNameOwnerTest` exercises the real saved
map/player owner: six finite numeric names, three array kinds,
empty list, two valid passive names, and a separate duplicate
position map with both valid→invalid and invalid→valid
replacement and a surviving frame icon. The original physical
map files remain byte-identical. A real cold world/player
reopen sends the exact same projection. An unrelated holder
receives nothing; malformed interactive/oversized/list names
remain out. The strict copy and fixed-frame gates stay closed
for these names, including after a cached direct display.

Native `stock_saved_map_lenient_name_fixture.calx` round-trips
physical file-form NBT through actual `Maps.read` and asserts
no diagnostic, then uses the real carrier and packet writer.
Its stdout equals Java `--native-table`: four observations,
98,857 bytes, SHA-256
`c79b19bfcd79791be3dff3fe07f3619b0ae147a2865acf16003007eb157fc2d1`.
