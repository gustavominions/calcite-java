# Negotiated storage wire v1

`CalciteV1StorageWire` implements the host-side request encoder and reply decoder
in `src/plugin/storage_wire.calx` from Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
It preserves revision echoes and distinguishes absence from an empty tombstone.
It does not open a store, invoke a guest, interpret NBT or section-delta payloads,
or connect a provider to world saving.

To regenerate the vectors, copy `storage_wire_reference.calx` into `src/` in a
disposable checkout of the pinned Calcite revision. Run
`calx run src/storage_wire_reference.calx` with Calx
`v0.1.0-nightly.202612162121`. Its stdout is the complete
`java/src/test/resources/calcite/plugin/storage-wire-requests.hex` file.
The pinned module's five reply/encoding tests also run directly with
`calx test src/plugin/storage_wire.calx`.
