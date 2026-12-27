# Stock bell notified attachment shape

Pinned Calx `0a957126`, `src/worldgen/shapes.calx` `SHAPE_BELL`,
`bell_updated`, `bell_toward`; `src/worldgen/survive.calx`
`SURVIVE_BELL`, `face_attaches`, `supports_center`.

Stock structure shape and the live held stock owner now use one native
notified-side rule. The floor/side support must be full-sturdy toward
the bell; the ceiling is center support from above, excluding the
native unstable-bottom-center fence-gate tag. Losing one of the two
walls changes a double-wall bell to single-wall facing the remaining
wall. A supported single-wall bell gains the other wall on the native
opposite-side notice. Asymmetric native face queries are preserved
(the notified face for losing a double-wall side, saved facing face
for gaining the other wall). Unknown support is not treated as air.
Conversions use the existing flags2 recursive shape publication,
retain powered state and the same physical bell block entity.

Loss of the only support routes through the existing natural-removal
game owner. A dedicated natural bell block-entity transition admits
only a unique canonical id/x/y/z row, validates the actual held owner
and removes that exact saved/projection row with the flags3 block
change. Generic ordinary block edits still refuse deleting a bell
block entity, and opaque/duplicate bell rows are not discarded.
Production checks the ordinary natural loot owner before any
destructive action and uses its existing reserved-drop transaction.
The verified stock bundle's bell loot document is one bell item
subject to survives_explosion. This fixture has no verified registry
snapshot to run that loot calculator; it checks the actual natural
removal route and physical block-entity transition, not item-drop
spawn parity.

`StockBellShapeOwnerTest` checks 1,728 source-rule and unknown-support
rows over all 32 pinned bell states, real held stock facts, 32 actual
bells and wall conversions, flags2 and preserved rows, the full floor
versus center ceiling distinction (fence center/fence-gate refusal),
16 flags3 natural-removal routes, canonical ordinary-delete refusal,
opaque-row dedicated-removal refusal, 16 retained canonical bells and
the opaque row on a physical Anvil reopen. The fixture uses the verified
`features.gz` facts; no actual ringing, placement, redstone receiver,
raid acoustics, generic block-entity removal, loot RNG or native
session parity is claimed.
