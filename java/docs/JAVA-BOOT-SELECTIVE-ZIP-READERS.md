# reuse already indexed authenticated boot ZIP

Native `0a957126` local `pack/vanilla.calx::vanilla_jar` and
`vanilla_data_both`: acquire the explicit pinned content once, with
independent ZIP/data views, including the in-memory fallback when
keeping cache files fails. Native ZIP resource selection reads the
requested member at its indexed place.

Java's existing `openForBoot` already builds the authenticated,
immutable stock member index for world generation and templates.
The other actual stock catalog readers (crafting including station
recipes, advancement, loot, spawn settings and environment/language)
still received a new raw sequential ZIP inflater. Skipping a member
in that stream required draining its deflate body. Reuse the already
held boot index for these independent ZIP readers, with the same
in-memory compressed bytes. Started members retain the existing exact
inflated-size, compressed-size and CRC fence; unopened members can
advance through their cross-checked offsets. No second index build or
new acquisition is needed. The disk-backed world-file cursor still
uses its separately checked existing disk places; the ZIP view
does not follow it. Plain nonboot `open` and explicit
`openIndexed` retain their old cursor choice.

The real native pinned archive fixture compares all 10,285 data and
language members, 10,621,193 bytes, sorted manifest SHA-256
`cc29ed0f749a38344ea1a359094de8b9f63f9640c0ea9470357088f0d7f9e3d7`.
`StockBootSelectiveZipTest` obtains that exact result from two
independent cursors of the blocked-cache boot, unchanged ordinary
raw ZIP, and actual warm boot. The original obstruction remains
unchanged. A mutation of the test's disposable disk cache cannot
alter the already-held boot ZIP member bytes. Actual
`OnlineWorldFactory` construction and full sorted language digest
agree between indexed boot and raw default. Earlier existing
`StockZipIndexTest` also compares 19,142 ordered physical entries,
60,981,130 exact inflated bytes, all CRC/size behavior and proves a
skip-only indexed cursor consumes zero compressed bytes.

## Actual stock factory A/B

Three alternating fresh JVMs per version (A/B/B/A/A/B), CPU affinity 7,
JDK 21.0.13.1, 450MiB fixed heap, SerialGC, ActiveProcessorCount=1.
Both versions first perform the same authenticated
`openForBoot` with a blocked cache, including building the same
world member index and loading the pinned registry snapshot. The
timed scope is only the complete real nine-reader
`OnlineWorldFactory` constructor thereafter. The sole candidate
change is `VerifiedVanillaBundle.serverEntries()`; original source
at Java `f969bac`, source SHA-256
`3d16f5bc528a9b9f7e9d18802b913b3f5522478cd73517d2bcf2411a8e0a039c`.
The shared compiled stock factory used in both timings has SHA-256
`bbce098a409198fd27fe17bebd695887d877bc9deb6f4e12f4ab3c168bce5623`;
all other dependencies stay fixed.

| fresh process | original factory ms | reused boot index ms |
| --- | ---: | ---: |
| 1 | 13,345.452 | 7,042.323 |
| 2 | 7,903.053 | 5,321.359 |
| 3 | 8,389.960 | 5,562.490 |
| median | 8,389.960 | 5,562.490 |

A 2,827.471ms reduction, 33.70% lower elapsed time (1.508x) in this
actual stock factory scope, excluding acquisition and index creation.
The shared machine was busy; even the fastest original process was
slower than the slowest indexed process. Every process returned
exactly the same decoded language SHA-256
`f3954764a5cf59f349ce9739b2c0b7775d22ecf2368d7bd242b031191560a0fc`.
This is not the unrelated terrain median or in-game throughput.

Run `StockBootSelectiveZipTest --timing` with the local play assets
and these flags against both implementations. Without arguments it
runs the native manifest, both actual factories and blocked/warm
cache authority proof.

Native reproduction against the explicitly provided stock server JAR:

    cp java/tools/reference/stock_boot_zip_selective_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/stock_boot_zip_selective_fixture.calx -o "$fixture")
    "$fixture" "$stock_jar" > "$result"
    cmp "$result" java/src/test/resources/calcite/stock-boot-zip-selective-native.tsv

No new file path authority, archive format, cache acceptance,
registry ID, pack loading, plugin execution, or live/server client
capability changes.
