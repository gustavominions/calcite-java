# Player inventory double-click collection

`PICKUP_ALL` in the player inventory follows `src/world/menu.calx` from
Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. A cursor holding a
stack can collect matching items and component patches to its item limit.
A clicked slot that is occupied and can be picked up blocks collection. The
action ignores negative clicked indices, scans low-to-high for button zero
and high-to-low for any other button, and looks at underfilled stacks before
full ones in either direction. Slot zero, the crafting result, cannot donate.
The algorithm preserves the untaken remainder; a nonmodifiable donor may
only give its entire stack. It never uses client-predicted counts to mutate
the inventory.

The existing inventory owner supplies slot permissions, item-component
equality, and the actual stack effects. Owners representing equipment must
differentiate an emptied offhand from a partial split in
`removeForPickupAll`: the former emits the player equipment callback, the
latter only changes the stack count. Crafting-input recomputation and
specialized container logic remain owner responsibilities.

`PickupAllTest` replays 22 independent official Minecraft 26.4.1
`InventoryMenu.clicked` observations, checking cursor, affected slots,
and offhand callbacks. `tools/PickupAllVectors.java` generates the fixtures
with the pinned Oracle registry initializer and does not start a server.
Supplemental Java assertions check owner policy and exact client prediction
reconciliation. No listener or routing changes are included.
