# Stock saved ordinary and calibrated sculk sensor turn

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/world/vibrations.calx` (canonical records, selector, frequency, power,
countdown), `src/world/game_events.calx` (tick_vibration_carried,
received_power), `src/world/block_entity_ticks.calx` (VIBRATION_TICKER),
`src/world/sources.calx` (sculk_activate), and
`src/server/level.calx` (send_vibration and adjacent block-ticking gate).

A bounded, real held block-entity owner now advances a **saved**, canonical
ordinary or calibrated sensor's in-flight event or selected event. No new incoming event
admission. The stock vanilla-only, non-replay local world factory binds this
path to the existing block-entity turn; other configurations retain opaque
rows. UUID-shaped source and projectile-owner fields are preserved while
in flight, not resolved or credited. Unknown, malformed, noncanonical,
zero-distance, out-of-range, duplicate-position and shrieker rows are not admitted.
The source distance bounds are eight for ordinary and sixteen for calibrated.

Selection waits until the selected tick has passed, uses the floored travel
distance, and clears the selector. The native particle/reload position and
remaining delay use an existing stock wire layout; the real same-dimension
active player recipient test is reused. A checkpoint does not clear reload
state: only removal of the simulation-owned column does. No new guest,
network-request, or particle-command authority is introduced.

Arrival requires all nine adjacent columns held and block-ticking. A busy
sensor discards the event without activation or draws. An inactive sensor
activates only where isolated stock geometry has no adjacent
amethyst resonator or other saved sculk listener/catalyst in the nine held
columns. Unsupported arrival is not consumed. The checked stock state, cleared
listener and new frequency share the checked held-column image; normal
redstone neighbor and comparator paths, thirty-tick ordinary or ten-tick calibrated phase queue, and dry
clicking sound follow. Existing scheduled active/cooldown turns finish the
phase. Waterlogged activation emits no dry sound draw.

Validation:

* `tools/reference/reproduce-stock-saved-vibration.sh` extracts and runs
  the pinned native frequency/index, received-power, decrement, and
  Selector.chosen_by functions; 61 frequencies, 918 block-distance powers,
  1,782 calibrated block-distance powers, 9 countdowns, 36 selector comparisons, 2,806 rows.
  Java `StockSavedVibrationOwnerTest --reference` matches byte-for-byte:
  SHA-256 `1d6460416bc4dce2f8bcd4453ac0fc39808cfc0236b922d0e7553d780896a139`.
* `StockSavedVibrationOwnerTest` runs ten actual ticketed held-body fixtures
  through the common station/block-entity tick owner and real Anvil
  compare/write/reopen. Dry projectile-land travels 3→2 across a cold
  reopen, 2→1→arrival, produces frequency 2 and power 10 in all weak
  directions/strong up, persists the exact 30-tick queue, and finishes
  cooldown and inactive on a second reopen. A wet selected step is selected
  after the saved tick, reaches frequency 1/power 12 and draws nothing.
  Busy phase discards, missing adjacent block ticking waits at zero,
  including a checkpoint with unrelated saved work, and a resonator
  preserves an unsupported event without emission or RNG. A calibrated
  dry projectile event from twelve blocks away resumes with its saved
  three remaining ticks, reaches power 4/frequency 2, retains west-facing
  zero weak output in that direction, and strong output only upward.
  A calibrated wet selector at sixteen blocks travels sixteen turns and
  reaches power 1/frequency 1, with no sound draw. The saved event's arrival
  does not re-check the current calibration input (the native
  VIBRATION_TICKER only checks inactivity and kind at arrival); incoming
  calibration admission is not implemented. Ordinary >8 and calibrated
  >16 rows, as well as physical duplicate-position rows, remain unchanged.
  Ten particle receipts and four registered dry sound bodies match the pinned source
  format in `tools/reference/stock_saved_vibration_wire.py`; the actual
  fixture sound seed sequence is the existing Java publication sequence,
  not an assertion of native level RNG seed identity.

This is not general vibration admission, multi-listener path equivalence,
source attribution (#1753), incoming calibrated-sensor admission, resonance, shrieker
activation, catalyst death, custom registries, native debug publication,
or whole-server tick/replay parity. No performance result is claimed.
