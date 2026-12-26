# Source-water fluid tick douses a lit stock campfire

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/world/flowing.calx` place_liquid: a lit normal or soul campfire
receiving source water sounds entity.generic.extinguish_fire at
volume/pitch 1/1, then posts source-less BLOCK_CHANGE from the
center/no state, then sets wet and unlit with UPDATE_ALL(3) and
schedules the water. Unlit source waterlogging has no douse
sound/event; already wet or non-source water refuses. Same native
frequency11 and source/ordinary listener radii16/8.

The real scheduled flow path has a separate source-water campfire
hook; the default FlowingFluid.World behavior retains its previous
primitive sound/event surrogate/set/water sequence. Only the stock
vanilla-only non-replay binding installs the live owner. The exact
lit dry→wet unlit transition retains facing and signal_fire and
requires one existing held campfire block entity at that position;
missing/duplicate/ambiguous rows are not admitted. No manual bucket
or player source path.

The native private source-less event is checked against the old
held source and existing sole ordinary sensor in the source's own
column, FULL block-ticking dispatch area/no wool, no other sculk
receiver/resonator, canonical selector/inactive checks. Candidate
and campfire state share the existing same-column durable
replacement, without editing Items or cooking data. As with the
trapdoor/door receipts, native sound precedes its private selector
mutation but Java stages the private candidate with the source
column before emitting feedback, so failed writes do not sound,
consume level RNG, emit particles, or leave a split source/receiver
save. Registered sound remains before the outward flags3 source
publication and any receiver processing; target water scheduling
remains after publication. No separate duplicate block update
surrogate or new arbitrary event interface.

Validation:

* `tools/reference/reproduce-stock-source-campfire-douse.sh` extracts
  the entire native place_liquid body unchanged into a trace-only
  campfire facts/level seam using the two actual pinned names, four
  facings, signal_fire, lit and wet combinations. It checks
  sound→BLOCK_CHANGE→flags3→water, unlit source only set3/water,
  already-wet and non-source refusal, retained facing/signal.
  Java StockSourceCampfireVibrationTest --reference matches all
  65 rows (64 type/facing/signal/lit/wet candidate decisions and
  one exact native freq/radii) byte-for-byte, SHA-256
  `2229a336a8ce162596324b01f77098944a2c66494d835c500e6a62144b7b1b6b`.
  Native trace-only seam is not a native world's save/flow replay.
* StockSourceCampfireVibrationTest with verified
  CALCITE_TEST_FEATURE_FACTS runs three actual held/physical scheduled
  source-water fixtures. Two adjacent source waters over solid
  support douse normal and soul campfires holding real saved raw
  beef and cooking totals, with zero cooking progress; one-source
  ordinary flow cannot waterlog or post to an empty soul campfire.
  Both lit source physical writes deliberately fail before the
  combined terrain/private-selector receipt, leaving campfire
  state, item, totals, selector unchanged, no draw/particles and
  no outward source update/sound. The actual pending retry saves
  both together, preserves the exact raw campfire block entity
  through publication and cold reopen, emits one registered
  extinguish sound before flags3 publication, and one water
  timer5→3. On receiver cold reopen frequency11, power12, active30;
  four exact native-format particles and four registered sound
  bodies overall (two extinguish and two dry sensor draws).
  Sound goldens reproduced by stock_source_campfire_wire.py from
  pinned packet/registry layout and fixture publication seed sequence.
* Existing StockSourceCandleVibrationTest and FlowingFluidTest
  both still pass.

No campfire player/bucket use, generic source attribution, additional
liquid emitters, dynamic/unknown recipient, cross-column routing,
calibration, wool ray or full world/flow/replay parity. No performance
claim.
