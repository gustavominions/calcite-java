# Ordinary stock crafter into a barrel

Native `src/world/block_updates.calx` `crafter_craft` (CAL-124,
CAL-338), `src/world/hopper.calx` `crafter_puts` (CAL-277),
`src/world/block_entity_ticks.calx` `crafter_tick` and the crafter's
analog output are now connected for a bounded successful system craft.
The authentic vanilla recipe catalog is bound only to the existing ordinary
stock, non-recorded world. The player's positioned shaped/shapeless matcher
is reused as a pure first-ordinary-recipe scan, without inventing a player,
book, menu take, advancement, or plugin receipt. A competing computed
special or world-dependent/modified result is not inferred.

The admitted source grid is a unique canonical physical crafter row with
plain decodable stock items, ordered occupied slots and valid disjoint
disabled slots. The destination is the unique idle ordinary barrel directly
in front in the same held column, with canonical plain ordered slots. The
owner plans the whole result followed by native crafting remainders in grid
order, increasing destination slot order and stock stack limits. Only when
all fit are the source's one-per-occupied-slot decrement, destination slots,
crafting state and six-tick countdown committed in the same physical column
image before outward state and comparator updates. The existing four-tick
trigger, falling state, block-entity countdown and empty/pending-loot path
remain unchanged. Analog output includes occupied plus disabled slots.

No RNG or thrown item is needed for this complete insertion route, and no
craft/throw effects are fabricated. Full/partial destination capacity,
cross-column or other holder, open container, complex stock patches, custom
or computed recipe, and nonplain/unavailable result are not admitted to the
new success path. The source's already accepted rising trigger can expire
without consuming it. General nonempty recipe failures, spill/throw physics,
other container/entity adapters, map postprocessing, arbitrary block-entity
reads/writes and crafter menu/hopper interactions remain separate work.

`stock_crafter_barrel_fixture.calx` executes the actual native Level block
and block-entity ticking, authentic recipe lookup, ordinary crafter and
barrel holder insertion with the verified stock server jar. Its 12 raw rows
cover three real successful crafts in different orientations: log→planks
with merging/overflow into the next slot; cake plus three bucket remainders;
and honey block plus four glass bottle remainders. Each includes initial,
rise, due (countdown five after that tick), and final states, flags, analog
signal and exact slotted NBT. `StockCrafterBarrelOwnerTest` compares the
same actual scheduled stock Java owner and cold Anvil source/destination
rows, and independently verifies a full destination leaves the source and
barrel contents unchanged. Existing 12,288-empty-row, pending-loot, and
limited-crafting tests retain their previous checks.
