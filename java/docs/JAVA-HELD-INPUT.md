# Hotbar, input flags and swing owner

The Java slice covers the three pinned Play ingress branches
`SetCarriedItem`, `PlayerInput` and `Punch` and the common player swing gate
(`swing_hand`, `swing_and_reset`, `tick_swing`) in `src/server/network.calx`
at Calcite commit `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.

An accepted hotbar change advances the hand epoch and stops main-hand use
before changing the slot. It does not stop off-hand use. A plugin cancelling
the change causes an old-slot correction before the idle reset. Invalid
indices only warn. Raw input is always retained, including reserved bits,
but sneaking and the idle timer are changed by that packet only after load.
The empty Punch packet is separate: it is not load-gated, uses the selected
main-hand attack animation, never resends that predicted swing to its source,
and resets combat strength even if the swing is too early to start. Other
server-initiated swings may target the source as well and only reset attack
strength when a swing starts. Effect-modified duration gates starting a new
swing, but the packet still carries the unmodified animation duration.

The owner supplies the shared selected slot, inventory epoch, use state,
hand stack and resolved components, tracking recipients, and combat timer.
`PlayerHeldInput` owns and snapshots the three swing state fields, and
`PlayHeldInputBinding` adapts authenticated Play bodies. This adds no
production listener or session routing.

`PlayerHeldInputTest` preserves the slot and swing plugin transcript from
`src/test/support/plugin_player_input_events.calx` against a fixture owner
and checks both directions of 25 official Minecraft 26.4.1 packet bodies.
The bodies can be regenerated with `tools/HeldInputPacketVectors.java`
and the pinned `oracle/vanilla-adapter` RegistriesProbe.
