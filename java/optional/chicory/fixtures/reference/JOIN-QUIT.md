# Original-host check: join/quit frame and read-side gates

Put `join_quit_reference.calx` under `src/` in a disposable checkout at [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80). Use Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/join_quit_reference.calx -o join-quit-reference
./join-quit-reference
```

The original uses its unchanged `frame_event`, `event_call`, dispatcher and HostBox. The fixture exercises the same join/quit message bytes and optional player-only fallback as `CalciteV1JoinQuitTest`, including non-cancellation and stale contexts. The Java test independently checks the multi-priority target encoding against the formula in the original loader. Only trusted synchronous in-process adapters are tested. There is no subscriber registration, message editing, real logins, network traffic, or executable plugin loading in this check.
