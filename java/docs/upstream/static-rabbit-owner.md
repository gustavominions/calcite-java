# ordinary saved static rabbit

Pinned Calx 0a957126 `world/mob.calx`: Rabbit's constructor
draws its idle animation timeout with bound 40 after the ordinary
body and turn draws (CAL-201). Native `Rabbit.readAdditionalSaveData`
sets the explicit RabbitType 0..5 and MoreCarrotTicks; the non-evil
variant does not acquire killer goals/modifiers. NoAI skips
rabbit_step, retaining the carrot clock. The ordinary living
ambient and ageable clocks still run. Adult dimensions .49F/.6F/.59F,
baby .24F/.4F/.39F; on the proved baby-to-adult cut native
settle_growth preserves the old center, lowering its feet by half
the widened f32 height difference.

The Java owner admits only an explicitly seeded, single, ordinary
non-evil saved root with canonical NoAI, NoGravity, Silent,
Invulnerable and PersistenceRequired, neutral stationary dry air,
ordinary age/timer fields, no equipment/effects/other body or player.
It retains the native constructor/ambient draw order and age/cold
fields, rechecking the dry adult shape on growth and withdrawing the
last saved record when the held proof is lost. Pairing uses the
actual non-default rabbit metadata slots with variant INT at 18;
the age change emits its existing slot-16 transition. No generic
rabbit type/constructor, natural spawning, command admission,
player target, foreign-region or plugin authority is enabled. Active
hop/goal, hostile 99, rider, damage, water, moving/ground, other
profiles and whole rabbit gameplay remain outside.

## Evidence

`java/tools/reference/stock_static_rabbit_fixture.calx` runs the actual
pinned native Mob.loaded, Entities.tick_next and Entities.saved with
native stock facts and a neutral held air body adapter. 162 exact
frames, six variants and three initial ages (-3/0/+3), 18 warm and
18 cold loaded lifetimes, all raw body RNG, position/motion, health,
width/height/eyes, exact packed non-default metadata, RabbitType
and MoreCarrotTicks. Native SHA256
`e863609ef078cd2bf0a072c1364ff10f02db5dd8a22c5a8cd31c156d3d79b428`.

`StockStaticRabbitOwnerTest` uses the actual Java saved-root
constructor reservations, held stock collision owner and physical
entity Anvil records, reopens the same saved root and verifies the
native fields, bytes and RNG on all 162 frames. Nine controls
(99, unknown variant, AI, gravity, motion, passenger, damage, wet
terrain, and live wet withdrawal) preserve the prior source. It
does not claim active rabbit AI, arbitrary saved NBT, client, entity
combat or whole-server parity.
