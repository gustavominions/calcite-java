# Source-water fluid tick douses a lit stock candle

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/world/flowing.calx` place_liquid: no placement into fixed/already
waterlogged state or from non-source/non-water. A lit candle receiving
source water is set wet/unlit with flags11, then emits
block.candle.extinguish at 1/1 and source-less BLOCK_CHANGE at its
center, no state context, then schedules the water fluid.
The existing flow solver can produce source water from two neighboring
water sources over a solid support. Ordinary event frequency11,
post/listener radii16/8; actual pinned stock dampens_vibrations tag
contains no stock candle.

The actual scheduled-flow path has a specialized source-candle hook.
The default FlowingFluid.World implementation retains its previous
ordinary primitive sequence for all other worlds. Only the existing
vanilla-only non-replay stock vibration binding installs the live
override: exactly a stock lit dry candle -> same count/type wet
unlit transition, verified against its held current state, with a
separate typed source receipt carrying flags11. The receipt retains
the registered extinguish sound, bounded source-less post, and target
water schedule after successful block publication, including pending
physical-save retry. This stock branch no longer uses its old
duplicate block-changed publication surrogate for the native game
event. It does not change campfire, unlit candle, other liquid
container, bucket/player or other world behavior.

Same sole ordinary canonical receiver in the source's own FULL
block-ticking column with no wool in any source-dispatch section,
no other stock sculk recipient or adjacent resonance, strict native
selector rules and existing saved receiver movement/arrival.
No arbitrary event/receiver or actor attribution API.

Validation:

* `tools/reference/reproduce-stock-source-candle-douse.sh` extracts the
  entire native place_liquid branch unchanged into a trace-only stock
  candle facts/level fixture. Uses all 17 actual pinned registry
  candle names, counts1..4, lit/dry/wet and source/non-source
  compositions. Checks native exact set11→sound→BLOCK_CHANGE→water
  with unchanged count, ordinary unlit set3/water, already-wet and
  non-source refusal. Java StockSourceCandleVibrationTest --reference
  matches 273 rows (272 stock type/count/lit/wet candidate decisions and
  one native event/radii row) byte-for-byte, SHA-256
  `e63a50c403a3a990e4c65e92cbc6e91b7493da0263a90f2950675d91a7e59ac7`.
  The native trace is not itself an actual native world save or flow
  replay. The verified local bundle tag check excludes all candles
  from dampens_vibrations.
* StockSourceCandleVibrationTest requires the verified stock
  CALCITE_TEST_FEATURE_FACTS. Three actual ticketed held-body and
  physical Anvil fixtures execute a real saved water source's scheduled
  fluid tick through FlowingFluid.tick, not a direct douse method
  call. Two neighboring source waters over solid support douse a
  count-one ordinary candle and count-four red candle; an identical
  one-source geometry refuses without waterlogging/post or target
  water timer. Both source douse physical writes are deliberately
  refused before any publication, sound, source candidate or level
  draw. Pending retry publishes the exact wet/unlit flags11 cell once,
  then one exact registered extinguish body, and only then stores
  the source-less selector. No duplicate block-update surrogate.
  Candidate survives cold reopen; four exact source-format particles,
  frequency11/power12, two exact registered dry sensor clicking
  bodies/draws, source water timer5→3 and sensor active30. Four
  registered sound bodies overall are reproduced by
  stock_source_candle_wire.py from pinned wire/registry IDs and test
  publication seed sequence. No source-water RNG draw for the candle.
* Existing FlowingFluidTest and the four-case actual
  StockPrecipitationVibrationTest both still pass.

Not a general block event or source attribution API, campfire douse,
manual/bucket use, other flowing liquids, full fluid or listener
parity, actor/custom packs, calibrated or unknown recipients,
or wool-ray processing. No whole-server/performance claim.
