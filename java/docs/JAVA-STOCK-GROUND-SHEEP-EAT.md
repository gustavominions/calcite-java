# ordinary grounded sheep EatBlock

The existing saved sheep constructor now owns its native body RNG for
the continuous dry grounded idle / EatBlock selector: ambient voice
before the full/reduced AI pass, the one in 500 adult canUse roll, the
20 goal steps (40 ordinary ticks), lower-goal flag exclusion, stop and
wool regrowth. The sheep's existing goal clock, event-10 sequence and
color are retained. Both an ordinary grass block underneath and
noncolliding short grass at its feet are real physical food observations.
The native EAT event's source, pre-travel position, absent block state,
and already-asked chunk reads are retained. Mob griefing changes only
the pre-existing grazing edit owner, with the existing update flags;
the wool comes back and EAT is posted even with griefing disabled.

This admitted source is restricted to ordinary persistent adult,
unmodified healthy grounded sheep with no horizontal motion and an
actual seeded saved constructor, no other active body/kin/player,
complete held neutral geometry, no rain or fluid and the existing
headless/event/receiver guards. No connected-client event or generic
Stroll path search is claimed; any actual possible Stroll roll retires
the exact selector before consuming speculative terrain/RNG. No
unknown plant, lamb growth, custom entity, listener, or admission
expansion; the existing generic sheep logic remains for those cases.

## native physical witness

`java/tools/reference/stock_ground_sheep_eat_fixture.calx` uses actual
Calx Mob.loaded, Seeds.take and Entities.tick_next. Twelve routes
(three actual constructor IDs: odd/even; normal/silent, below-grass
with griefing on/off, whole short-grass, dry no-food; one cold reload
profile). 432 source rows, SHA-256 `68e5c3e77329ccfeb0dd17563ef9ed92e6cca4e54479473e52afd3708a88041c`.

The Java test installs each food in physically saved FULL terrain, runs
both already admitted seed-owner routes and flushes/opens the actual
entity and terrain Anvil each turn. **818 accepted exact physical
frames**, 18 actual EAT posts/wool regrowths, 12 actual terrain edits
and six unchanged-food regrowths; six audible native ambient sounds,
three cold histories in each constructor route. Compare raw f64
feet/motion/fall, f32 rotation/head, body RNG, no-action, running/timer,
event-10 sequence, color/wool, source events, exact soil and plant
state and final physical cold rows. Four actual potential Stroll
boundaries retire the receipt without invented EAT or terrain edits,
and do not restart a partially known history.
