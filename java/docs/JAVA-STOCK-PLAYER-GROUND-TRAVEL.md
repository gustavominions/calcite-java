# ordinary held player horizontal and stone-floor travel

Calx source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler ff3db0fa: `Network.player_own_tick`, `player_travel_and_steps`,
`do_tick`, `client_move`, `play_steps`, `Living.travel_in_air`,
`move_self`, `emit`, `player_step`, `step_on_block_fast`,
`Body.collide_move` and `post_chunk_reads`.

This extends the existing player body loan and actual temporary
ticket/local-view publication, not the client acceptance path. Its
physical source is one held, ordinary standing stock player and either
a completely dry clear air XYZ sweep or an actual neutral stone floor
with clear air above. No generic friction/material/shape assumption,
ground-to-air jump, wall, fluid, mixed client/server leg, equipment,
custom attributes, observer, other body, managed owner, or unheld read
is admitted. The existing owner checks all these facts and the stable
same-column FULL stamp.

* The native player's coupled horizontal tiny-motion snap, vertical
  snap, and zero-input move_relative precede the existing real collider.
  Client-owned collision retains old support/vertical flags on zero Y.
  A requested negative Y into the held stone receives the native
  restitution and the stock f32 ground factor (.6F followed by .91F);
  air has the one ordinary .91F factor. The f64 gravity/f32 vertical
  drag order is unchanged. Actual resolved support is retained even
  though do_tick returns the authoritative player feet.
* The real continuous body retains its f32 move/fly distance and
  next_step from native Living.emit's **resolved displacement**, not
  retconned positions. An airborne standing block produces no STEP;
  the meter nevertheless accumulates. A later ordinary stone STEP is
  due only when this real meter crosses its threshold. The previously
  accepted vertical air subset still works without the step meter.
* The existing client packet collision path does not implement the
  native complete emission owner. A simulated nonzero packet or due
  unknown threshold retires this witness, including before a possible
  later placement rejection. Unsupported prior loaded turns and
  noninitial teleports also retire it rather than inventing transients.
  Packet validation, acceptance, counters, correction, authentication
  and teleport authority remain unchanged.
* The source accepts the native event's FULL getChunkNow walk
  (x then z, 16-block radius) only when all its physical entity/block
  receiver holders are complete and empty. It re-reads the actual
  source column for the post-event speed/step read, publishes the
  temporary view, then produces the actual positional
  minecraft:block.stone.step packet in PLAYERS, volume .15F and pitch
  1F. The existing shared level seed is consumed once even though the
  sole admitted player is excluded. Empty listener dispatch means no
  guessed sensor/warden effects. No source without its actual sound
  owner is allowed to finish a due step. The existing inside plan and
  snap follow, with the native player-owned fall unchanged.

All physical shell samples use the already obtained same-column body
rather than repeated editable lookup or temporary block-position
allocation; the source validates its publication before accepting the
read receipt. A retired horizontal/ground meter refuses before reading
the shell. No speed or whole-server playability claim is made.

## native and physical checks

`java/tools/reference/stock_player_ground_travel.calx` runs the actual
Living.player_body, Attributes.of_type, travel, final_moves,
step_on_block_fast, inside_told and check_fall_along. It uses the
native source's client-owned position snap and level sound-seed
sequence on 8 signed XYZ profiles, two signed columns and seven
continuous turns per body, with real native STEP event/slot ordering.
The 112 native rows SHA-256 are
`b53027b9229e5cc4b7049c8618710b7dc3157833ef9c1809bfbdc91e94dfedd0`.
All rows are compared by raw position/motion/fall bits, support, flags,
step sound name/source/volume/pitch/position/seed and native cache
slot and pending-ticket order.

StockPlayerGroundTravelTest uses real held generated Anvil terrain,
the original ticketed player owner and body collision engine, actual
local-view updates (192 moved/snap publications), 4 real positional
self-excluded stone STEP packets, and 112 UNKNOWN tickets physically
issued/expired. All 112 source motion/fall/ground results are written to
real named-root player files and cold re-read by the stock motion
source; terrain bytes and actual load count are unchanged. This is the
cold source before the ordinary join teleport, not a full authenticated
client lifecycle test. A real accepted nonzero client position retires
its old unknown meter without changing acceptance. A missing sound
owner refuses a due STEP without any new motion or read receipts.

Twelve focused suites passed: StockPlayerGroundTravelTest,
StockPlayerAirTravelTest (72 native prior frames, 9 refusal/interruption
controls), rain (96), powder (422), thaw (888), fall-on-way (56 actual
accepted phases), stuck move (192 proposals, 184 accepted/8 rejected),
LivePlayerFallAdvancementTest, PlayerPortalTravelTest,
AuthoritativeMovementTest, PlayMotionBindingTest and BodyKinematicsTest.
The final shorter same-holder proof was independently replayed against
both native player-travel fixtures byte for byte.
