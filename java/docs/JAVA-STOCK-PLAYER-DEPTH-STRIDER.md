# ordinary equipped depth strider

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0fa`, Minecraft 26.4.1. This extends the existing exact
ordinary held player water body and respiratory equipment cut.

The actual native `Network.player_base_hurts` uses the *previous*
detected Respiration helmet, before effects count down. Native
`Attributes.equip` then detects current feet/head stacks before
`body_of` and `Living.travel_in_water`. Depth Strider therefore
uses the *current* detected boots, not the previous boots. A
same-turn install/removal or durability retag retains that exact
distinction. Both modifiers share the actual one-owner equipment
cut, with native old/remove and new/install order (feet, then
head); an unproved or changed inventory cut is refused.

The authenticated pristine enchantment registry supplies the sole
feet slot, `#minecraft:enchantable/foot_armor`, maximum level 3,
and exact stock linear 0.33333334F `water_movement_efficiency`
add-value effect. Only the actual unbroken single stock leather,
copper, chainmail, golden, iron, diamond or netherite boots with
the plain or sole valid Depth Strider component and ordinary
damage are admitted alongside the already-proved respiration
helmet. Real typed stock item-default rows must remain ordinary
armor/toughness/knockback resistance only. No other carried/worn
item, custom modifier, mixed enchantment or equipment effect is
inferred.

The native f32 depth-strider value is halved when the **entering**
body is off the ground. The horizontal drag is interpolated
exactly as `slow + (0.54600006F - slow) * walker`, with ordinary
0.8F or sprint 0.9F. Its native companion swim acceleration
scales the ordinary body's zero server input; there is no new
client acceleration or movement authority. Existing vertical
drag/gravity, current, look-pull, collider, step/swim emission,
fluid-exit clearance and temporary/snap order stay intact in the
flat and partial-water owners. The proved gear/effect cut settles
before borrowing the body, and source/receiver gates are unchanged.
Only the actual oxygen and water-efficiency modifier updates are
projected, not the rest of the armor attributes. Current registered
modifier updates use the existing player/tracked delivery.

## native physical witness

Run `StockPlayerDepthStriderTest emit` with the existing pinned
registry/assets; it exports local `depth-strider.nbt` (SHA-256
`0251ac5720205bd2e3e75a19c823e178a0ed89a788667b9937b02ac9490103ba`)
and `respiration.nbt` (SHA-256
`3ddbfec7b51af9283580881c39c5557314f55452588a7c9c77698823c98c986a`).
These are extracted from the authenticated actual stock registry,
not bundled in the repository. Compile/run
`java/tools/reference/stock_player_depth_strider.calx` alongside
those entries. Its actual native ItemCodecs, Attributes.equip,
PlayerEffects, current/collider/Living travel, inside/step and
packet writer consume the two real definitions. The deliberately
minimal registry fixture projects only these two aquatic
modifiers; separate full item-default armor attribute packet
aggregation and the complete network session are not claimed.
The Java production source also verifies the actual canonical
typed helmet/boot defaults.

20 source scenes × two signed held columns × eight turns yield
320/320 exact native/Java rows, SHA-256
`4d28406b740dde09d72493dbb64a3b86e551b0beacdc0aaa8f08b365da8c1418`.
200 active Depth Strider wet turns (144 entering ground, 56 off
ground), 32 flat and 32 free-water turns, the existing shaped
stone waterlogged slab/stair routes, 22 actual private oxygen
draws, 40 effect-protected eye turns, 20 exact removal notices,
220 changed aquatic packets and 30 initial dry-equipment packets.
30 SWIM sounds, 14 wet STEP, 624 actual temporary/snap views,
70 issued/expired UNKNOWN reads and 320 physically cold player
files retain actual motion, oxygen and equipment, not transient
modifier state. All seven boot materials/levels 1–3 and actual
same-turn install/replacement/removal/durability retag are
represented. Three Java-only actual unsupported equipment
controls (level 4, broken and Frost Walker) do not acquire the
new body or modifier packet. Actual held terrain remains unchanged
and no extra terrain load or client authority change occurs.

Dolphin's grace, mixed gear/effects, unproved loading/respawn or
unsupported current terrain/history, wider equipment projection,
new input, custom attributes/registries and new observer/authority
remain outside this source.
