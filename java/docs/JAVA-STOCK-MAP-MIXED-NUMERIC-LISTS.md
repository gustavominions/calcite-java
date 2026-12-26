# Saved map raster and position numeric lists

Native NBT writes heterogeneous list elements with a singleton
empty-key compound wrapper and unwraps precisely one level on
read. `MapData.read` then reads any numeric list through
`Codec.BYTE_BUFFER` for colors or `BlockPos.CODEC`'s number-to-int
projection for the saved banner/frame position.

Java's NBT storage codec deliberately retains physical tag
representation. The actual stock map data reader and bounded
saved marker position projection now unwrap one such entry before
the same existing number conversion. The whole numeric list is
still validated even for a wrong-length raster, whose native
valid numeric result is blank; nonnumeric colors still refuse the
whole map. Nested wrappers and compounds with extra fields do not
become numbers. The existing bounded position/list/label admission
and canonical cartography banner/frame copy rules remain unchanged.
Only the normalized saved raster may enter the same supported map
owner and its existing durable lock copy. Original source files
are not rewritten and no drawing or new recipient is enabled.

`StockMapMixedNumericListOwnerTest` writes actual gzip map/player
files, including all 16,384 heterogeneous pixels in six numeric
NBT widths, mixed banner and frame positions, a short valid numeric
raster and three invalid raster cases. It compares real carrier
packets, an actual nonholder, a durable LOCK result with canonical
ByteArray colors and its cold map reopen. Source files remain
byte-identical. The source fixture
`stock_map_mixed_numeric_list_fixture.calx` writes and rereads
file-form NBT through native `Tag.write_unnamed/read_unnamed`, then
uses `MapData.read`, ordinary holder packet delivery and
`MapData.locked_copy`.

Native stdout equals the Java test's `--native-table` output:
6 lines, 98,427 bytes, SHA-256
`5b46a173518317054b9cc7435f7125e7f2434c1f9b67241c6fef0d2ca441e973`.
Ten focused map owner/recovery/decorations regressions passed.
