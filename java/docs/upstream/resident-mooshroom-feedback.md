# Actual stock mooshroom flower and stew feedback

Pin: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

The existing ordinary MushroomCow interaction already chose the correct
17 stock flower effects and reserved its ordinary or single-effect stock
stew inventory result. It did not send the native flower particles, and
used an entity-attached PLAYERS sound at volume 1 instead of the native
positional NEUTRAL sound at volume 2. Its acting player was excluded
from the generic legacy feedback route. A silent cow still emitted
sound and the bowl preview allocated a sound seed before an exchange.

Port `world/mob.calx` MushroomCow's ordinary flower/filled-bowl
feedback and `world/living.calx` Living.play's Silent guard. Native
`server/network.calx` sends the flower's particles before its sounds:
four white/full EFFECT particles on an accepted first feeding, two
SMOKE where it is already full, centered half the actual body's height
above its feet. The packet has spread (.5,0,.5), speeds (0,.2,0), mode
ALTERNATIVE_WITH_SPEED, and both flags false. The sound is positional
at the actual feet, NEUTRAL, volume 2 pitch 1 for eating, volume 1 pitch
1 for regular or suspicious milking. Silent bodies still interact and
emit flower particles, without allocating a sound seed.

Only the existing verified living grown mooshroom owner supplies the
actual feedback receipt. The existing held-item observation, inventory
exchange and cohort resident interaction authorization remain intact.
The ordinary production stock level's sound-seed owner is used when
bound; detached fixtures retain the existing local fallback. A prepared
bowl projection has no sound seed or effect-clearing side effects until
the actual exchange commits. The native audience is the strict
32-block particle radius from the actual particle position to the
viewer's block center (removed viewer excluded), and strict
volume-dependent positional sound radius (32 or 16 from actual feet).
The existing cohort action receiver sends each mooshroom effect to the
acting player as well as the eligible same-dimension peers in the
native particle-then-sound order. Other resident sounds retain their
previous actor exclusion and radius. This is not a generic level event
or new interaction dispatcher.

The native reproduction extracts the actual ordinary mooshroom
interaction, Living.play, stock flower table, level particle parameters,
and native hear audience calculation, representing the bowl's map
writes as observed item/effect fields. The Java fixture uses an actual
held stock level and ItemEntityAnvil owner, the existing PreparedWorldPlay
flower inventory helper and StockPlayInventoryOwner filled-bowl plans.
88 native interaction rows, 91 actual packet bodies decoded field by
field, 8 audience boundaries applied to actual packet receipts for both
actor and peer, and 22 physical reopens cover every stock flower,
duplicate/full, silent, red, baby, dead, non-flower, creative/survival,
both hands, suspicious then ordinary bowl, and no preview sound draw.
The old physical owner emits FromEntity(PLAYERS, volume 1) on the
first feeding, failing the native positional sound check.

No new authority, plugin admission, shearing/other species, arbitrary
saved multi-effect stew, generic network event or replay capability is
claimed. The packet receipt and actual inventory/entity owners are
tested; this is not a new official-client multiplayer proof.
