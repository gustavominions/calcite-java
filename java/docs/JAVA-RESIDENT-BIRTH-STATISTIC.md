# ordinary stock ANIMALS_BRED statistic

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world.mob::breed`, `server.network::{bred,playing_slot_of,bred_animals,bred_for}`.
The native level gets each parent's saved LoveCause. It selects the
first parent's cause if that UUID identifies a playing, nonremoved
player anywhere on the server; otherwise the partner's available
cause. Alive, spectator and same-dimension tests are not added.
`bred_for` first awards one `animals_bred` custom statistic, then
handles criteria independently.

The existing Java ordinary resident birth owner now emits a narrow
receipt for its successful admitted child, with those two saved
causes. No receipt is made for a rejected birth or two absent causes.
The existing ordinary non-recording cohort binds this receipt to its
actual stock dimensions, then finds a currently verified, active
Play, entity-in-level peer with that identity. It uses the existing
player inventory/stat owner to grant one custom statistic. A preferred
player who is playing but lacks a stats owner is not a reason to
credit a different player. No remote UUID/path write, offline award,
permission expansion, new plugin listener or advancement reward is
introduced. Existing recording/replay paths stay unchanged until
their native stat event order is separately proved.

The tiny Calx reference extracts native `playing_slot_of`, the
cause selection in `bred`, and the `animals_bred` award call; fixed
connection/presence observations replace the native network.
`ResidentBirthStatisticTest` exercises 11 reference cause decisions
with real admitted ordinary cow births and a cancelled-birth control:
exact 59-tick birth, custom stat wire ID 34, real statistics file
persistence, no second credit after physical Anvil re-admission.
It also binds two real existing stock world dimensions through
`TicketedStockWorld.MultiDimension`, births a child in each, and
routes their receipts to actual stock stat owners with a fixture's
verified opposite-dimension presence. Playing/removed and roster
observations are fixture-controlled, not an official two-client TCP
session. Old owner physically makes the child but leaves the credited
stat at 7 instead of 8. Missing stats owner and mismatched verified
identity controls refuse incorrect fallback/credit.

The native level runs criteria and its stat award before orb/parent
event/child addition. This patch's receipt is only for the actual
successful Java child admission, and updates the existing stat owner
on that same world turn; it does not claim the rest of the native
BRED_ANIMALS/advancement, plugin cancellation event ordering or the
whole native breeding pipeline.
