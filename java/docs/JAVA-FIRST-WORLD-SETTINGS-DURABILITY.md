# CAL-3119 / D2685 — finish a new world's generator settings before level metadata

Native #1839, exact commit 57514072890d0a79e3c6088b0eaa32650d78f7c7, current upstream 0a957126. D2685 and src/test/cal_3119.calx specify that a new world must write and wait for the real world_gen_settings.dat before level.dat; a cut between the files must not create a world that subsequently silently loses the requested seed and generators. Existing worlds, including level.dat_old-only saves, are not new.

Java's StockWorldInitializer already generates in a private sibling directory, refuses a pre-existing target, and publishes the whole staged directory before trying a listener. However, it wrote generator settings with a raw gzip stream without forcing the file or its ancestor directory entries, then forced level.dat and moved the completed directory without a parent fence. Thus private publication did not establish the same explicit durability ordering. This patch routes that exact existing initial payload through the ordinary WorldTimeFiles.writeSavedData save mechanism: complete gzip image, file force, required parent creation fences, atomic file publication and containing directory fence. The payload is written before terrain generation and level.dat. After the complete private-directory rename, fence the destination parent; if this fails, propagate the real error without deleting the already visible world or overwriting it on retry. No change to world selection, seed, generation mathematics, server startup order, settings schema or established world save owner.

Physical fixture: on Linux as an unprivileged owner, parent permissions -wx permit the new private directory and ordinary rename but deny opening the parent directory for sync. The old initializer reported success: baseline test fails exactly "first world's publication ignored the refused parent fence". Candidate throws AccessDeniedException for the actual world parent. After restoring access, the already-published save contains 319 generator-settings bytes, 355 level metadata bytes, and seed -9223372036854770123 with exact expected flat/no-bonus settings. A subsequent request to create at the same path with seed 99 is refused as existing. Actual SavedWorldStart cold reopen verifies initialized flat spawn (0,-60,0), exact same settings and level bytes, no abandoned staging directory. Seven additional real suites passed: StockWorldStartupOptionsTest, StockFlatInitialSpawnTest, SavedWorldStartTest, LevelDatFileTest, StockLevelHistorySaveTest, StockGzipRootPersistenceTest, MetadataMoveFenceTest. Logs baseline.log, candidate.log, regression.log. JDK21, actual pinned surface/carver/features assets, CPU3, integrated current Java classes; no live official client, physical power-cut test, or Windows directory-fsync claim. Windows uses the existing documented RescueFilesystem directory-fsync fallback. The Java CLI still refuses ordinary existing creation targets and missing/incompatible settings rather than selecting replacement random seed. Native's continued startup after a storage refusal and arbitrary server.properties world-generation selection are not implemented.

## Settings-only first-start cut

D2685 makes the level marker authoritative rather than the generator settings file alone. The explicit stock creation path now recognizes the narrow cut with only current stock generator settings at `data/minecraft/world_gen_settings.dat`, with an optional exact existing session marker. There must be no primary **or** backup level, terrain, players, packs, provider/recovery markers or other names. Unknown fields, unsupported stems, directory links, and multiple-linked files where verifiable are refused. The old stock generation settings can contain a native valid custom flat layer list, but the new request is still only the Java CLI's already supported normal/classic-flat seed and optional chest. Arbitrary properties/preset admission is unchanged.

The actual `SavedWorldStart` exclusive lease is acquired before any replacement. Both the full root shape and exact captured image are checked again, the actual saved-data CAS writes the newly requested canonical settings, and the existing file is forced even for an unchanged image. The containing directories and ancestor names of the interrupted cut are fenced before the real `LevelDatFile` publishes a new uninitialized level marker. The same production `initializeStockSpawn` owner on ordinary startup now finishes this world. No directory deletion, staged world swap, old level overwrite or artificial initialization marker. A failed settings replacement cannot publish a level. An already published new level remains authoritative.

Evidence: baseline S157 rejects the settings-only root with `world destination already exists`. Candidate `InterruptedFirstWorldSettingsTest` passes physical source-shaped old desert/gold flat settings to requested classic flat seed99, exact same-seed image, actual held lease then release, foreign marker, old backup, extra terrain, obstructing nonempty settings directory, multiply-linked settings and actual POSIX file-write refusal. Each refusal leaves the old image and absent level unchanged; real exclusive cold initialization produces (0,-60,0) and preserves settings. `StockFirstStartBindTest` exercises six actual loopback CLI processes using the pinned complete assets: initial seed1234 occupied bind, successful five-tick reopen, occupied retry, settings-only requested seed99 occupied bind leaves durable requested settings and an uninitialized primary (no backup), successful ordinary five-tick reopen initializes it, old-primary-missing/backup-present explicit create refuses and preserves both settings and previous level bytes. No auth/client bypass. The established private-first-world parent-fence and ordinary saved-world suites still pass. This does not implement native's ability to keep running without a durable settings/level image and retry both on first save, nor random-seed fallback or generic server.properties/pack world creation; #1839 remains partial.

# Related CAL-3152 / D2670 (#1807, b0b0308ef14fcdeed7b58a838fd0bb0849c01271)

