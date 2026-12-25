# Remaining runtime/configuration audit — native 0a957126

Native source tip 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
Compared against current integrated Java-port source after the #1837
diagnostic slice. This is an audit, not a functional change or speed
measurement. Seven remaining changes classified; no new code because
their independent supported owners are absent or the changes concern
the deferred performance phase.

| Change | Classification | Actual source evidence and missing prerequisite |
| --- | --- | --- |
| #1796, 5e893eacb0cd538098920845bd431e44a37b1f94 | Architectural gap | Native ABI 426 (1.26) `connection_resend_chunk`, `src/plugin/host.calx::connection_resend_chunk`, `net_hooks.calx` pending actions and AskedChunk. Native same plugin must own a translated PLAY connection; range checks, 33-chunk visibility limit, light-before-request cutoff, queued hold, max two sends for repeat and 1,024 overflow-to-full resend. Java `CalciteV1Catalog.ABI_MINOR=1`; older resend ID 274 only in published declarations since minor 16; no active translated-connection claim, decoder or resend queue. No raw capability or claim was broadened. |
| #1740, b9a5dd9416b8813280bfd9293e8626e6e60f9518 (CAL-1818) | Deferred performance, different asset representation | Native `src/pack/stretch.calx::stretch_files`, `vanilla.calx::vanilla_data_disk/vanilla_data_both` locates raw vanilla .data archive offsets via descriptors, avoids inflating unrelated entries; `src/test/cal_2118.calx::test_stretch_parity` compares entry names, order, size, mode, mtime, compression, CRC, compressed size and offset against Zip.walk, plus exact disk reads. Java production assets are nested official JARs, loaders already use ZipFile or ZipInputStream, e.g. StockBlockLoot, StockCraftingRecipes, StockStructureTemplates, EnvironmentAssets. No .data owner to substitute. A later actual JAR access redesign needs same-byte proof, not a disconnected parser. |
| #1766, eaf07ad45144ce06966f3aca57189da735ee8677 (CAL-1819) | Missing boot cache owner; deferred performance | Native `src/server/boot.calx` retains verified offset/name table beside cached registries/language and reads warm parts concurrently. Native test_cal_2118.test_places_in_the_boot_cache confirms exact cache and fallback after bit mutation, longer/missing file, different build, malformed cache; releases data handle on rejection. Java explicit asset paths lack this raw .data/boot places owner. No stale-cache reuse or fake cold/warm scheduling. |
| #1774, f4a3481b938e1903d64efa71eb6c0994c5cb1b68 (CAL-3205) | Native proxy test only / missing owner | `src/test/proxy.calx` around CAL-3205 loops native sender until server.queued(s)==0 with 30-second bounded deadline, polling gate and sender on Windows; 32x1,000,000-byte DATA records. Java VelocityForwarding is an existing authenticated forwarding handshake, not this native process/proxy record channel. No changed network gates, no fabricated equivalent. |
| #1854, 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0 (CAL-2986,CAL-3035) | Test-specific native clock and unavailable owner | Exact commit diff changes native loader mailbox retained-message test to host.use_set_clock(), uses fresh host for no-time-left test, plugin_loader tests use fixed clock for successful calls, answered() explains status/fault/timing, removes a temporary enlarged recovery budget. Java current interpreter has fixed instruction budget, no native mailbox cumulative shared tick clock; existing CAL-2904 diagnostics #1759 already record actual callback failures. No production limits, wall-clock or permissions changed. |
| #1842, 845b7f8ab46af8fa9eb43c2ce4a69656ca12abff (CAL-3106) | Deferred runtime performance architecture | Native D2656, cpu_probe.calx/cpu_room.calx/chunk_jobs.calx: per-100ms group CPU consumption, brief bounded wait before work, publish generated result first, shared across dimensions, refresh quota, bypass while startup/pregen/stop or tick itself waits; leave-cpu-for-ticks default on, Windows no probe. Java OnlineWorldFactory derives availableProcessors with cap4, ThreadBudget projection exists but does not reserve live tick's quota across workers. Replacing with fewer workers not equivalent. |
| #1800, 95a0b8341800c0c3f66c9e7e1d245a2de4155c08 | Missing live split-world execution owner | Native D2607 and options/config diffs: properties default auto/absent/empty, on/true true, other text false; auto turns on from 3 available CPUs (container quota rounded up) or legacy --live-region-actors; explicit setting wins. Startup logs chosen mode and records for replay; natural spawning, random ticks and precipitation run regional workers only with players in >1 region of same dimension (entities always sequential). Java ThreadBudget.here uses JVM count and RuntimeBoundaryTest validates plan, but has no production consumer. OnlineWorldFactory uses 1..4 generation workers (not per-region tick workers); PreparedCohortService constructs WholeRegions, whose step checks same owner. RegionActors/RegionScheduler simulation is not plugged into ordinary stock server; ReplayDriver explicitly refuses recordedParallelRegions. RegionLayout/Snapshot split eligibility and JFR are real, not actual split dispatch. Don't advertise setting until immutable terrain loan, local random stream/cap ledgers, native ordered commit and replay are available; existing java/docs/JAVA-REGIONAL-WORK.md lists these. |

## Source-backed Java boundary regressions

Tests run with actual integrated classes and JDK on CPU3, no source changes
or timings. 5/5 PASS:

- RuntimeBoundaryTest: owner envelope, timing, resource budget/watchdog.
- RuntimeTest: 40 seeded oracle clouds, deterministic phase replay/lifecycle.
- RegionSplitPolicyTest: 4,000 independent component comparisons + 8 native
  layout rows through actual ticketed owner, previous-barrier JFR eligibility;
  all work remains on same owner thread. Explicitly not split execution.
- RegionalSpawnRandomsTest: nine barrier layouts, independent 1/4-worker
  RNG and Gaussian carries, identical digest
  4aa9fb59c9737a472f12a64e7d438a06b709cad1651967ff9daa4ee40d09a1f5.
- RegionalSpawnDrawsTest: 152 draws for each of two bases, exact digests
  75da201630f65886febcc88edae1060979c63669b04103488c6c122907f89d97
  and cbfca25014ec983dd9c1a7c6087cce76fd054685ace603907cf8639d0b1c751c.

These demonstrate existing building blocks, not #1800's default live
split-world semantics. It would be misleading to implement only property
parsing or a new fake counter. No production state, availability,
security/permission scope, or performance changed.
