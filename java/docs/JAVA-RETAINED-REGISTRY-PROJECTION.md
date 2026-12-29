# retained registry identity and raw body projection

Calx `0a957126`, `registry/registry.calx::network_id` and
`rig/registries.calx::contents`: a loaded registry retains its ordered
identities, lookup table, tags and raw encoded contents. Java's pinned
snapshot already authenticates and validates all full/compact packet
pairs, ordinals, tag bounds and exact original bytes. But the actual
ordinary selected-pack decoder constructed a RegistrySnapshotOracle
which cloned and decoded every full and compact NBT packet again,
even to look up an existing identity or tag.

The read-only view now uses the existing immutable snapshot identity
table. It reads just the requested full registry for typed body
projection. An explicit oracle contents request prepares only that
group's raw NBT byte ranges and copies its original bytes, never
re-encoding them. The separate known-ID, compact-flag and sorted oracle
tag projections materialize only when requested. The already validated
immutable tag groups remain with the exact bound packet, including
after a derived registry reorder or selected tag binding. Final
ordinary holder validation reuses these actual groups rather than
reparsing a cloned packet. Returned packet/output bytes are still
defensive copies and typed maps are fresh views, not mutable shared
registry storage. Pristine SHA, full/compact pairing and ID/tag
validation remain in the existing constructor/decoder.

The native fixture invokes the actual native `rig.registries` loader
and contents probe on the pinned local vanilla archive. It also
compares the native ordered identity/compact-flag table and real
`update_tags` member lists. All 34 synchronized registries, 601
ordered identities and flags, 214,245 original native contents blob
bytes (including native member headers), 16 packet tag groups and
807 tags agree by exact SHA-256 and counts. Java additionally compares
each targeted NBT value against the validated packet, verifies
unknown-group behavior, output mutation isolation, a distinct
derived same-ID description body and compact presence flag, and
twelve concurrent requests on a new lazy view. No actual sound,
new identity, or client/provider behavior is invoked.

## scoped metadata-view measurement

Actual immutable pinned registry snapshot loaded once, then create
16 independent ordinary registry views per measured batch. Each
looks up every synchronized registry's identity count, two known
tag identities, and the eight existing instrument metadata bodies.
This is the real metadata/body query pattern used by the selected
pack decoder, not whole registry boot, worldgen, network I/O or
server TPS. The checksum, including typed targeted bodies, is
`d9ed1eac176b30a2` in every fresh fork.

Original Java `b1f6a44`; JDK 21.0.13.1, CPU affinity 7,
SerialGC, Xms/Xmx256m, ActiveProcessorCount=1. Eight warmup and
seven measured batches per fresh JVM; A/B/B/A/A/B.

| fork | original batch median ms | retained view median ms |
| --- | ---: | ---: |
| 1 | 88.236 | 1.252 |
| 2 | 86.740 | 1.175 |
| 3 | 92.309 | 0.646 |
| median of forks | 88.236 | 1.175 |

About 75.08x in this specific metadata view batch, or 5.515ms to
0.0734ms per view within the measured workload. The shared machine
was noisy; the fastest original fork median still exceeded the
slowest retained fork median by 69.25x. Full raw-content requests
remain exact but are not the workload benchmarked here.

Run `RegistryRetainedProjectionTest --bench` with the pinned local
registry export and the same JVM flags against both implementations.
With no arguments it runs the complete native comparison.

Native reproduction (local pinned archive in the disposable native
checkout at `oracle/jars/server-26.4.1.jar`):

    cp java/tools/reference/registry_retained_projection_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/registry_retained_projection_fixture.calx -o "$fixture")
    (cd "$calx_checkout" && "$fixture" > "$result")
    cmp "$result" java/src/test/resources/calcite/wire/registry-retained-projection-native.tsv

No registry identity, pack admission, lookup authority, wire encoding,
guest, execution or network feature is added.
