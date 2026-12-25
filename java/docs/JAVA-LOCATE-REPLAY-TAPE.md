# locate answers on the owner tape

CAL-3075 / #1749, upstream `0a957126`. The record/replay input owner now
handles the native version 9 tag 80. The stage key is (asked dimension,
answered queue index, or reads queue index). The exact prefix is matched
against the **front** record only: another stage, an earlier tick, or no
record on an old tape leaves it untouched. No clock, filesystem read, or
worker is used to manufacture a reply. The live mode returns the caller's
answer; recording writes nothing for an empty poll. A matching malformed
record throws without being consumed. Probing a large answer for a
different index does not clone its payload.

Supported values: late; found coordinates, start chunk, ID/biome, status,
distance, diagnostics, time bits, log levels/threads, ordered chunk reads
and saved starts scans. A scan uses file-form NBT, not unnamed network
NBT. The provider-unavailable marker only signifies unavailability when
the scan failed. Java's existing bounded NBT codec is used, so arbitrary
over-budget or malformed native saves are not an interoperability claim.

The live Java command dispatcher and ordered locate search/chunk-read
scheduler still do **not** implement #1749. A whole-server replay with
tag 80 is refused before materializing its destination world. The lower
level tape can be driven by a caller with an actual recorded schedule;
this is not evidence of working Java structure/biome searches.

## focused evidence

`LocateSearchTapeTest` records and consumes late, a populated search, and
its subsequent reads on two ticks. It checks 200 wrong pending indices,
absence on a legacy tape, six damaged record cuts, and the real replay
driver's refusal before creating a destination. The two populated byte
vectors were emitted by the exact upstream `write_nearest`, `write_scan`,
`locate_stage` and writer methods with the matching Calx compiler; the
compound-independent example includes both a file-form integer tag and
the storage exception string. The late record is the native stage key
and false boolean. No native server launch or full game test is claimed.

For a full Link fixture on a machine with the native build cache, copy
`java/tools/reference/locate_tape_fixture.calx` into a separate checkout
at `src/rig/locate_tape_fixture.calx`, build it with the pinned compiler
`ff3db0faa` and run it. It prints the entire native recording as hex.
This source type-checked in the current run; the lightweight serialization
witness, not a full Link executable, supplied the captured vectors.
