# Original-host check: read-only player identity

Copy `player_view_reference.calx` to `src/` in a disposable checkout at [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80). With Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/player_view_reference.calx -o player-view-reference
./player-view-reference
```

The original uses the unchanged ABI dispatcher, HostBox and in-memory online/cached/configuring profiles. The Java `CalciteV1PlayerViewTest` and original check the same 176-byte golden listing (two 88-byte records), live-over-cache precedence, stale handle versus offline semantics, Unicode fallback, retained UUID result and network/permission visibility. The fixture identities are invented. Neither fixture queries any account service, admits real players, or enables a production plugin loader.
