# Original-host check: read-only world directory

Copy `world_directory_reference.calx` to a disposable checkout's `src/` at [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80). With Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/world_directory_reference.calx -o world-directory-reference
./world-directory-reference
```

Both the original harness and `CalciteV1WorldViewTest` check discovery of published static/dynamic names, strict UTF-8 and output-pointer order, exact handle bytes, retained-result retry, dynamic opening statuses and scope rules. The original constructs real `WorldOpens` requests, settles one as ready and one as failed, and binds them to the original HostBox. It does not create world files or start a server. A permission subject sees only its own world even if its handle is still pending. The port does not wire real permission handlers, writable world operations, or the optional Wasm engine.
