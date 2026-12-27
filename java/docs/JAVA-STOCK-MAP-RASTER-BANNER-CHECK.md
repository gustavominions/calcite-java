# held native map banner checks

Native source: `src/world/maps.calx` (`update`, `check_banners`,
`banner_at`, `same_banner`, `remove_decoration`, `pack`).

The ordinary same-realm non-ceiling raster owner now stages checks of existing
canonical saved banner keys whose block columns occur in an actual sampled
pixel. This includes the native predecessor row and samples outside the write
radius/dither mask. It checks x then z and same-position columns in native
HashMap order. The last raw duplicate position determines the saved index;
the independent live raw marker insertion order remains intact until removal.

The bounded ordinary banner source is at most twelve raw rows. Its native
default 16-bucket list-only index cannot resize or treeify. Removing entries
preserves surviving index order; the durable rewrite omits an empty banner
index. Existing canonical frame rows retain their independently packed index.
The Nether ceiling branch still never runs these checks.

Only the existing current published FULL holder can supply the sampled
coordinate. The production capability verifies the actual carrier's current
stock realm as for the raster, then reads only the existing saved banner
position after a successful pixel sample. No ticket, generation, disk read,
inhabited drain, raw chunk handle, alternate realm, or extra recipient is
introduced. The exact stock standing/wall banner dye is determined by the
current block state. A missing or differently colored banner is conclusively
gone. For the same dye, the current FULL document's unique exact block entity
may supply an absent or bounded literal CustomName. The same literal retains
the banner; an unequal literal/absence removes it. Rich/ambiguous/unsupported
names, noncanonical block entities, unavailable/stale FULL and out-of-height
checks fail closed. No generic rich component equality is presumed.

The complete sampled raster and banner removals stage before publishing either.
A missing later sample or unproved banner fact commits neither. The CAS store
checks the exact current map before-image, the exact removed existing keys,
and independently preserved/packed frame and banner indexes. A removal alone
dirties the map and holders' decorations just as native does; no fake pixel
rectangle is emitted. Holders maintain their existing decoration send cadence
and pixel dirty union. No on-use banner toggle, new marker placement, guest
marks, custom realms, pending chunk drawing continuation, physical frame
destructive lifecycle, or authority expansion is implemented here.

## focused evidence

`StockRasterBannerCheckOwnerTest`: three independent real End Anvil worlds,
25 FULL held columns each, two physical saved-player map holders each. Eleven
unique banner positions with twelve raw rows, a retained saved frame, same-x/z
missing rows (including samples outside the radius), retained same-dye literal,
changed literal, changed dye. A successful blank-raster draw publishes the
native exact 2x2 patch; a prefilled raster produces marker-only dirty commit.
Both holders receive the remaining live markers on their existing fifth-dirty
turn cadence. A same-dye rich current name makes the whole staged cut refuse,
including previously proved missing keys and pending raster bytes. All three
cases check unchanged FULL demand, original map bytes until checkpoint,
physical exact saved bytes and cold journal rescue (refusal preserves original
bytes). Empty-index omission and fabricated removal keys are checked separately.

These are scoped source-derived physical owner and packet witnesses, not a
general claim of all map lifecycle, worldgen, official client, or performance
parity.
