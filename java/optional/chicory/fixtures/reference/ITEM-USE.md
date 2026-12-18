# Pinned ordinary held-item event comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`item_use_reference.calx` into the unchanged checkout's `src/`:

```sh
calx build --release src/item_use_reference.calx -o /tmp/item-use-reference
/tmp/item-use-reference
```

The fixture executes original HostBox registration, event frame reads,
cancellation, read-only field checks, and effect collection via ABI 74,
6, and 75–77. It mirrors the source field construction in
`server.network.block_interact_cancelled` and `allow_item_consumed`.
The printed unnamed NBT vectors cover an off-hand/east-face block click
with a held item, the same click with an empty hand, and an item
consumption with the required item only. Known fields are immutable even
when an optional item is absent. Hand, face and position are unknown
in the consumption event, rather than read-only. Successful cancellation
and un-cancellation stage independently of the unmodified input; observers
can't change cancellation and a negative return discards it.

Java verifies the three frames and these restrictions with a typed
owner-bound snapshot and committed priority. Item bytes share the bounded
canonical-NBT parser used by the inventory click snapshot, not a registry
or item-use simulator. Neither fixture opens a live handler or performs
inventory changes, item effects, actual consumption, reach/permission
validation, or the game's final same-held-stack check.
