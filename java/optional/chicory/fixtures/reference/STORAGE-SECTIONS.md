# Negotiated storage sections

`CalciteV1StorageSections` translates the original `storage.section_delta`
payloads and revision checks, including the outer storage-wire revision.
Section slots are ordered unsigned IDs, not height keys. A present empty
value is distinct from clearing a value, and a snapshot replaces the set
of slots and metadata keys. This is a detached codec and state model;
it does not choose a provider, run guest code or save a world.

To regenerate the exact vectors for snapshots, deltas, and the revision
fence, copy `storage_sections_reference.calx` into `src/` in a disposable
checkout of Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80` and run
`calx run src/storage_sections_reference.calx` with
`v0.1.0-nightly.202612162121`. The output is the complete
`java/src/test/resources/calcite/plugin/storage-sections.hex` fixture.
Run `calx test src/storage/section_delta.calx` for the embedded native test.
