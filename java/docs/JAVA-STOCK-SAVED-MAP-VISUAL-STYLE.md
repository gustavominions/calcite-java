# Saved stock banners: passive font and shadow color

Native saved component style includes a font identifier and
`shadow_color`, as either a packed numeric ARGB value or an RGBA
number list. The native decoration name is parsed and then sent
as the canonical component NBT: a shadow color becomes a single
IntTag, and the font identifier has its canonical namespace.

The existing passive map display projection now admits these two
visual fields alongside its literal, translation and key binding
components. It uses the shared saved component codec with the
native default JavaHashMap field insertion order, preserving all
six finite packed number types and source low-byte floor behavior
for bounded finite RGBA channels (including mixed physical NBT
lists and values outside 0..1). Non-finite or out-of-supported-range
channels and malformed identifiers stay refused. Font IDs are
client visual metadata, not server permission or resource fetching.
The existing team/LOCK copy admission, dynamic/reactive text refusal,
physical map ownership/recipients and saved map/raster fences remain
unchanged.

`StockSavedMapVisualStyleOwnerTest` opens real saved players/maps,
and checks packed byte/short/int/long/float/double shadow colors,
RGBA including mixed lists/signed zero/wrapping, default and
explicit fonts, Unicode, nested translation/key binding/siblings,
duplicate banner replacement and clipping, Nether marker updates
and a non-holder. Malformed, interactive, oversized and non-finite
labels remain outside the subset. Source files are byte-identical.

The native `stock_saved_map_visual_style_fixture.calx` writes and
reads file-form NBT, then uses actual `MapData.read`,
`decoration_name`, holder update and native packet codec. Native
stdout equals the Java `--native-table` output byte for byte:
15 observations, 73,134 bytes, SHA-256
`02632675427d18cc4d97cdb601dd7bab56fe6fe6bc930806b4ed9788628935b0`.
Ten focused owner/label/recovery regressions passed. This is
passive visual saved map parity, not arbitrary component support
or mutable frame/raster drawing.
