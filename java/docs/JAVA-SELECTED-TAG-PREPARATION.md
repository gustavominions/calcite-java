# selected tag preparation

Calx `0a957126`, `registry/tags.calx::read_tag_files` and
`build_tags`: read the effective data-pack tag layers once, then
build the bindings against the registry's actual IDs. Java's actual
ordinary selected owner previously parsed every tag file repeatedly
in `tagFragments`, and reparsed and merged the same group in
`tags(group, empty-stock)`. During registry holder freeze it also
rescanned the entire newly parsed declaration list for each referenced
tag.

A single immutable selected pack capture now retains a prepared group
with its decoded fragments and native read diagnostics, lazily merged
declarations, and lazily indexed declared names. Concurrent first
readers share one preparation/merge. The final holder checks look up
the declaration identity rather than reparsing/searching all files;
final bound holder checks remain in force. Invalid JSON still declares
nothing. Valid JSON with an invalid tag declaration still declares
an empty fragment without clearing its lower layers. Actual source,
overlay/filter, replacement and diagnostic order are unchanged.

The cache never owns caller-supplied stock layers: a combined lower
stock + selected request still takes the exact existing ordered
collection path. A new physical capture builds its own preparation;
an edit on disk cannot mutate the already captured world. Retained
preparations have a 128-group, 16,384-resource and 4 MiB cumulative
raw-byte budget. Over-budget groups use the same uncached read with
no admission change; arbitrary absent groups do not occupy cache
slots. The immutable returned declarations do not hold raw source
buffers.

The real native fixture reads actual selected folder pack layers using
`read_tag_files`, then checks the declared lists and actual native
`build_tags`. It compares selected-only, lower stock plus selected,
and a changed capture: 27 declaration rows, 19 bound rows and 12
ordered read diagnostics, including invalid JSON, valid malformed
declaration, lower replacement, filtered and optional references.
Java runs actual `ServerDataPacks` capture and compares all native
rows. Twelve racing first readers observe one identical immutable
prepared object. Changing a caller-supplied lower stock buffer is
observed only by a new combined read. The old selected capture is
unchanged after a source edit; reopening sees the new native rows.
A physical tag group exceeding the cache's raw-byte budget returns
the same admitted declarations without retaining the preparation.

## scoped repeated-read measurement

Actual `ServerDataPacks` capture of 768 authored tag files, 48
repeated declaration queries (same public scan interface as the old
owner), then one merged read and 768 flattened member-count queries.
This isolates retained parsing/merge work; the further production
holder name-index lookup is not included in this number. The
queried existence/count checksum is identical in every run
(`a7aeb518cdc4aa3e`); the native physical fixture separately compares
the complete ordered members and diagnostics.

JDK 21.0.13.1, affinity CPU7, SerialGC, 256MiB fixed heap,
ActiveProcessorCount=1, seven warmup plus seven timed sweeps in
each fresh JVM. A/B/B/A/A/B, original Java `5eb4606`.

| fork | original median ms | prepared median ms |
| --- | ---: | ---: |
| 1 | 54.481 | 7.443 |
| 2 | 75.611 | 3.660 |
| 3 | 88.906 | 6.770 |
| median of forks | 75.611 | 6.770 |

About 11.17x on this repeated tag read scope, not full-server or
terrain throughput. The shared machine was noisy. The fastest old
fork median was 7.32x the slowest new fork median. Cache capture
and first preparation are excluded from timed repeated reads.
The old scope performs 49 full parses of 768 files per sweep
(37,632 file decodes), while the admitted prepared hit does none.

Reproduce with `SelectedTagPreparationTest --bench` on the two
implementations and the same JVM flags. The default test performs
the actual native transcript and physical capture checks.

    python3 java/tools/reference/selected_tag_prepare_inputs.py "$inputs" > "$result"
    cp java/tools/reference/selected_tag_prepare_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/selected_tag_prepare_fixture.calx -o "$fixture")
    "$fixture" "$inputs" >> "$result"
    cmp "$result" java/src/test/resources/calcite/pack/selected-tag-prepare-native.tsv

No file discovery, acceptance, registry ID, header, plugin, guest,
runtime execution or client authority is added.
