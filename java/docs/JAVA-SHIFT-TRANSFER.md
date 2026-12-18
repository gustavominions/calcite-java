# Ordinary player inventory shift-transfer

Player inventory `QUICK_MOVE` follows `src/world/menu.calx` at Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. A main inventory source
moves toward the hotbar; a hotbar source moves toward main inventory; an
offhand source with no available equipment preference uses both. An empty
matching armor/offhand slot takes precedence when the owner resolves an
equippable item's preferred slot. The two supported buttons share the
same transfer. The cursor stays unchanged.

A transfer first merges compatible components into existing stacks without
an equipment callback, then fills the first legal empty slot. The action
retries while the source shrinks, retaining any remainder that will not fit.
It does not fall back to unrelated slots when the selected range is full.
A merge does not check the empty-slot placement predicate. Slot/item
capacity and damaged-stack rules still apply.

The owner must resolve equippable and damaged/unbreakable components from
the item registry and preserve the distinction between raw count updates
(`putSwapSource`) and placement/equipment updates (`setSlot`). The
covered sources are the 27 main inventory slots, nine hotbar slots, and
offhand. Crafting grid, crafting result, and armor source moves remain
owner-delegated. There are no listener, other-container, or Git ref changes.

`ShiftTransferTest` replays 24 official 26.4.1 `InventoryMenu.clicked`
cases through the existing protocol binding, comparing the cursor,
all 46 slots and equipment callbacks. The vectors were produced with
`tools/ShiftTransferVectors.java` and the pinned native registry initializer.
