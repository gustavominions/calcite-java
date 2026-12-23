# Stock pitcher and cocoa shape updates

Native reference: `3184491e`, `src/worldgen/shapes.calx`
(`SHAPE_COCOA`, `SHAPE_PITCHER_CROP`, `SHAPE_DOUBLE_PLANT`) and
`src/worldgen/survive.calx` (pitcher survival).

- Pitcher age three and four require the opposite half on the relevant
  vertical neighbor update; the counterpart need not have equal age.
  Lower halves require farmland and raw light at least eight. Upper
  halves require a pitcher lower half. Earlier stages remain single.
- Cocoa checks its attachment only on the matching facing update.
  The stock jungle-logs tag includes jungle log and wood, and their
  stripped variants. Unrelated faces and unloaded supports are left alone.
- The existing live block owner removes unsupported blocks using natural
  block loot and sends the break visual after a successful write. The
  upper pitcher has no independent drops. The existing guard for loot
  suppression remains in effect.

`LivePairedPlantsTest` uses the stock online world factory, ordinary
crop growth, live neighbor updates, actual item entities and Anvil
save/reopen. It checks age-three/four writes and flags, mature upper
loss, unsupported/dark lower loss, early standalone and obstructed
growth, facing-only cocoa support and physical loot, including suppression.

This slice is for stock loaded terrain. It does not add custom predicates
or a game-event bus; the native block-destroy game event remains outside
this owner. It does not claim a general double-plant implementation.
