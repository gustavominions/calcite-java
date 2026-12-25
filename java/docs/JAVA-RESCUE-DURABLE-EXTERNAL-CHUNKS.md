# CAL-2864 / D2665 — external region durability

Source: `ellipog/calcite@646c4df66e11e2dedef9017f156c1f7e55862c86` (#1779), `src/storage/region.calx`; Java base `05356a51`.

D2665 makes external .mcc streams synced regardless of sync-chunk-writes. They are independent files, so a later MCA sync never fences them. Native also syncs late writes before abandoning a failed non-sync region and attempts sync despite close-padding failure. Java's AnvilRegionFile previously forced staged sidecars and their rename only when durable=true, and skipped force after a failed write.

Patch: force the staged external file before the header; sync the directory after its rename even in non-durable mode; mark MCA dirty before attempting body writes; on close, try to force prior non-durable writes despite an earlier write failure (without padding/rewriting an uncertain header), and try force despite padding failure. Preserve first close exception and suppressed later exception. Ordinary durable and inline paths retain prior publication rules.

Real regression reproduction on Linux, user uid 1000:
- Direct 1 MiB and batched two 1 MiB external STORED streams, exact read-back before/after close; external-to-inline replacement preserved.
- Real POSIX directory write/search permission, no read. The rename still succeeds, but opening the directory for force is denied. Old base returns success after rename, and the new test fails (AssertionError). Candidate propagates AccessDeniedException after physical rename and refuses any more writes through the damaged writer; close/reopen reads exact sidecar bytes. No fake filesystem/fake success.
- Same production test cross-platform uses existing Windows directory-sync fallback; denied POSIX fence subcase runs when injectable, otherwise skipped explicitly.
- Seven candidate suites pass: ExternalRegionDurabilityTest, DurableRegionCreationTest, ItemEntityAnvilEmptyTest, Lz4RegionWriterTest, RegionOracleTest, DynamicAnvilRescueTest, RescueCompletedExternalClearTest.

Limitations: no actual power cut or syscall tracing (ptrace unavailable). This ports the applicable RegionFile contract, not native 64-file LRU, sync-chunk-writes server setting, folder-wide lost state, deferred journal-retirement batches or dynamic storage/hot restart. Current Java owner uses durable high-level writes and short-lived Anvil files. Windows does not expose directory fsync to Java; existing fallback remains. No optimization or publication.
