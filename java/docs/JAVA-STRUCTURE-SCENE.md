# Saved 3D structure overlays and selection (CAL-2498)

Port of the current saved-world structure portions of native
`f1d87082ffd0b58d79f211140ca115226d289bf3` (#1767), including
`storage.chunk.HeldStart`/ `StructureIndex`, `render.world.structures_of`,
`render.scene.structure_in`, structure collection and the depth-aware
stroke compositor.

```sh
java -jar calcite-java.jar --render WORLD --look 180,90 --structures --out starts.png
java -jar calcite-java.jar --render WORLD --look 45,30 --structure minecraft:village_plains \
    --area -128,-128,127,127 --size 640,640 --out village.png
```

The picture reader uses actual saved `structures.starts` keys and
`Children[].BB`, including nonstock saved keys, as the native picture does.
It does not substitute template guesses or use the different live stock
spawn/loot predicate index. A start's whole box is the union of its saved
pieces, not a separately invented box. Malformed/missing boxes are discarded;
numeric arrays/lists take six coordinates and invert into order where needed.
References use actual encoded positions, admitting owners at most eight
chunks away in each horizontal direction, excluding self.

`--structures` retains starts in finished chunks; an unfinished start is
included only when a finished chunk refers to that key at that owner. Read
actual referenced owners past the requested area's edges, not guessed
neighbors. A start's whole box must intersect the area's x/z and requested
height range; its actual edges are retained. No files are changed or chunks
generated. The historical map reader preserves the original structure fields
when it invokes the existing historical chunk upgrader for a structure
picture, as native does. The exact new fixtures are current-version saved
rows, not a claim of all historic structure datafixes.

`--structure ID` searches starts in the given area (including referred
unfinished starts in the area), selects the nearest box center to the area's
center, then uses that actual horizontal box and its vertical range unless
`--y` overrides the latter. This selector alone does not request overlays;
both flags may be combined. It does not search for a new structure or
for owners outside the selection area.

Whole boxes are pink, pieces yellow; each edge is projected using the native
camera lens, including perspective near-plane clipping. Mark each edge on
the same two-by-two subpixel rays as the rest of the scene. As native does,
whole edges take priority over piece edges and visible marks take priority
over hidden marks; hidden edges mix 30% of their color with the sample
beneath, using the actual opaque-ray distance and the native distance slack.
Each sample is composed before the normal premultiplied four-ray pixel
rounding. Structure boxes do not expand the fitted visible-terrain bounds.

Validation on JDK 21 using actual current-version Anvil chunks:
- Literal native four-by-four world with two huts, a tower referenced by
  a neighboring chunk, an unfinished mine reached by a finished chunk,
  an unreferenced well and an empty start. Exact actual saved piece/whole
  boxes and custom names; numeric list, byte/long/int array, inverted/extra/
  malformed piece rows and eight-chunk reference rules checked directly.
- Native nearest selection of the two huts, including the exact box
  (2,6,2) through (9,9,6), and the referenced unfinished mine
  (40,2,18) through (55,9,29). Missing/unreferenced and outside-search
  starts are excluded from the selection. External completed tower and
  unfinished mine boxes correctly draw where a finished chunk references
  them from the requested area.
- All native overlay pixel-count thresholds for pink whole/yellow piece
  edges passed; visible/hidden pink samples on the native occlusion
  fixtures yielded 433/634 pixels in perspective and 534/593 orthographic.
  This validates the ported fixtures, not independent native PNG bytes.
- Repeated actual perspective overlay PNG files are byte-identical. CLI
  selecting the exact hut/mine, combined filters, invalid identifier/
  selection refusals, and unchanged world and previous output bytes.
- Prior saved pictures, slices, 3D scenes, filters and generator
  density/planning/CLI regression tests pass.

The saved-world overlay is not automatically enabled in the generator
command: an out-of-area owner for that command must first be generated in
the temporary world, not fabricated. That generated-owner routing remains
separate. No live, GPU or performance claim.
