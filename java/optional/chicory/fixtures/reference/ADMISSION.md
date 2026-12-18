# Original-host check: join and departure read boundary

Copy `admission_reference.calx` to `src/` of a disposable [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80) checkout. Use Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/admission_reference.calx -o admission-reference
./admission-reference
```

The original fixture uses the unchanged HostBox, NetCall and ABI dispatcher. Like `CalciteV1AdmissionTest`, it checks exact slot/generation bits for the configuring peer and PLAY current-connection sentinel, stale foreign connections and departing handles, the 40-byte region-owned location record, and permission-subject exceptions. All profiles and worlds are in memory. No account endpoints, real sockets, plugin loading, packet writes or default production routing are involved.
