# Native selected current level metadata read

Native `storage.level.LevelData.parse` reads the selected typed fields of
an already decoded NBT Data compound (including actual `Tag.number_int`,
`number_long`, `number_bool`, `int_stream`, and mixed list string handling).
Java's generic parser continues to provide its existing SNBT bridge for
oracles, admission, historical migration, previous-primary and rescue
validation. The new direct typed reader selects the same fields from the
existing immutable NBT root, without reconstructing all unrelated NBT as
SNBT objects. Numeric coercion/truncation, default/fallback, list unwrap,
array handling, duplicate brands/removed feature ordering, UUID, difficulty,
spawn, version history and feature flags retain exact interpretation.

The **existing healthy ordinary private clock receipt** alone calls the
selected reader, after the already existing current-metadata file and
format validation and under its exclusive stock vanilla source conditions.
Declared, provider, managed, rescue, custom, editable-continuity, and
non-ordinary paths retain the original reader. Startup's original level
admission/parser is unchanged. The existing primary before-image capture,
metadata equality check, source revalidation, current-version gate, byte
budgets, physical write/backup barriers and old/new source identity are
unchanged. Opaque data remains in its original decoded document and
physical source; this projection does not write or authorize anything.

`StockLevelSelectedReadTest` uses 33 actual gzip current `level.dat` files,
including mixed physical NBT list wrappers, signed numeric coercions,
negative fractional numbers, NaN/infinity, numeric arrays, defaults,
invalid optional fields and 32,768 unknown opaque int values. The complete
selected reader equals the retained generic `LevelData.parse` reader in
all cases. Four negative current metadata controls (older version,
McRegion, incompatible series and invalid gzip) retain identical
refusal messages and raw bytes. Actual `SavedWorldStart` ordinary stock
clock source rejects a changed but readable current primary before its
acceptance; exact restoration succeeds. Its existing checkpoint and
cold reopen preserve the old primary raw as `level.dat_old` and keep the
opaque field exact with the new tick. `LevelDatFileTest` and
`StockClockNumericMetadataTest` (actual native-shaped journal replay) pass
with their old guards.

For direct native proof, run `calcite.world.StockLevelSelectedReadTest
--prove <directory>` to capture the actual physical Data compound from
each current file into a bounded standalone binary manifest. Build
`java/tools/native_stock_level_selected_read.calx` from the native module
root `src/` with compiler `d41d6e119a66983359184bdde464281da7c4debb`.
The executable takes `<directory>/manifest.bin`, writes binary stdout.
`--native <directory> <native-output>` compares all 33 actual native
`LevelData.parse.write(1729)` receipts to Java's complete existing canonical
write. All 15,990 canonical bytes match (framed size 16,126 bytes, SHA-256
`583bfdc8c2fb2eebdb31908675a58f5fad3e111ab3e6c552cba36026725e2238`;
native executable SHA-256
`fc64c5187308393c8ffd016eb81242b00a3c47b2bc7d9cc24d6b8ef5f25b6bb8`).
This is the actual original native typed reader/writer, not a detached
handwritten expected-value table.

## Complete current physical read A/B

`StockLevelSelectedReadTest --bench <directory>` measures the complete
old/new physical gzip/current-file read on CPU 7 on three fresh Java 21
JVMs, A/B/B/A/A/B/B/A. Normal profile covers 32 real metadata files 25
rounds per sample; opaque profile repeatedly reads the one real physical
fixture with 32,768 extra opaque ints 20 rounds per sample. Both outputs
are equal. Fork-median wall and thread CPU milliseconds:

| Profile | Fork | Wall A/B | CPU A/B |
| --- | --- | --- | --- |
| normal | 1 | 123.823 / 97.201 | 58.900 / 46.887 |
| normal | 2 | 95.942 / 122.749 | 45.236 / 54.230 |
| normal | 3 | 72.087 / 69.656 | 30.963 / 30.663 |
| opaque | 1 | 74.931 / 47.579 | 36.377 / 27.098 |
| opaque | 2 | 72.583 / 41.533 | 34.468 / 21.910 |
| opaque | 3 | 55.582 / 33.802 | 26.008 / 16.931 |

Normal median-of-fork timings are mixed (95.942→97.201ms wall and
45.236→46.887ms CPU); allocation falls about 25.889→21.396MB (-17.4%).
For the physical opaque-field case all fork medians favor the selected
reader: 72.583→41.533ms wall (-42.8%) and 34.468→21.910ms thread CPU
(-36.4%), 51.374→5.776MB Java allocation (-88.8%). This measures the
isolated complete metadata read, not startup, storage force or overall
server speed. No speedup is claimed for the mixed normal timing profile.
