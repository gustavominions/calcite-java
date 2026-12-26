# Source-less stock precipitation cauldron vibration

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/world/precipitation.calx` handle and handles. An actual empty
cauldron rain/snow fill sets the new matching level 1 state with
UPDATE_ALL (3), then posts source-less BLOCK_CHANGE with no block
state. A matching non-full layered cauldron increments its level,
then posts with the fuller state. Both use exactly one native
f32 draw: <0.05 rain or <0.1 snow; no change/post on failed chance,
full or mismatched layered cauldron. Native event frequency11,
notification radius16 and ordinary listener radius8.

The existing real Java stock climate/precipitation owner now has
a specific successful weather-fill callback. Only empty→water or
powder-snow level1, or matching level1→2/2→3 transitions can use the
internal durable source receipt. This preserves the real weather,
biome, random and flags3 paths, and retains the source-less callback
after physical source publication for a normal pending-save retry.
A refused physical source write does not emit a candidate, and a
successful retry of the pending edit does not re-roll weather.
No player, bucket, command or arbitrary event-source interface.

A cauldron's stock type is not in the pinned dampens_vibrations tag.
Both native state-context cases therefore use the existing bounded
stock vanilla-only non-replay source-less event gate, exact canonical
ordinary sensor and same-column receiver, radius16 FULL/block-ticking
dispatch columns with no wool, no other sculk recipient, no adjacent
resonance, no arbitrary attribution. The source state must still
equal the verified filled state. The normal receiver owner handles
selection only after the source tick, movement and active phase.

Validation:

* `tools/reference/reproduce-stock-precipitation-cauldron.sh` extracts
  the actual native empty/layered branches and native threshold body,
  using the seven cauldron states and a trace-only level/draw owner.
  Native trace verifies one chance draw for each weather/cauldron,
  changed-only post, absent context for empty and exact new context for
  layered. Java `StockPrecipitationVibrationTest --reference` matches
  58 rows: 49 source transitions, 1 event/radius row and 8 exact f32
  thresholds (zero, below, equal and above for rain/snow), SHA-256
  `cf8954e4c9d3f74a3481a4fb94e3b29755f345f4f7496d4ec4ff16f63c7cc0a6`.
  This is extracted native control/scalar proof, not a native world
  storage replay.
* `stock_note_vibration_tags.py` checks the actual pinned official
  local server bundle and inner JAR, stock BLOCK_CHANGE membership
  and recursively expanded dampens_vibrations exclusion of all three
  cauldron types; same sixteen exact occluding wool IDs. No network.
* `StockPrecipitationVibrationTest` requires the pinned
  CALCITE_TEST_JIGSAW_BUNDLE and reads verified stock plains/snowy
  plains climates. Four actual held/physical Anvil fixtures, rain
  and snow × empty and layered. Dry, equality threshold, full and
  mismatched fills leave receiver untouched with correct chance
  draws. Each first real fill is deliberately refused by physical
  storage; disk retains old source and empty listener, no source
  publication, particle or level draw. Two actual pending flushes
  commit exactly one source update and after-publication selected
  event, without a second weather draw. Same-tick receiver does not
  consume selection. On actual cold reopen, selection and reload
  yield two source-format particles per fixture, frequency11,
  power12, one registered dry sound body/draw and physical active30
  queue. Eight identical source-format particle bodies and four
  registered sound bodies overall. The existing 18-case ordinary/
  calibrated/powered-source held vibration suite remains green, as does
  StockPrecipitationOwnerTest with actual stock world weather, dry
  freezing, wet cauldron, first snow layer/accumulation rule and
  physical reopen.

No general weather-event dispatcher, manual filling, dripstone,
water contents sound reconstruction, multiple/cross-column receiver,
calibration, wool-ray, custom pack, source attribution, or whole-server
parity. No performance claim.
