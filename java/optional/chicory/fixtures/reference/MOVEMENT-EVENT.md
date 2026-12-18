# Pinned movement event comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The fixture uses
the original `plugin.host.HostBox`, `frame_event`, `collect_effects` and
`plugin.abi_v1.dispatch`. Copy `move_event_reference.calx` into the unchanged
upstream checkout's `src/`, then build and run:

```sh
calx build --release src/move_event_reference.calx -o /tmp/move-event-reference
/tmp/move-event-reference
```

It checks real load subscriptions via ABI 74 for `player_move` (50) and
`player_move_block` (6), and verifies frame reads, cancellation and staged
rereads (75/76), known read-only versus unknown fields (77), observer denial,
and disposal of a staged cancellation on a failed return. The fixed inputs
transcribe the field construction in `server.network.cancel_walk`, including
signed flooring at negative positions and `MOVE_CAUSE_WALK` == 0. The fixture
prints the two complete unnamed-NBT frames used as Java test vectors.

`CalciteV1MovementDispatchTest` also checks owner admission on the Java
scheduler's packet turn and scripted dispatch decisions from the order and
guards in `PluginHost.dispatch` and `cancel_walk`: priority order, multiple
priorities encoded in target, disabling-fault suppression, writable skip
failing closed only after the event, observer skip not vetoing it, and MOVE
short-circuiting MOVE_BLOCK. This ordering is source-derived; only the
ABI calls, frame encoding and transaction collection run in the original
fixture. It does not run the original game or dispatch arbitrary guest plugins.

Neither implementation here simulates/accepts motion, changes player
position or rotation, implements a timeout, sends packets, changes active
listeners, or adds movement to the experimental Chicory profile.
