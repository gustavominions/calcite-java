# ordinary held player respiration equipment

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`, stock 26.4.1 data. Continues the held ordinary
water, drowning and breathing-effect owners.

## source and ownership

The native `Network.player_base_hurts` consults the current
`oxygen_bonus` instance; if positive it consumes one private
legacy random double and retains the current air whenever that
double is at least `1 / (bonus + 1)`. The current eye sample,
sprint particle and splash precede this draw. A breathing effect
takes precedence and consumes no oxygen draw. The actual
`Attributes.equip` runs later, after base air and effects and before
body travel. Installing, removing or retagging a helmet cannot
change that already-running base turn.

The new ordinary `StockPlayerRespiration` owner binds the actual
pristine, authenticated synchronized respiration entry, verifies
its stock registry ID, sole head slot, vanilla head-armor tag,
maximum level 3 and exact linear `oxygen_bonus` add-value effect.
It reads the actual inventory's head slot and the typed
helmet defaults/components. Only unbroken ordinary leather,
copper, chainmail, golden, iron, diamond and netherite helmets with
a sole stock Respiration level 1–3 (or the plain equivalent) and
ordinary durability are admitted. Other slots and carried items
are empty. The actual current material defaults must have only
the ordinary non-motion armor, toughness and knockback resistance
rows; no replacement modifier or unrelated enchantment is
inferred. The cache keys on the immutable actual stack. Effective
durability/enchantment and item identity distinguish true
equipment replacement from cold NBT component ordering.

A completed supported body owns the last detected helmet, not
the next inventory value. On the possible -19 air boundary only,
a local copy of the exact current cursor predicts the draw after
the same particle/splash prefix so the full source receipt can
prepare the necessary damage/read gate without touching the live
RNG. After the actual held FULL/read/collider proof is accepted,
the live cursor draws once, verifies that boundary decision, and
commits either air retention or the existing ordinary nonlethal
drown owner. Effect countdown/food retain their prior source
order. Equipment is settled at the base/loan boundary; the
registered oxygen-only update is sent through the actual existing
owner/tracked packet path after travel. Same-value real durability
retags re-install that native modifier and produce the update.
Other ordinary armor calculations and packet presentation are
not replaced in this revision. Drown still bypasses armor and
does not wear a helmet with only Respiration.

The private random cursor and previously detected modifier are
transient, not stored as fictitious NBT. Real helmet components
and oxygen/vital values persist through the existing player files.
Unsupported source/terrain/equipment or unknown history retires
this new gear continuation. No new client input, movement
acceptance, authorization, network capability, arbitrary item
admission, observer callback, effect/attribute or lethal source
is added. Mixed enchantments, custom/other/broken equipment,
unproved loading/respawn history, and broader gear/attribute
tracker lifecycle remain outside the exact source.

## independent reference

`StockPlayerRespirationTest emit` exports the actual pristine
`minecraft:respiration` network NBT to `respiration.nbt`
(SHA-256 `3ddbfec7b51af9283580881c39c5557314f55452588a7c9c77698823c98c986a`)
from the existing pinned local registry export. It is not
bundled. Run `java/tools/reference/stock_player_respiration.calx`
with that file alongside the binary. The native fixture binds the
real respiration definition into native ItemCodecs, uses actual
native `Attributes.equip` (prior worn head versus current stack),
native private LegacyRandom, PlayerEffects, Living travel,
collision/current/inside/food, damage and packet writer. That
minimal synchronized-registry fixture resolves the breathing
enchantment, not the complete item defaults for separate armor
and toughness packet aggregation; its gear packet column and
the new Java packet source are explicitly the oxygen modifier
projection only. The Java production counterpart independently
checks real typed stock helmet defaults. This is not a full
native network session or an all-gear attribute packet claim.

Seven actual stock materials at two signed held columns, with a
dry equip anchor followed by 350 wet and six dry turns per profile,
produce 4,984 native/Java rows identical byte for byte (SHA-256
`4abc1ff0a1c5ff50250a80db8da5c94f998e5c82d46a02531c95e359358779bb`).
295 chance draws, 192 retained air, eight retained -19
boundaries, ten effect-protected turns, four effect removals,
16 later full actual drowning hits, 56 oxygen attribute updates
plus 14 initial dry equip updates, 168 physically cold player
saves, 4,544 actual temporary/snap views and 70 issued/expired
UNKNOWN tickets. Every post-first-splash turn checks the actual
private cursor against exactly zero or one native double draw.
Four Java-only real unsupported gear controls (level 4, turtle
helmet, broken helmet, other carried item) refuse the newly
claimed body and do not emit the oxygen packet. Physical terrain,
client authority counters and actual helmet durability remain
unchanged except the deliberate existing inventory-owner retag.
No whole-server/official-client parity is asserted.
