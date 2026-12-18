# Container zero on the bounded Play owner

The local Play transcript can now opt into container-zero inventory. The trusted world
host constructs a `PlayInventoryIngress` for the same authoritative `InventoryMenu`
that supplied the pre-chunk inventory content. The existing session constructor and
default listener do not enable it.

On the coordinator, `container_click` and `container_close` go through
`PlayInventoryBinding`. Click predictions are decoded with the caller's registry
bounds and never mutate a stack as client-supplied data. The menu performs the click,
then repairs only what differs, or resends a full snapshot when the client's state ID
is stale. A once-per-owner-tick broadcast also services already-applied inventory
changes. The owning registry encodes stacks using its own codecs.

The route attaches to only one session. It accepts inventory output only on the
coordinator during dispatch/broadcast, and only container-zero full/slot updates or
cursor updates. Output bodies are copied before crossing to the socket writer, kept
in order with motion replies, and subject to the limits on each inventory action,
tick and writer queue. No socket callback mutates gameplay. No external container
or non-inventory packet can be sent through this route. Without an explicit route,
these ingress packet IDs remain unsupported.

Pinned sources at `2246d8100a78d9ab7784a3907e5d95fb0e051c80` are
`src/server/network.calx` (`init_inventory`, `container_click`,
`broadcast_inventory`, `close_menu`) and `src/world/menu.calx` (ordinary pickup,
remote-stack reconciliation, close). This slice integrates the existing Java menu
and codec; it does not claim every pinned mechanic in those files.

`calcite.runtime.PlayerReconnectTest` also opens two peers on one coordinator using
real loopback TCP, X25519/AES, zlib framing, the Play join tail and an actual saved
Anvil chunk. It checks initial 46-slot content from each owner, a quiet correct
prediction, ordered slot-and-cursor repairs, full correction for a stale state,
close on only the active peer, and continued inventory processing by that peer after
a malformed click disconnects the other one. The profile authority and the
no-component item world are fixtures. The close input exercises dispatch with an
empty cursor/grid; it does not verify returning crafted stacks or dropping items on
close. No production authentication, external menus, full item registries,
durable item-inventory persistence or full-tick parity is claimed.
