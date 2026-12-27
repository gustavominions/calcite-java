# Native saved loose-item closest-space (ordinary stock production)

`world/item_entity.calx::made/read/load_onto` consumes `Body.made`'s UUID
(two longs), a bob offset float and a spin float before overlaying the saved
UUID, position, motion and rotation. It does **not** take `ItemEntity.new`'s
fresh motion draws. `ItemEntity.tick_moving` then subtracts gravity (unless
NoGravity), sets `no_physics` for a colliding body and calls
`world/body.calx::closest_space`. N/S/W/E/UP is the precise tie order;
all blocked defaults to UP. The chosen signed f32 `nextFloat()*.2F+.1F`
replaces its axis; the other two multiply by .75. No-physics movement adds
the delta directly without landing or changing the pending fall distance;
all three airborne velocities then multiply by f64(.98f32).

The ordinary vanilla-only OnlineWorldFactory constructor lane now owns the
real private item RNG for the already-supported canonical physical saved
root that actually overlaps one of stone, dirt, bedrock or nonsnowy grass.
It takes the existing one-shot receipt, not an extra counter draw. The
admission only allows an ordinary count-one, unpatched saved stack with
exact required body fields, healthy finite motion/canonical angles, no
custom/rider/owner/thrower/hazard data. The body must be airborne. Ordinary
air items and malformed/noncanonical saved roots retain their legacy path.

At every escape the *actual current* held collision owner proves the whole
local dry neutral shell with the same existing FULL/admitted-resident
boundary. The shell includes both the five side queries and the largest
possible .3F pushed endpoint; no new terrain acquisition or ticket, no
registered player, pending edits, border collision, opaque nearby root,
other live mob/projectile/orb effect, or nearby loose-item merge is allowed.
The previous exact fixture `LiveItemPhysics.itemEscape` supplies the real
collider result and only then draws. If the current body is no longer in a
supported collision, enters an unproved history or receives an external
push/merge, this private receipt is irreversibly retired **for that live
instance** before consuming another draw. The ordinary prior motion path
then remains in place. A new *physical cold admission* takes a fresh
constructor receipt, not a guessed continuation. This deliberately does
not implement general item hazard/splash/burn random state, arbitrary
shapes, live-player/peer interaction, fresh drops, cross-world transfer,
replay or custom-data activation.

`OnlineSavedItemEscapeTest` exercises the actual production factory with
pinned official stock assets and real terrain/entity Anvil files. Nine
ordered saved rows admit once; six neutral buried trajectories cover
N/S/W/E/UP/tie/all-blocked, gravity and NoGravity. The fixture observes 15
exact position/drag/private-stream turns including a new cold constructor
and a subsequent physical escape, saved age/delay/fall, saved yaw, exact
18 shared constructor reservations over the first and cold admissions,
and unchanged shared source during every turn. Random continuation is
independently reconstructed using `java.util.Random`. Nearby water retires
the private receipt, noncanonical and ordinary air rows remain legacy,
and a fresh physical drop remains unseeded by this lane. The actual
recording factory remains unseeded. The baseline factory fails at the
very first saved item's expected body receipt (`Optional.empty`).

The existing `ResidentItemEscapeTest` and `ItemBodyRandomTest` still pass:
8 actual held escape cases and one missing-column no-draw guard; 4096
historical native constructor vectors, with the two existing exact 31,241
byte NBT hashes. The new production fixture is source-derived; it does not
claim a fresh native full-server run or all private entity random streams.
