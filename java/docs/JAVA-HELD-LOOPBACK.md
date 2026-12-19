# Held input on the bounded Play owner

An admitted Play session may install `PlayHeldIngress` independently of the
inventory route. It dispatches `set_carried_item`, `player_input` and `punch`
through the existing `PlayHeldInputBinding`. The trusted host supplies the
selected slot, held inventory, client-loaded state, flags, item data and the
tracking audience; the same owner ticks the swing state. Wire input cannot
name the player whose selected item changes or the entity that animates.
Self corrections travel in the normal owner output group.

The host resolves an explicitly tracked peer to an opaque `SwingViewer` on
the same coordinator. The viewer represents one connection, not a profile or
entity ID, does not extend a departed exchange's lifetime, and is invalid as
soon as that exchange is closing or gone. A punch's already-predicted swing is
not echoed to its sender. Duplicate viewer entries are deduplicated. This
bounded transcript considers up to 64 provided viewers and may drop a
transient animation for a saturated viewer rather than blocking or dropping an
unrelated connection. It does not compute authoritative tracking membership
or claim identical upstream transport/backpressure behavior.

Pinned references: `src/server/network.calx` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`, the Play `SetCarriedItem`,
`PlayerInput` and `Punch` cases, `swing_hand`, `punch`, and living-player
`tick_swing`. The existing held-input unit suite separately checks 25 native
26.4.1 wire fixtures and swing timing.

The real TCP test in `calcite.runtime.PlayerReconnectTest` sends held input
before and after the actual loaded marker, updates the held stack via
authoritative container-zero clicks, observes the sender-specific selection
repair, verifies that only the other encrypted client receives the swing, and
verifies that a held viewer handle cannot follow that client's UUID into a
new connection. An injected identity authority, item-component lookup and
tracking policy make the transcript deterministic. This does not enable the
default listener, implement general entity tracking or verify production
authentication, loaded-world crouching physics, combat or item registry parity.

## Opt-in prepared local selected slot

A separate editable `PreparedWorldPlay.LocalPeer` fixture admits only the
carried-slot packet on the selected-slot lane. It keeps the saved realm
anchor, stock checks, and existing owner/writer/save fence. It does not
accept block-use packets or offer the slot route to verified TCP or default
prepared sessions. The carried-slot packet has no signature: the owner
checks the same admitted profile and ready saved placement before dispatch.

`PreparedLocalSlotTest` drives the live prepared packet queue. Its fixed
trusted ABI script registers event 55, checks the event frame and stages a
veto. The local peer gets the current-slot correction, a successful change
updates the selected stock slot, and a veto followed by a failed callback
does not stick. Only the accepted slot is persisted after writer drain.
The optional Chicory guest separately checks the same scoped ABI callback;
this local service does not load Wasm or native artifacts.
