# Source-less powered fence gate vibration

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/world/block_updates.calx` FenceGateBlock neighborChanged:
set open and powered together with flags 2, on a real swing emit its
sound and then post source-less BLOCK_OPEN or BLOCK_CLOSE at the
center (`src/world/game_events.calx` post_at_block). Open=10 and close=9,
both notification radius16, ordinary listener radius8. No event for a
changes-only power bit. The normal stock redstone gate owner now has
this bounded source-specific callback after its real swing sound.

The existing stock vanilla-only non-replay source-less NOTE_BLOCK_PLAY
owner is shared privately for this exact source too. No arbitrary
event/recipient API. Same sole ordinary canonical saved sensor in the
source's own held column, native radius-16 full block-ticking dispatch
cube, no wool in its relevant sections, no other stock sculk listener
or catalyst, no adjacent resonance. No actor UUID or projectile owner
is synthesized. No manual/player gate source. Native candidate
frequency, same-tick distance and higher-frequency tie rules are used;
a new tick or current in-flight vibration cannot displace the chosen
event. Active/cooldown sensor does not accept. Existing saved vibration
turn performs selection, travel, phase activation and persistence.

Validation:

* `tools/reference/reproduce-stock-powered-gate.sh` extracts pinned native
  Selector.try_add, frequency and notification/listener radius functions.
  Java `StockSavedVibrationOwnerTest --gate-reference` matches 902 rows
  (900 old/new tick, distance and open/close frequency pairs, 2 source
  radius/frequency rows) byte-for-byte:
  SHA-256 `f37e191340dcfcce069344f5b17e2723803502cfbe16a740d94370d5b68673bf`.
  The verified local bundle's actual game-event tag includes both
  block_open and block_close, alongside the exact 16 wool occluder
  names already compared by `stock_note_vibration_tags.py`.
* New actual ticketed stock held-body, physical Anvil fixture powers an
  oak fence gate through real redstone edits. Power-bit-only changes with
  no swing leave sound, level RNG and selector untouched. Wool refusal
  preserves ordinary gate behavior. Six actual swings and sounds check
  state before sound and original selector at sound, thus sound before
  candidate update. Close(9) followed by open(10) at the same distance
  and tick replaces the selector; following same-distance close leaves
  open. Actual arrival sets frequency10 and power12; a rise while
  active is refused; after active30 and cooldown10, an actual later
  closing edge arrives frequency9 and power12 and the physical 30-tick
  queue is exact. Three native-format particle receipts across both
  arrivals, six gate pitch draws and two sensor activation/one stop
  draws; no duplicate reload after the first successful receipt.
* Combined StockSavedVibrationOwnerTest: 12 held/physical fixtures and
  16 source-format particle bodies. Existing StockFenceGateTest:
  all thirteen stock gate types, 104 flag/state transitions, 82 exact
  registered sound packet bodies/draws, six refusals and Anvil reopen.

Not player-triggered, trapdoor or door admission, a general dispatcher,
cross-column/other listener acceptance, wool ray testing, calibrated
incoming admission, plugin/source attribution or whole-server parity.
No performance claim.
