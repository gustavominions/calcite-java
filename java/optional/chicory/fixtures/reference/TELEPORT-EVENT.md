# Pinned teleport callback comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`teleport_event_reference.calx` into the unchanged checkout's `src/`:

```sh
CALX_CHECK_THREADS=1 CALX_LTO_JOBS=1 calx build --release src/teleport_event_reference.calx -o /tmp/teleport-event-reference
/tmp/teleport-event-reference
```

The fixture exercises the real HostBox with ABI 74, 6 and 75–77 and original
effect collection. Its field construction is transcribed from
`server.network.teleport_event`. It checks committed priority, exact unnamed
NBT at entry and after re-read, write rejection for unknown or immutable
fields, type/layout errors and denial of observer writes. A negative return
does not publish either destination writes or cancellation. The printed
entry and two edited frames include one proposal with both a non-world
handle and out-of-bounds coordinates. These are valid **ABI field shapes**:
`to_world` requires TAG_Long, and `to` requires three TAG_Double values.

The simulator later rejects cancelled or departed players, stale/inactive
worlds and locations outside half-open bounds. Java separately rehearses this
post-event decision against a trusted active-world and subject-liveness
snapshot. That decision is source-derived; the reference runs no live world
or server route. If no field changed, an already vetted original destination
passes through. No world transfer, packet, plugin loading or callback
registration is performed by the Java adapter.
