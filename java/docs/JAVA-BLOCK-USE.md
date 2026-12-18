# Authoritative block use in Java

`calcite.game.PlayerBlockUse` ports the connection-facing `use_item_on`,
`resync_use_on`, and `use_on_block` orchestration from
`src/server/network.calx` at Calcite commit
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
`PlayBlockUseBinding` adapts protocol 779 packet bodies to it. Neither opens a
listener; an authenticated connection and its level owner must supply the
`World<S, P>` integration.

The handler does not act before the client has loaded. It marks the carried
slot, rejects a negative sequence, and otherwise offers the sequence to the
owner's shared next-tick prediction ACK. It checks the feature flag, range
from the player's eyes to the block box, and the cursor's three coordinates.
A click on a masked block corrects its visible state without invoking the
block. It preserves the original source level for final corrections, except
that a plugin cancelling after changing dimensions must not resync the old
level on that early return. At the build limits, a failed placement at the top
with the UP face gives two notices; the matching bottom case gives one.

The game-mode handler tries a spectator menu or portal, or for non-spectators
visits custom block use, block use with item, main-hand-only empty-hand fallback,
accepted hand effects, then item use. The owner supplies the actual registry and
placement/mutation rules, plus block state, plugin effects, inventory, sounds,
drops, advancement emission, swing state and packet output methods. Stock and
custom world behavior are **not** implemented by the dispatcher. Use
`Effects.replace` when replacing the held stack, passing the remainder of the
original stack (possibly null). An item may change the original stack in place
without replacing it; that distinction decides the `ANY_BLOCK_USE` argument.
The resync callback must apply the same client visibility and restatement
budget as digging, not directly emit the authoritative state.

Tests replay the limit and dispatch branches from Calcite's
`src/test/issue14_10.calx`, exercise plugin cancellation and post-use order
under a fixture owner, and check twelve official 26.4.1 wire bodies for both
hands and all six faces. Recreate codec fixtures with
`tools/BlockUsePacketVectors.java` using the official server and the pinned
`RegistriesProbe` from `oracle/vanilla-adapter`. These tests do not establish
complete world-level or end-to-end placement parity.
