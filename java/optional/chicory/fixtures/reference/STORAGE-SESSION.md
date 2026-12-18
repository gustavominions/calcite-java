# Opt-in negotiated storage session

`CalciteV1StorageSession` connects the original provider request/reply and
section codecs to an explicitly supplied trusted, already-bound worker.
Its caller lends committed offers, not candidate manifests. Selection matches
the enabled exact-target and pinned-format rules of `plugin.loader`.
The worker receives the original non-load STORAGE token, provider call kind,
claim handle and input length. It can read the request and write its response
through the normal `calcite_v1` invocation-input/output dispatcher.

A failed callback or invalid outer reply retires the worker. Valid retries,
revision conflicts and corrupt section payloads do not. Accepted revisions
alone advance the flush sequence. The session does not load JVM, native or
Wasm artifacts, grant capabilities, expose storage files, enforce guest fuel,
or register with the default server, a world or the rescue journal. The
caller must supply the worker, serialized invocation and a fresh open handle.

## Linux native parity fixture

In a disposable checkout of pinned Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
with Calx `v0.1.0-nightly.202612162121`, copy
`storage_session_reference.calx` into `src/` and copy
`storage_session_guest.calx` to `java/target/provider-native/guest/fixture.calx`.
Under that guest folder write:

```toml
[package]
name = "fixture"
version = "1.0.0"
allow_unsafe_modules = ["calcite.abi"]
[dependencies]
calcite = { path = "../../../../plugins/sdk" }
```

Create `java/target/provider-native/live/plugins`, and write its
`fixture.toml`:

```toml
id = "fixture"
version = "1.0.0"
api_version = "1.0"
capabilities = ["dynamic_worlds"]
```

From the guest folder run
`calx build --plugin fixture.calx -o ../live/plugins/fixture.so`.
From the checkout root run `calx run src/storage_session_reference.calx`.
The fixture loads a real local SDK plugin with the original native loader,
follows its committed claim and performs storage calls through the original
factory. Its stdout is `java/src/test/resources/calcite/plugin/storage-session.txt`.
The Java test drives the same fixed reply script via the in-memory worker and
compares the full transcript. No Minecraft JAR or Wasmtime sidecar is needed.

## Chunk record projection

`CalciteV1StorageSession.load` projects the provider reply as uncompressed
record bytes, just as `ProviderInstance.load` does before `RecordStore`
parses the NBT. A missing record and a revisioned tombstone both read as
absent; provider read errors remain errors. A negotiated section snapshot
is joined in the original named-root order, preserving raw field fragments
and ordering sections by slot, not height.

For byte parity, copy `storage_chunk_reference.calx` into `src/` of the
pinned checkout and run `calx run src/storage_chunk_reference.calx`. It
uses the original `storage.chunk.join_chunk_sections` directly and its
stdout is `java/src/test/resources/calcite/plugin/storage-chunk-join.txt`.
No plugin, world folder, Minecraft JAR, or external inputs are needed.

The standalone Java test also writes a `ChunkNbtDocument` through an
explicitly supplied in-memory worker, then flushes, closes, reopens and
decodes the saved bytes. Its revision fence is fixture data. The original
`RecordStore` writes and syncs its rescue journal before lending that fence;
there is no Java journal, saved-world backend selection, or server startup
wiring in this test or API.
