# Ordinary stock copper tool transformations

Pinned Calx `0a957126`, CAL-434: `world/copper.calx::waxed_state`,
`world/transformers.calx::transform_at`, `server/network.calx::honeycomb_on`
and `transform_on`, `worldgen/shapes.calx::{update_from_neighbours,update_shape}`.
The actual native dedicated honeycomb action is distinct from the generic
axe transformer: it does not use the blocking-offhand intent gate; it posts
BLOCK_CHANGE then level event3003 then sound. Axe first selects the exact
stock scrape/dewax provider, updates the target shape where authored,
wears the held tool, then emits registered sound, event3005/3004 and
BLOCK_CHANGE. Both use flags11 and the existing authenticated player
inventory/stat, durable terrain, excluded-requester sound/event and saved
source-bearing receiver owners. No generic component or item authorization
is added.

The new ordinary vanilla-only dry owner handles the 12 single-block copper
families (full, cut, chiseled, slab, stair, trapdoor, bar, grate, bulb,
lantern, lightning rod, chain) plus intact neutral doors, all four ages
and both wax states. The axe actually recomputes held native stair and bar
shapes (not blind property copying), verifies lantern support and coherent
bulb power, and leaves unknown or invalid target geometry unclaimed.
Honeycomb preserves the original state properties as `waxed_state` does.
The clicked and shape-following intact supported door half are one physical
terrain receipt with distinct flags11 then flags2 publications and only one
held use/feedback. Native door transformer disables the target update-shape;
its notified opposite half follows the changed door material. This lane
requires the same exact paired properties, dry neutral power and held
support. Existing detached trapdoor behavior is untouched. Wet shape/timing,
unsupported redstone/invalid geometry, block-entity copper chest or statue
(and revival), terminal tool breaks and generic custom components are not
admitted by this owner. General criterion timing and whole-server native
cache/event parity remain separate.

`StockCopperToolsOwnerTest` compares 2,312 actual native stock state
projections (13,872 axe-face decisions plus 2,312 direct native wax
projections), 1,440 dry states, 1,980 dry positive actions and 36,992
stock material/hand selections. Physical stock traffic uses 39 accepted
ordinary use-on-block packets, including the three native clicked/follow
pair transitions and actual nontrivial stairs/bars, and 78 exact native
registered sound/event bodies in order. Three cold refused physical wet,
missing door and inconsistent bulb cells plus five held/permission refusal
controls make no state/wear/draw/feedback changes. Level RNG is unchanged,
42 changed physical terrain states and both saved tool slots/statistics
and source-bearing sensor persist exact. Native fixture uses actual
stock transformer, wax and shape helpers, not a full native Network run
or official-client proof. `StockCopperTrapdoorTest` remains green.
