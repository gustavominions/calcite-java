# Ordinary inventory throw and cursor drop

Container-zero `THROW` follows `src/world/menu.calx` from Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` for ordinary main inventory,
hotbar, and offhand slots. With an empty cursor and eligible stack, button
zero removes one and any other button removes the whole stack. Negative
slots and a nonempty cursor do nothing. Pickup permission and the
item-entity saveability predicate apply before a drop. Partial offhand
removal does not emit an equipment change; emptying it does.

The inventory extracts and notifies the slot owner before queuing the
player-thrown, predicted stack. The client prediction is only reconciled
after the inventory action. The owner supplies the drop, stat and entity
effects; this is not an item-entity physics or pickup implementation.
Crafting and armor source slots and repeated refills of crafting results
stay delegated. Cursor drops with ordinary or shift clicks outside the
menu use the existing binding and are included as regression coverage.

The same 21 cases are replayed from a shared input file by the pinned
original Calcite `Menu.click`, official 26.4.1 `InventoryMenu.clicked`, and
the Java protocol binding. The oracle output records cursor, three slots,
and the order and payloads of equipment/drop callbacks. The generators
are `tools/reference/inventory_throw_fixture.calx` and
`tools/InventoryThrowVectors.java`; they do not run a server. These cases
are separate from the published sealed parity denominator.
