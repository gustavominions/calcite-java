# Existing ordinary saved note instrument UpgradeData projection

Native `world.upgrade_data.upgrade_chunk` traverses the marked indices
and eight side passes in their original order. Its default fixer invokes
`SHAPE_NOTE`: a down or up notification recomputes the inert `instrument`
enum by reading the block above first. Only an above-playing instrument
wins from above; otherwise the block below supplies the instrument (and
an above-playing instrument below selects harp). The native `note` and
`powered` state properties are not changed by this metadata operation.
The active saved dry UpgradeData owner previously refused these marks
although the live and detached state projection already had the exact
stock instrument table.

Java now admits the note block's ordinary non-block-entity material
projection on the existing healthy held stock cut. All six upgrade
neighbors are read in native down/up/north/south/west/east order; each
vertical update reads the held above then below state. The existing
stock holder/version/source/3×3 and physical write/flags18 boundaries
stay unchanged. A block-entity-backed header or support is refused
rather than enabling an unowned or orphaned head, container or row.
This is static instrument **state metadata only**: no sound, audio,
record, playback, player, event, drop, new entity/holder or wider
generic source admission is added. The other stock note projection
callers are unchanged.

## Native and physical proof

Pinned Calx `0a957126`, compiler `d41d6e119a66983359184bdde464281da7c4debb`.
The native reproduction checks source hashes and directly compiles
original `upgrade_chunk`, `upgrade_block`, fixers and `update_or_destroy`
with real stock `update_shape`/facts in a local static BlockAccess
adapter. Any unowned random, destruction, scheduling, block entity or
other side-effect callback traps. No native Level startup/broadcast
claim.

```
python java/tools/reference/reproduce-stock-saved-note-upgrade.py \
  <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

The actual native registry identifies all 27 instrument classes (20
ordinary support instruments and seven BE-backed above-playing heads).
`StockSavedNoteUpgradeSourceTest` verifies all 1,350 current note states
(27 instruments ×25 note values ×2 power values) crossed with all 20
ordinary support instrument classes: 27,000 exact projections, 26,000
changes, above-then-below material read order. The 378 native detached
header/below-head controls exactly match the existing static projection;
the new healthy saved owner refuses them. Unknown above refuses before
another read. Native TSV SHA-256:
`2b4c651848c9b8a2560b792ee090952c86f13c81ea7b4697e6951e1b0bd9e43b`;
compressed resource SHA-256:
`908781016423c887368e7197423771be5a0fc05304d0756d976b9bd7d497c845`.

`SavedNoteUpgradeTest` reconstructs the actual native traversal:
1,358 note sites, all 1,350 state variants, 1,620 ordered indices
including 270 duplicates, all eight native side scans, 1,318 exact
flags18 metadata edits and 40 quiet sites. All 1,769,472 body words
match. The real existing signed-center held FULL holder exercises
four physical MCA files; the marker waits for block readiness, the
positive pass saves the center before the exact ordered publications,
and a stale physical halo leaves the center/marker byte-identical.
Both cold reopens are exact (32 unchanged physical read-only halo
comparisons). Six controls reject unsupported neighbor scheduling,
orphaned above/below BE state, physical header BE source, historical
unproved source and missing FULL halo. The prior dry door UpgradeData
owner still has its own exact source and physical regression.

No activation, playback, generalized historical restoration or
performance claim.
