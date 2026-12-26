# Default adult zombie and NoAI corpse dry carry

Native reference Calx `0a957126`, CAL-3051/#1785.
`src/world/mob.calx:tick_thinking_after_fox` calls
`living.ai_start_as(immobile, not client_moves(controller))` before
combining its result with the NoAI gate. For an ordinary dying body
without controller that still snaps each component below 0.003;
its `tick_rest` later disables travel when NoAI is set.
No movement, move_relative, gravity, collision-ground rewrite,
or f32 drag follows that snap. The dead body's `inside_walk`
still runs `check_fall_dy` with no living inside contacts.

Implement that narrow stationary case on the real resident owner:
for dry, unmodified adult supported corpse bodies, using the same
held/opaque-free, separated, stock-air or neutral-floor witness,
retain the snapped delta and existing position and grounded state.
Do not take the result of a synthetic zero-request collision as
the ground state of a body that did not travel. Grounded positive
pending fall still requires the missing fallOn presentation branch
and is refused; dry airborne fall distance remains as saved.

The existing dry active corpse carry also admits an unmodified
adult zombie. The native entity attribute tables for zombie ID
156 pin the same movement factors (air-drag/friction modifiers
1, bounciness and movement efficiency 0, gravity .08; attribute
IDs 0, 17, 9, 25, 18 respectively), and the native
`burn_undead` returns before checking daylight or drawing RNG
when the mob isn't alive. Dying ordinary zombie is immobile,
not necessarily NoAI, so the existing no-input dry carry formula
applies with the same equipment/effects/attributes/body and
terrain exclusions. Baby zombies, chicken flutter, blaze hover,
controlled/ridden, fluid, special step/positive fall effects,
unproven shapes and peer pushing remain outside the receipt.
The last death turn still removes without motion.

`ResidentAirborneCorpseTest` adds three adult zombie routes
(nine movement turns), four stationary NoAI routes (thirteen
turns), two cold reopens, and an adult/baby refusal with the
grounded positive-fall NoAI control. The live and physical entity
Anvil state covers exact signed snap boundaries, retained
airborne delta, grounded state, NoGravity, fall distance, health,
death age and RNG without draws. The previous Java owner freezes
the first adult zombie at X=8.5 instead of 8.9, and the standalone
NoAI control fails to snap 0.0029 to zero.

The positive-fall dust, order-sensitive sounds/hurt and
source-attributed HIT_GROUND presentation remain explicitly
out of scope; the current local game-event hook does not carry
the complete native source record. This is a bounded
source-derived Java movement/fall state receipt, not a fresh
native executable, AI, full multiplayer or performance claim.
