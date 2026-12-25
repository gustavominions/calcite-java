# Stock random tick selection: native witness

The updated native scan in `world/chunk.calx` (CAL-3062 and CAL-3197)
uses exact per-cell bits when held, can transfer the bits for unchanged shared
sections, and preserves the position generator across misses and callbacks.
The current Java owner uses section counts and a conservative 64-cell group mask.
It reads the actual state for a possible hit and refreshes the mask after the
callback. The two representations have different caching/retention costs and
ownership; this is not a claim that Java ports native `TickBits` caching.

The important selection contract is the set and order of hit positions, their
state and block/fluid random-tick flags, advancement of the signed 32-bit
position LCG (even after a callback clears the final ticking state of the current
section), and interleaving with draws of the independent level RNG.

## Checked receipt

Native source: `ellipog/calcite@0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler pin `ff3db0faa`, generated stock Minecraft 26.4.1 facts. Native
`Chunk.scan_random_ticks` was executed against two actual columns, one
without held bits and one initially holding its actual bits, with subsequent
shared-section copying/bit transfer/rebuild. Their full traces were identical.
The Java test drives the actual `TicketedStockSimulation.tickAt` selector
against a column admitted through binary saved-NBT decoding, with the stock
properties. Authored callbacks mutate its editable body. Both witnesses use
the actual legacy level RNG and precipitation-roll order.

* All 37,840 stock state flag combinations matched: 36,284 do not tick,
  1,540 are block-only, 16 have both block and fluid flags (lava).
  There are zero fluid-only states in these stock facts.
* Five seeds, including a negative long; speeds 1, 3, 50 and 211; four ticks
  each: 80 full ordered traces. 15,149 selected block/fluid callbacks and
  115 precipitation callbacks. Each records position, relevant state/flags
  and the level RNG draw, and each tick records its final position RNG value.
* Uniform ticking/non-ticking/air sections, mixed sparse ticking states and
  lava, highest section, negative heights, signed LCG overflow, removal of
  the current section's last ticking population, enabling later and earlier
  sections during callbacks, and subsequent individual edits.
* Native-held/native-unheld assertions passed. Native and Java witnesses
  each emitted 450,836 identical UTF-8 bytes, SHA-256:
  `136222898129cdd72194b4b6f54f0fde94b1f8dc8f434f52a973dee238d52893`.

Run `calcite.runtime.StockNativeRandomTickScanTest` with assertions enabled,
compiled main/test classes and their normal resources. The default invocation
checks the pinned native digest. Its `--witness` mode emits the literal
comparison stream. To regenerate the native stream with the pinned compiler,
place `java/tools/native-witnesses/random_tick_scan_witness.calx` in the
native checkout's `src/rig/`, build that module with `calx build --release`,
and run the resulting program. Compare the entire two streams, not just their
lengths.

Scope: stock selected positions and RNG order at the actual Java selector,
not equivalence of every block/fluid/precipitation gameplay callback,
custom-state registration, native shared-region loan lifecycle or live
multiplayer packet traces; the fixture callbacks intentionally make authored
edits. Native per-cell caching and transfer are not implemented by this
witness, and no performance improvement is asserted.
