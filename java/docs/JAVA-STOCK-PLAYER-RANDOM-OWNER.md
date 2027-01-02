# Ordinary stock player private random lifetime

Source pin: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0fa`.

The real `Ready.spawn` commit already takes an entity seed from the
owner's constructor drawer and consumes two longs for the unused
constructor UUID and one float for the initial yaw. Previously its Java
cursor was discarded. The committed placement now carries the remaining
full Legacy state to the same admitted ordinary stock player, whose
world-owner private cursor backs its existing stock consumable, totem,
gliding and orb-mending sources. The recorded/replayed and other
non-stock constructor owners are not substituted by this path.

Native `read_status` followed by `Ready.spawn` draws a new `XpSeed` from
that cursor only for a player whose saved data is actually read and whose
seed is zero. A genuinely new player stays at zero, and a nonzero saved
seed draws nothing. The existing vitals NBT writer persists the native
`XpSeed`, not the raw private LCG or cached Gaussian. A cold placement
takes its own next constructor seed instead of restoring an invented
random field.

The current player keeps one private cursor across its temporary body
and view publications and ordinary realm/registry continuity. Actual
held dry `body_of` / `body_back` now acquire and return the private
cursor under the existing source's turn. Other callers cannot draw
while the body holds it; a rejected candidate returns the original
cursor, and the successful body's cursor is returned before
`moved_from` / STEP/inside callbacks. The dry body allocates no duplicate
Legacy generator, because these admitted travel/step effects consume
no body random. Level sound seeds remain distinct.

At a successful actual player replacement, the native `respawned` cut
takes one more ID and seed from the current shared constructor drawer
for the new body's constructor, retaining the old public player ID.
The factory now reserves that real constructor, and the existing
respawn commit replaces the private cursor before publication. If that
drawer cannot supply a precise receipt, the dead player's cursor is
retired rather than seeded from a guessed value. The XP seed survives
both native keep and drop respawn policies.

An existing legacy approximate player drop/knockback or unrepresented
movement emission does not certify exact future native body RNG history.
These calls retain the actual player stream but invalidate its precision
marker; a subsequent exact body owner must still prove its full source
cut. Sound packet seeds on the witnessed level publication owner do not
consume the private cursor. This continuation does not implement new
fluid, swimming, movement, client admission, network or authentication
behavior and does not claim all native RNG consumers are ported.

## Validation

- The native fixture `java/tools/reference/stock_player_random_owner.calx`
  uses actual `Seeds`, `IdBlock`, `LegacyRandom`, `read_status` and
  `write_status` with the native constructor and private bounded choice
  order. 24 Java/native lifecycle rows agree byte for byte, including 72
  join/replacement/cold constructor cuts, constructor yaw, XP seed,
  raw cursor, subsequent choice/draw and exact shared drawer state.
  The Java side invokes the existing actual stock mending repair path
  (24 repaired inventories), writes and cold-reopens the actual native
  XP seed field and checks foreign/retired/aborted body cursor guards.
- Native/Java SHA-256:
  `3640c0eb159b47e0c026c93f7af1b2c3b9f70d1594433c4c83453e4794062efc`.
- The ordinary factory's actual shared constructor test checks the
  post-join cursor and the extra replacement seed at its current clock,
  with the recorded/replay owner refusing that additional source.
- The existing real encrypted local TCP keep-inventory fixture checks
  all four death/respawn policies, and a second actually admitted player
  whose cold `XpSeed` must be exactly the draw from its actual committed
  constructor receipt (no private random NBT).
- 144 actual dry mixed-floor body turns additionally check private
  cursor identity before temporary/snap view and after positive level
  step output. All prior 112 ground and 72 vertical native rows still
  compare exactly. Earlier 448 mending, 80 consumption, 64 totem damage
  and placement regressions pass.

This is a stock player constructor/body cursor and native persisted
enchantment-seed milestone, not whole-server or all-actor RNG parity.
