# ordinary resistant stock loose-item lava travel

Pinned Calx `0a957126`: native `ItemEntity.tick_moving`,
`tick_after`, `fluid_movement`, `fire_immune` and `Body.land` /
`update_fluids_pushed` (CAL-148, CAL-1523, CAL-3046 / #1785).

The existing ordinary loose-item owner formerly applied one generic lava
sample and horizontal drag, losing the second native current and the
shallow-fluid threshold. For an already admitted canonical one-count
unpatched netherite ingot, netherite block or ancient debris, the actual
stock default `damage_resistant` holder tag must be `minecraft:is_fire`.
These three material defaults were read by the actual pinned native
`ItemCodecs.bind_defaults` and `ItemEntity.fire_immune`. Tools, equipment,
custom components, damaged images, containers and bundles are not
inferred to belong to this exact receipt.

The actual first current comes before ItemEntity's buoyancy/gravity
selection. `lava_depth > (double)0.1F` applies horizontal `(double)0.95F`
and adds `(double)0.0005F` only when the current-adjusted vertical speed
is below `(double)0.06F`; otherwise ordinary gravity applies if enabled.
The exact current uses the real dimension's slow `0.0023333333333333335`
or fast `0.007` impulse and its native low-speed boost. The actual
complete current held neutral move preserves the source drag `0.98F`.
Native `Body.land` halves the accumulated f64 fall after the rounded
vertical displacement, even on ascending or non-descending turns.
`tick_after` applies the second same-dimension current after the drag.
Age and pickup delay remain in the original owner, including normal
expiry, and no private body RNG is consumed by fire-immune material.

Both current reads and the full bounded swept enclosure prove same
column ordinary lava, air or inert surrounding support (no collision),
neutral stock border/body, actual current FULL holder, ordinary headless
receiver/peer state, no rain, no other fluids or unknown blocks, and the
original precise saved constructor. Both pre- and post-move bodies
must remain immersed in the ordinary lava. The receipt retires rather
than guessing an unproved shape, departure, peer, fluid or damage
continuation. Existing generic item behavior, water owner, vulnerable
item damage, ignition and all existing admission, access, pickup,
network, collision and event receiver authority remain unchanged.

## actual native physical proof

`java/tools/reference/stock_item_resistant_lava_fixture.calx` uses real
native `ItemCodecs.bind_defaults`, `ItemEntity.loaded` (with actual
`Seeds.take`), `tick_moving`, `tick_after`, and actual native ordinary
fluid facts and damage tags. Its release x86-64-v3 build uses pinned
compiler `d41d6e119a66983359184bdde464281da7c4debb`. Run the executable
once without arguments to generate the source TSV.

`StockItemResistantLavaOwnerTest` runs 40 actual routes × six turns in
held FULL physical terrain/entity Anvil files. **240/240 native frames
match**, including 28 actual thin-lava `<=0.1F` branches, ordinary
uniform and flowing lava, both actual dimension current scales,
NoGravity, falling and rising turns, eight native age-6000 removals,
20 cold physical constructors (new real ID/seed at turn three), and
unchanged health, fire and stack. Exact raw f64 position, motion and
fall, constructor ID and private body RNG, age/pickup delay, physical
saved fields, actual native damage/sound absence and unchanged held
columns are checked. Three physical control scenarios (vulnerable
stock stack, nearby peer, changed lava enclosure) refuse the new
receipt and retain their existing ordinary generic behavior.

Native TSV SHA-256:
`15018ebe8f8fbf8652784dc196675752a581b0a3726a5f32b08198336c1f551f`.
This is a bounded already-admitted material item source port, not
full fluid/presentation, all item behavior, whole-server client
parity or a performance claim.
