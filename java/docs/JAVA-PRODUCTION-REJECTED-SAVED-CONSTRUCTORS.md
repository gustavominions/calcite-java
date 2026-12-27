# ordinary production rejected constructor ordering and saved orb receipt

Native source `0a957126`, `server/network.calx::entity_read`'s stock
experience-orb and loose-item branches, `world/item_entity.calx::read`,
`world/experience_orb.calx::loaded/made`, `world/body.calx::load_before_rotation`
and `Body.made`. Native takes entity ID and seed before loading a known
stock item with no Item stack, or an experience orb whose first three
position numbers include NaN. Both reject the constructed object. A
flat saved row named `minecraft:player` is the `createNothing` case: no
entity ID or seed, and not an authenticated join. Merely malformed or
unrecognized Item contents and infinite/short/unproved position lists
are not classified as these exact rejection receipts.

The ordinary factory's shared constructor reservation owner now records
those proven rejected constructor allocations in physical saved row order,
without admitting an object, drawing a second seed, or making later
constructor order uncertain. The existing Java preservation of rejected
repair rows remains unchanged: they are not silently deleted. A flat
saved player row stays opaque without allocating anything; the login and
player roster owners are not touched. Nested/unknown/unproved rows retain
the previous conservative uncertainty behavior. In particular the
existing independent fixture-only constructor path is not broadened.

A canonical finite saved stock XP orb can also claim the existing
constructor reservation. Native `ExperienceOrb.made` only consumes the
Body UUID's two `nextLong`s before saved identity, pose and ticks overlay
it. The production route chooses the existing `restoreSeeded` path only
for exact stock saved root fields, canonical finite position, capped
motion and finite canonical angles. `restoreSeeded` retains this private
stream, without changing the current Java movement, merging, pickup,
rotation, saved ticks or the level random. There is no new private RNG
consumption in the current orb tick. The new saved constructor binding is
separate from `bodySeeds`: `prepareAward` and its fresh UUID/motion, other
legacy entities, the unsupported hazard sound/effect path, and recordings
remain unchanged. This is constructor evidence, not proof of arbitrary
native orb tick/damage RNG or full entity replay.

`OnlineRejectedConstructorBindingTest` runs the actual normal
OnlineWorldFactory using the pinned complete stock assets. A physical
saved column contains two absent-Item rows (one without UUID), three
source-proven NaN position encodings, a saved player skip, a canonical
orb, an ordinary noncanonical orb and a stationary arrow. The five
rejected constructors take IDs 1–5, then the canonical orb is ID 6, the
noncanonical orb ID 7, the arrow ID 8. All eight seeds match the native
clock source exactly; again admitting the same held column draws none.
A dry NoGravity turn verifies exact physical age, position and motion
and no new private or constructor draw; the saved rejected rows still
exist. The physical cold re-admission repeats the rejected allocation
order (orb ID 14, noncanonical ID 15, arrow ID 16). A fresh award ID 17
retains the legacy private RNG; a present malformed Item and Infinity
orb position remain unproved and disable the private receipt of the
later valid orb ID 18, with no guessed rejected ID. An actual recording
factory confirms the new path is not enabled. Before the patch, the
same factory fixture gives the valid orb ID 1 rather than 6. No new
permissions, tickets, recipients or generic entity admission result.

The prior native source-harness witnesses in `JAVA-MISSING-ITEM-SEED.md`
and `JAVA-REJECTED-ORB-SEED.md` are retained: 21 receipts each and exact
SHA-256 `1d90542359aa85c5ad50b33ddbed22f7f3053f9a8fc1929873091b81be48cfb9`
and `a89309a14d170cd26dc23cd81673859356f5a6c42fb49c7e0e13aaccca945df9`.
The production fixture expectations are source-derived, not a new native
binary execution of the complete physical world.
