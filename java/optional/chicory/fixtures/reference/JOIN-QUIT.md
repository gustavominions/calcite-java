# Original-host check: join/quit frame and read-side gates

Put `join_quit_reference.calx` under `src/` in a disposable checkout at [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80). Use Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/join_quit_reference.calx -o join-quit-reference
./join-quit-reference
```

The original uses its unchanged `frame_event`, `event_call`, dispatcher and HostBox. The fixture exercises the same join/quit message bytes and optional player-only fallback as `CalciteV1JoinQuitTest`, including non-cancellation and stale contexts. The Java test independently checks the multi-priority target encoding against the formula in the original loader. Only trusted synchronous in-process adapters are tested. There is no subscriber registration, message editing, real logins, network traffic, or executable plugin loading in this check.

## Prepared local presence

An explicit pose-only prepared LocalPeer can opt into a trusted, read-only
presence observer. A join is offered only after the owner has an active
Play exchange, not while its acknowledgement is pending. A paired quit
uses the actual close snapshot and the same saved realm anchor. Neither
notification grants any power to cancel admission, change a save, or send
a message. A callback fault retires the observer without closing the peer.

`PreparedLocalPresenceTest` registers a fixed Java ABI fixture and borrows
the real prepared owner's player and position. During quit, the player
remains visible in that invocation but its connection handle is stale.
The test checks the pinned player-only frame, the stale invocation after
return, one actual peer EOF, no callback on configuration failure, and
normal save after an observer fault. It does not load artifacts, add a
TCP/default hook, broadcast announcements, or claim timing relative to
native broadcast packets.
