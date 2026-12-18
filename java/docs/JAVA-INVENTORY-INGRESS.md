# Container-zero inventory ingress and prediction repair

This port covers the connection's inventory-menu branch of `container_click`
and the close ID policy in `src/server/network.calx`, plus the ordinary
inventory-slot pickup/place semantics in `src/world/menu.calx`, at Calcite
commit `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.

- `PlayContainerPackets` reads all protocol 779 click headers and their
  registry-dependent hashed predictions. Signed fields, varints, duplicate
  resolution, registry bounds, the 128-slot limit, and the 256-component
  limits are retained. Clientbound slot/cursor frames accept the trusted
  registry owner's full stack codec; hashes are never read as item stacks.
- `InventoryMenu` implements ordinary left/right pickup, split, place,
  merge, swap, and cursor throwing. It retains the last known full remote
  state, learns matching client predictions, calls listeners before each
  incremental repair, sends cursor repairs last, wraps the 15-bit state
  counter, and sends full content on state disagreement. Early full
  corrections for a spectator, dead player, or cancelled plugin click
  retain their own ordering. Reported click errors keep remote updates
  suppressed until a later successful click.
- `PlayInventoryBinding` separates registry readiness, activity recording,
  and packet decode from menu action. It does not open a listener.

An authenticated owner must provide its inventory, cursor, gameplay rules,
registry sizes, hash of each exact client-visible component patch, and
packet callbacks. Crafting and result slots, bundles,
specialized input actions, actual container open/click behavior, and
inventory return/drop upon close remain owner hooks. Ordinary-slot drags
are covered by [quick-craft](JAVA-QUICK-CRAFT.md) and key-driven exchanges
by [hotbar swap](JAVA-HOTBAR-SWAP.md); double-click collection is described in
[pickup all](JAVA-PICKUP-ALL.md) and shift-click transfer in
[shift transfer](JAVA-SHIFT-TRANSFER.md). Ordinary slot throws are covered by
[inventory throws](JAVA-INVENTORY-THROW.md). The ordinary pickup hook
must exclude slots/actions whose special behavior overrides pickup.
An unsupported action makes no assertion about client predictions and
requests resynchronization. The owner must not mutate slots when it returns
`UNSUPPORTED` for an action. These are local, partial inventory behaviors,
not full gameplay or end-to-end parity.

Tests reproduce ordinary pickup cases from `src/test/menu.calx` and check
state wrap, ordering, and failure branches through a recording owner. The
16 native wire cases come from official Minecraft 26.4.1 through
`tools/InventoryPacketVectors.java` and the pinned Oracle `RegistriesProbe`.
The native vectors include all seven click kinds as wire inputs but do not
certify all seven click mechanics. Clientbound stack fixtures cover only
unpatched stacks.