Native now writes a same-version reopened world's startup level.dat as the first saver-thread operation, waits/fences all writers and journal opening behind it, and retains old identity after a refused write while continuing and retrying. Java SavedWorldStart deliberately marks session.lock/read current metadata without rewriting it (except actual explicit migration/initial spawn); StockWorldRescue opens against current on-disk identity after preflight. OnlineWorldFactory updates level/time metadata through scheduled clock checkpoint and final flush, currently after other same-owner checkpoint families. There is no equivalent native asynchronous startup level writer, pending startup metadata admission/read-before-write region queue, or first-save retry owner. No fake async flag, changed ordering or relaxed journal guard is introduced. Full native startup saver semantics remain unported.

## Metadata-only server.properties creation for all stock presets

The real `--create-from-properties` startup now uses the existing D2685 settings-first exclusive owner for normal and flat as well as the other five stock presets. Before binding, it publishes the canonical generator image, forces its ancestors and writes the uninitialized level marker; it no longer eagerly generates a private spawn area which will never be used if binding fails. The ordinary post-bind startup is the sole initial-spawn owner. Explicit pre-generated `createNormal` / `createFlat` API calls are unchanged.

`PropertiesWorldCreationTest` exercises actual child-JVM loopback bind failures for custom desert/gold flat, normal, and debug presets, confirms uninitialized level and absent terrain before bind, then reopens with altered properties. It requests a real FULL column through the existing exclusive ticketed storage owner, verifies each bedrock/gold/air block cold, and compares exact original settings bytes. A nonempty directory obstructing settings publication preserves the directory and leaves level.dat absent. The native permissive fallback for a world with missing settings and continuing an in-memory startup when metadata cannot be saved remain outside this owner.


## Same-owner explicit first-metadata reissue

The ordinary stock metadata-only creator retains two immutable complete
byte images, derived from the actually decoded selected configuration
and one captured initial level timestamp, under its existing exclusive
session marker. On filesystems with actual single-link inode and parent
identity proof, the first writer verifies the exact original settings
image (or absent name), the held lock and parent identities, and all
existing pristine-prefix restrictions. It publishes and fences the
selected settings first, then the new level marker. A recognized
transient prepublication refusal can reissue **once**, only after the
same original inode/bytes or absence, clean prefix, settings receipt
and lock/directory identities are still proven after stage cleanup.
No property reparse, regenerated seed, new timestamp, existing level
replacement or backup rotation occurs. A moved or uncertain target is
not reissued, and a failure leaves the world stopped. The existing
unsupported-identity path and pre-generated explicit creation stay
unchanged.

`StockInitialMetadataProvenanceTest` drives the actual configured
creation route. Two explicit injected transient errors at separately
forced settings and level stages retain byte-identical retry images
including LastPlayed and the same session lease. An actual changed
properties file cannot change the still-held seed 1234, and the real
stock spawn initialization and cold reopen preserve it. Two exhausted
initial level attempts leave only the exact durable settings, no
primary or backup; on a separate creation the native new-world rule
selects seed 99 and initializes/reopens correctly. Same-byte foreign
settings-inode substitution before a transient error refuses further
attempts. A real POSIX write/execute-only settings directory lets the
settings rename finish but denies its force: the moved bytes remain,
no second rename or level publication, and the released directory
allows the subsequent seed-99 creation. In a separate test process
`RLIMIT_FSIZE=128` yields real kernel EFBIG during settings staging:
no settings or level marker, no retry of an unrecognized transient,
and an uncapped separate process creates and initializes seed 99.
The two named transient reissues above are controlled injections
against actual forced stages, not claimed to be kernel ENOSPC.

The independent Calx 0a95712650ed9/ff3db0faa923
`tools/reference/stock_initial_metadata_provenance.calx` uses actual
`ServerProperties.from`, `parse_seed`, `WorldGenSettings.new_world`,
`SavedFiles.world.save_bytes` and `FirstLevel.write`. A physically
obstructed native first settings destination refuses while preserving
its contents and not creating level.dat; the same retained native
configuration then writes settings first and initial level last.
Against the actual captured Java physical witness, all 795 uncompressed
settings NBT bytes and 473 initial level NBT bytes matched exactly
(observed settings SHA-256
`99df0cb9fc242f2eb56192ccca22f91425f065427af1a2717e594fd440b36368`;
level SHA-256
`b2fba0774609c2b7236d2663bf94fbef0e4895fa3d230b1df6602f41169db3da`,
whose timestamp varies by run). A 5-suite regression pass covered the
old interrupted settings/permission/held lease cases, five additional
presets and 15 cold generators, 28 native configured rows and 14 cold
opens, startup options and the separate reopened first-level writer.

This implements a bounded safe same-owner reissue before bind, not
native's continued running after all initial writes fail. The Java
saved-world constructor derives its realms from the persisted settings,
and command seed, each generation owner, terrain write proofs, level
metadata and journal naming rely on verified physical settings/level
images. Supporting native's genuinely volatile new-world startup needs
a single provisional generator/metadata ownership architecture across
all those consumers plus a first-save publication barrier. Neither this
nor the random normal fallback for an existing world whose generator
settings are missing is enabled; #1839 remains partial.
