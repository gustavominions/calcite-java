# Pinned respawn lifecycle callback comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`player_respawn_reference.calx` into that source checkout's `src/`:

```sh
CALX_CHECK_THREADS=1 CALX_LTO_JOBS=1 calx build --release src/player_respawn_reference.calx -o /tmp/player-respawn-reference
/tmp/player-respawn-reference
```

The native fixture calls original HostBox, ABI 6/74/75/76/77 and
effect collection. Its frame follows `server.network.respawn_destination`.
The event is not cancellable; observers cannot edit fields. It has one
immutable player field and mutable `world` and `at` fields.
Unlike the teleport event, the respawn setter verifies the world kind,
then membership in the call's already published world vector. Missing
publication and stale handles fail separately from wrong handle kind.
A dynamic generation-2 world can be listed at a different slot from its
handle index. The point must contain three doubles and fit the half-open
world bounds; NaN and excluded maxima are refused. The fixture prints the
initial frame, a dynamic-world change, and a location-only edit without
a world directory. A negative return discards both field changes.

The Java test uses the actual Java scheduler owner snapshot and the same
vectors. Its separate post-event selection uses a trusted current world
set and falls back to the vanilla destination if the chosen world is no
longer current. That fallback is source-derived from the original server
code; no game instance is run. No entity is spawned, no realm is opened,
no save or packet is emitted, and no guest plugin is loaded.
