# Stock resident web / young berry inside contact

In Calx 0a957126, `world/mob.calx:inside_walk_resolved` calls
`Living.web` and `Living.berry_bush` for bodies inside those blocks.
They invoke `Body.make_stuck`, resetting prior fall before this tick's
downward movement is added by `check_fall_dy`. The next self move
consumes the last assigned multiplier and clears carried delta movement
(`Body.unstuck_move`, before collision).

The active ordinary Java living owner now obtains one ordered contact
receipt from the existing axial walk, with first-contact deduplication
across the legs, the originally requested axes, and its sixteen-step
budget. Web and age-zero sweet berry use the full ordinary body candidate
cell, not only a feet-center contact. Last distinct supported sticky
cell in native visit order wins. The same held full-air row proof can
skip a completely air inside span; uncertain/edited/unheld rows use the
regular reads. The previous climbable feet-center and fluid fall
results remain separate and unchanged.

The fall-reset part is applied to supported active living bodies. The
one-use movement multiplier/cleared carried motion is connected to
dry ordinary **no-gravity** living self movement, where the existing Java
travel's gravity ordering does not conflict with the native
`Living.travel_in_air` post-move integration. Web is (0.25, f32(0.05),
0.25); age-zero berry is (f32(0.8), 0.75, f32(0.8)). The pending stick
can be consumed once where the entity has since left that block. Like
native Body.stuck it is transient, not a new saved field or wire value.

The full gravity/fluid travel branch, powder snow, mature berry hurt,
Weaving, stationary NoAI/dead bodies and unsupported custom effects
remain outside this bounded movement implementation. A walk seeing an
unsupported sticky block cannot issue a partial mixed movement
multiplier. Existing stock nonliving effects are deliberately not
changed (their complete native inside-effect owner is still missing).
This is not whole native movement or chunk-request parity.

## Validation

The source-based vectors compare a body-side contact, directional last
web/young berry, both exact f32-promoted multipliers, empty control,
and mixed mature berry/powder refusal. Six actual stock Anvil scenes
verify two successive web/berry turns, web removed before consumption,
cold saved reload (no retained transient multiplier), unchanged loose
item fall/motion, and ordinary-gravity living fall reset. The older
resident owner fails the first physical web fall (prior 7.5 is retained).

Existing ResidentClimbableFall, 256 motion-order traces, HeldAirRows
(4,096 slot transitions and 1,920 movement comparisons), ResidentWaterFall,
CorpseTravel, FarmlandLanding, GrowthRoom, ZombieHelmet (46 physical
cases), BlazeWater (209 state rows) and MobAlertTarget regressions pass.
No fresh native executable result or performance claim is made.

### Grounded stationary NoAI: positive fall already reset by contact

At Calx `0a957126`, `Mob.stepped_on` → `Mob.inside_walk` →
`Mob.inside_walk_resolved` precedes `Living.check_fall_dy`. NoAI
suppresses self travel, not these phases. A living body resting in web,
berry, or a centered climbable can therefore erase a positive saved fall
*before* the landing code sees it. The stationary body cannot satisfy
the berry lateral-motion damage threshold. A neutral stock cube has no
special step effect.

The real retained-body owner now handles that narrow grounded case.
The entire footprint must rest at integer Y on held stone, dirt, bedrock
or ordinary grass cubes. The normal body/peer, border, wet-state and
held-shell checks still apply; contact blocks in the grounded lane must
have no stock collision box. A contact-only traversal with landing
disabled must itself clear the prior distance. A grounded flag alone,
a ledge or an unsupported surface cannot turn a positive fall into zero.
Air-only positive landings, damage/sounds/callbacks, custom support,
moving bodies and zero-prior grounded movement are outside this change.

`ResidentNoAiStillContactTest` adds 42 stock contact scenes (seven species;
web, four berry ages and a vine; four neutral supports across the matrix),
42 physical entity Anvil reopens after contact removal and eight refusal
controls. The expected reset follows the cited native order; this does
not add a fresh native binary recording or imply broad movement parity.
