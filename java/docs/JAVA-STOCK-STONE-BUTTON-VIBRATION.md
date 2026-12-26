# Scheduled stone-button release vibration

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/world/sources.calx` button_check: a pressed button which is not
being held by an arrow sets powered=false with flags3, tells both the
ordinary and attached-support neighbors, plays the full volume/pitch
click-off, then posts source-less BLOCK_DEACTIVATE at the center with
no state. Native arrows_press returns false only for stone and
polished-blackstone buttons out of the fifteen stock button types.

Only these two arrow-insensitive **scheduled release** paths now bind
the existing source-less stock vibration callback, after the real
powered-bit edit, attached-neighbor update and click. No button press,
wooden release listener or player/projectile/arrow source admission.
Unpowered, stale-kind and failed edits are not emitters. Same private
stock vanilla-only non-replay path, sole canonical ordinary sensor in
the source's held column, source radius16 and receiver radius8,
FULL/ticking/no-wool dispatch cube, no other sculk recipient or adjacent
resonator. No arbitrary event/receiver API is exposed. BLOCK_DEACTIVATE
frequency9 uses the existing native selection/travel rules. Same-tick
button release stores its candidate without selecting it in that tick.

Validation:

* `tools/reference/reproduce-stock-released-button.sh` executes pinned
  native arrows_press with the actual fifteen stock button registry
  names supplied to a names-only fixture, and native frequency,
  notification radius and ordinary listener radius. Java
  `StockSavedVibrationOwnerTest --button-reference` matches 16 rows,
  including the only two arrow-insensitive types and 9/16/8:
  SHA-256 `d4fdea7593a93cf3543720faa844aa5070a2177e5aafd0357f33c2227250e297`.
  The pinned official local stock bundle's game-event tag also contains
  block_deactivate, verified by stock_note_vibration_tags.py.
* Two real held/physical Anvil fixtures, one for each arrow-insensitive
  button. Each starts with actual saved powered button + release tick,
  an old wooden button and an already released same-kind stale tick.
  Wooden existing click and stale tick produce no new listener event.
  Both real stone releases publish flags3, show the unpowered state at
  the sound and the still-unchanged selector, persist the source-less
  selected event under tick1, and schedule the attached-support lamp
  for four ticks. No release level RNG or same-turn particle. Actual
  cold reopen selects and travels; one dry level draw, frequency9,
  power12 and source-format particles. Second physical image retains
  the lamp's remaining two ticks plus sensor active30. Four exact
  particle bodies and six registered sound bodies across the cases;
  sound goldens reproduced by stock_button_vibration_wire.py from
  pinned registry/wire IDs and existing test publication seed sequence.
* Combined StockSavedVibrationOwnerTest passes 14 actual held/physical
  fixtures and 20 source-format particles. Existing StockSwitchSoundsTest
  passes all 15 stock button types and lever, 32 source-format packet
  bodies, actor exclusion and durable 20/30 tick turns. These previous
  switch tests are not a claim of wooden arrow behavior.

Not a button press, wooden arrow path, actor attribution, generic
game-event dispatcher, other/cross-column receiver, calibration,
occluding-ray or full server parity. No performance claim.
