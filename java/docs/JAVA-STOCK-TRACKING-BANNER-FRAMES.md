# Canonical saved banners alongside tracking fixed frames

Calx `MapData.read` in `src/world/maps.calx` inserts the banner index
by its position key while adding its live decoration in source-list
order. It constructs saved frame decorations afterward.
`MapData.pack` enumerates the two independent JavaHashMap indexes,
rather than the combined live decorations. An ordinary frame index
update therefore also packs the existing banner index in native hash
order; it must not reorder the still-live decorations.

The physical tracking-frame owner now admits the exact canonical
literal-name banner subset alongside its bounded saved frame index.
Banner coordinates are exact three-int arrays and distinct; colors
are known nondefault stock dyes (white is omitted), names are absent
or literal strings within the existing saved label bounds, and no
guest/rich/partial fields are admitted. The same collision proof for
list-only default JavaHashMap tables is applied independently to
banner keys. Each valid map-only frame CAS retains all banner values,
packs its independent hash order and leaves the held live decorations
untouched. A source row order not yet equal to the hash order is
allowed, because native's first read takes its live order from that
physical list. Subsequent cold read uses the newly packed order.
No additional banner interaction, drawing or recipient authority is
introduced. Unlocked maps still require the unchanged global no-draw
proof, and banners and frames together may not exceed the existing
256 saved-marker bound, including all pending physical reservations.

`StockTrackingBannerFixedFramesTest` exercises a canonical locked and
unlocked map, five saved literal/absent banner labels per map including
non-ASCII text, colliding hash keys, one banner at the exact framed
block, and an off-map banner that stays saved but is not shown. Two
actual physical frames replace and insert anchors into each map.
Two actual same-level sinks receive eight complete expected native
packet bodies; the other level receives none. The live markers remain
in original banner-list order across the checkpoint's independent
hash reorder. Two cold inventory packets have the new saved order.
Exact journal rescue restores the saved map files, and both entity
sidecars are unchanged. Additional checks reject duplicate positions,
explicit default-white/non-stock colors, rich labels, a 257th combined
saved row, and unauthorized banner changes through frame CAS.
The complete byte expectations are source-derived, not a new native
server packet capture.

## Passive rich labels

The subsequent owner slice admits the already native-verified passive
saved label codec as well as plain literal strings. In
`MapData.read` native `lenient_name` checks the component but retains
the original NBT tag, while decoration display emits its canonical
component representation. The frame CAS now accepts only a complete
passive client projection of those valid names, preserving every
original saved tag during its independent banner hash-index pack.
There is no lenient absent-name normalization, partial display,
guest text or interactive/reactive component admission on the writable
frame path. Client translations, key bindings, numeric translation
arguments, and the bounded passive style/extras/font/shadow-color
forms reuse the existing direct-display codec. Selector, score and
world-resolved NBT, click/hover (also nested), malformed colors and
unknown components remain refused.

The physical test additionally runs the rich source in a locked and
unlocked map, including Unicode styled text, client translation/key
binding, nested style/extras, and shadow colors. A valid raw
type-discriminated literal becomes its native plain wire component
while remaining a compound tag in the saved banner row. Four extra
physical frames, eight additional live packet bodies and two extra
cold packet bodies are checked with the independently native-verified
direct display projection. The exact packed rich source and its cold
rescue image remain unchanged. Existing native replay digests for the
rich, client-label, visual-style, and ordinary saved decoration owners
also remain green.
